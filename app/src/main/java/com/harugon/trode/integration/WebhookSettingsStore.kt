package com.harugon.trode.integration

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 送る頻度
 *
 * MCP で何に使うかで、必要な新しさが違う。
 * - 「今どこ？」「もう家を出た？」: 数分以内 → 到着・出発のときにすぐ送る（status）
 * - 「今日どこに行った？」: 1時間以内で十分 → 定期的に、中身が変わった日だけ送る
 * - 過去の振り返り・集計・地図: 1日1回の確定版で十分
 *
 * @property intervalMinutes 定期送信の間隔（WorkManager の最小は15分）
 * @property live 今日の分と status を送り、到着・出発のときにも送るか（false なら確定した日だけ）
 */
enum class WebhookFrequency(
    val key: String,
    @param:StringRes private val labelRes: Int,
    @param:StringRes private val descriptionRes: Int,
    val intervalMinutes: Int,
    val live: Boolean
) {
    FREQUENT(
        "frequent", R.string.frequent, R.string.sends_when_you_arrive_or_leave_and_every, 15, true
    ),
    STANDARD(
        "standard", R.string.standard, R.string.sends_when_you_arrive_or_leave_and_every_2, 60, true
    ),
    DAILY(
        "daily", R.string.once_a_day, R.string.sends_only_finished_days_up_to_yesterday, 360, false
    );

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    companion object {
        fun fromKey(key: String?): WebhookFrequency = entries.firstOrNull { it.key == key } ?: STANDARD
    }
}

/**
 * Webhook の設定
 *
 * @property secret 署名用の共有シークレット（空なら署名しない）
 */
data class WebhookConfig(
    val enabled: Boolean = false,
    val url: String = "",
    val secret: String = "",
    val frequency: WebhookFrequency = WebhookFrequency.STANDARD,
    val detail: WebhookDetail = WebhookDetail.FULL
) {
    val isReady: Boolean get() = enabled && WebhookSettingsStore.isValidUrl(url)
}

/**
 * 最後の送信結果（設定画面に表示する）
 */
data class WebhookStatus(
    val at: Long,
    val success: Boolean,
    val message: String
)

/** 送信先・本文・エラーの詳細は履歴に残さない。 */
data class WebhookDelivery(val at: Long, val event: String, val success: Boolean)

/**
 * Webhook の設定と送信の進み具合（SharedPreferences）
 *
 * シークレットを含むため、バックアップの対象から外している（res/xml/data_extraction_rules.xml）。
 */
@Singleton
class WebhookSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        const val PREFS_NAME = "webhook"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_URL = "url"
        private const val KEY_SECRET = "secret"
        private const val KEY_FREQUENCY = "frequency"
        private const val KEY_DETAIL = "detail"
        private const val KEY_PLACES_HASH = "sent_places_hash"

        /** インストール ID は機種変更の転送で DB と一緒に移るよう、シークレット（転送から外す）とは別のファイルに置く */
        private const val IDENTITY_PREFS_NAME = "webhook_identity"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_HISTORY = "delivery_history"
        private const val HISTORY_LIMIT = 10
        private val EVENTS = setOf(
            WebhookPayload.EVENT_DAY, WebhookPayload.EVENT_STATUS, WebhookPayload.EVENT_PLACES, WebhookPayload.EVENT_PING
        )
        private const val KEY_STATUS_AT = "status_at"
        private const val KEY_STATUS_SUCCESS = "status_success"
        private const val KEY_STATUS_MESSAGE = "status_message"
        private const val KEY_CURSOR = "cursor_epoch_day"
        private const val KEY_HASH_PREFIX = "sent_hash_"
        private const val KEY_REVISIONS_CHECKED_AT = "revisions_checked_at"
        private const val KEY_START = "start_epoch_day"
        private const val KEY_HISTORY_REQUESTED_AT = "history_requested_at"

        /** http でも送ってよい（家庭内・VPN 内の）ホスト名の末尾 */
        private val LOCAL_HOST_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".ts.net")

        fun isValidUrl(url: String): Boolean = urlProblem(url) == null

        /**
         * 送信先 URL として使えない理由（使えるなら null）
         *
         * http は暗号化されないので、家庭内・VPN 内の送信先（localhost、プライベート IP、
         * Tailscale の 100.64.0.0/10、.local などの名前）だけに限る。名前解決はせず、URL の文字列だけで判断する。
         */
        fun urlProblem(url: String): String? {
            val uri = try {
                URI(url.trim())
            } catch (e: URISyntaxException) {
                return txt(R.string.the_url_format_isnt_valid)
            }
            val host = uri.host?.lowercase()
            return when {
                uri.scheme?.lowercase() !in listOf("http", "https") ->
                    txt(R.string.enter_a_url_that_starts_with_http_or)
                host.isNullOrEmpty() -> txt(R.string.the_host_name_is_missing)
                uri.scheme.equals("http", ignoreCase = true) && !isLocalHost(host) ->
                    txt(R.string.unencrypted_http_can_only_be_used_for)
                else -> null
            }
        }

        private fun isLocalHost(host: String): Boolean {
            if (host == "localhost" || '.' !in host && ':' !in host) return true
            if (LOCAL_HOST_SUFFIXES.any { host.endsWith(it) }) return true
            val address = parseIpLiteral(host) ?: return false
            if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) return true
            val bytes = address.address
            return when (address) {
                // 100.64.0.0/10（CGNAT。Tailscale の端末のアドレス）
                is Inet4Address -> bytes[0].toInt() and 0xFF == 100 && bytes[1].toInt() and 0xC0 == 64
                // fc00::/7（IPv6 のユニークローカル）
                is Inet6Address -> bytes[0].toInt() and 0xFE == 0xFC
                else -> false
            }
        }

        /** IP アドレスの文字列なら InetAddress に（名前は解決しないよう、数字・16進とコロンだけのときに限る） */
        private fun parseIpLiteral(host: String): InetAddress? {
            val literal = host.removePrefix("[").removeSuffix("]")
            val isIpv4 = literal.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }
            val isIpv6 = ':' in literal && literal.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }
            if (!isIpv4 && !isIpv6) return null
            return try {
                InetAddress.getByName(literal)
            } catch (e: UnknownHostException) {
                null
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val identityPrefs = context.getSharedPreferences(IDENTITY_PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<WebhookConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<WebhookStatus?> = _status.asStateFlow()

    private val _history = MutableStateFlow(
        prefs.getString(KEY_HISTORY, null).orEmpty().lineSequence().take(HISTORY_LIMIT).mapNotNull { row ->
            val fields = row.split(',')
            if (fields.size != 3 || fields[1] !in EVENTS) return@mapNotNull null
            WebhookDelivery(
                fields[0].toLongOrNull() ?: return@mapNotNull null,
                fields[1],
                fields[2].toBooleanStrictOrNull() ?: return@mapNotNull null
            )
        }.toList()
    )
    val history = _history.asStateFlow()

    @Synchronized
    fun recordDelivery(url: String, delivery: WebhookDelivery) {
        if (url != _config.value.url || url.isBlank() || delivery.event !in EVENTS) return
        val recent = (listOf(delivery) + _history.value).take(HISTORY_LIMIT)
        prefs.edit {
            putString(KEY_HISTORY, recent.joinToString("\n") { "${it.at},${it.event},${it.success}" })
        }
        _history.value = recent
    }

    // ============================================================
    // 設定の世代
    // ============================================================

    /**
     * 送信を止める・送り先や中身を変える設定を変えるたびに増やす番号
     *
     * 送信の処理は始めたときの番号を持ち、1件送る前と進み具合を書く前に今の番号と比べる。違えば、そこで止める
     * （送信をオフにした後に送り続けない。前の送信先に送っていた処理が、新しい送信先の進み具合を書き換えない）。
     * 番号の確認と進み具合の書き込みは、設定の変更と同じロック（このオブジェクト）の中で行う。
     */
    @Volatile
    private var generation = 0L

    fun generation(): Long = generation

    /** [generation] の番号で始めた送信を、まだ続けてよいか（設定が変わっていない・送信が有効） */
    @Synchronized
    fun isCurrent(generation: Long): Boolean = generation == this.generation && _config.value.isReady

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        if (enabled == _config.value.enabled) return
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        generation++
        _config.value = load()
    }

    /**
     * 送信先が変わったら、新しい送信先にも昨日・今日の分から送り直す
     *
     * 空にしたら送信も止める（オンのまま送り先がない状態にしない）。
     */
    @Synchronized
    fun setUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed == _config.value.url) return
        val editor = prefs.edit().putString(KEY_URL, trimmed)
            .remove(KEY_HISTORY).remove(KEY_STATUS_AT).remove(KEY_STATUS_MESSAGE).remove(KEY_STATUS_SUCCESS)
        _history.value = emptyList()
        _status.value = null
        if (trimmed.isEmpty()) editor.putBoolean(KEY_ENABLED, false)
        editor.apply()
        resetProgress()
        generation++
        _config.value = load()
    }

    @Synchronized
    fun setSecret(secret: String) {
        if (secret.trim() == _config.value.secret) return
        prefs.edit().putString(KEY_SECRET, secret.trim()).apply()
        generation++
        _config.value = load()
    }

    fun setFrequency(frequency: WebhookFrequency) {
        prefs.edit().putString(KEY_FREQUENCY, frequency.key).apply()
        _config.value = load()
    }

    /** 詳しさが変わったら、昨日・今日の分から新しい詳しさで送り直す */
    @Synchronized
    fun setDetail(detail: WebhookDetail) {
        if (detail == _config.value.detail) return
        prefs.edit().putString(KEY_DETAIL, detail.key).apply()
        resetProgress()
        generation++
        _config.value = load()
    }

    /**
     * データの持ち主を表す ID（初回に作る）
     *
     * 場所の ID は端末の DB の連番なので、DB が作り直されると同じ番号が別の場所を指す。
     * 受け取る側はこの ID と組み合わせて区別する。DB と同じくバックアップの対象にしているので、
     * バックアップから復元すれば ID も引き継がれ、まっさらに入れ直せば新しい ID になる。
     */
    val installationId: String by lazy {
        identityPrefs.getString(KEY_INSTALLATION_ID, null) ?: UUID.randomUUID().toString().also {
            identityPrefs.edit().putString(KEY_INSTALLATION_ID, it).apply()
        }
    }

    @Synchronized
    fun recordStatus(status: WebhookStatus, url: String = _config.value.url) {
        if (url != _config.value.url) return
        prefs.edit()
            .putLong(KEY_STATUS_AT, status.at)
            .putBoolean(KEY_STATUS_SUCCESS, status.success)
            .putString(KEY_STATUS_MESSAGE, status.message)
            .apply()
        _status.value = status
    }

    // ============================================================
    // 送信の進み具合
    // ============================================================

    /** まだ確定版を送っていない最初の日（null なら未送信） */
    fun cursor(): LocalDate? =
        prefs.getLong(KEY_CURSOR, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let { LocalDate.ofEpochDay(it) }

    /*
     * 進み具合の書き込みは、どれも始めたときの設定の番号（[generation]）を受け取り、設定が変わっていたら書かずに false を返す
     */

    /** [date] の確定版を送ったので、次の日へ進める（その日の送信済みハッシュは不要になる） */
    @Synchronized
    fun advanceCursor(date: LocalDate, generation: Long = this.generation): Boolean = writeIfCurrent(generation) {
        putLong(KEY_CURSOR, date.plusDays(1).toEpochDay())
        remove(KEY_HASH_PREFIX + date.toEpochDay())
    }

    fun sentHash(date: LocalDate): String? = prefs.getString(KEY_HASH_PREFIX + date.toEpochDay(), null)

    @Synchronized
    fun setSentHash(date: LocalDate, hash: String, generation: Long = this.generation): Boolean = writeIfCurrent(generation) {
        putString(KEY_HASH_PREFIX + date.toEpochDay(), hash)
    }

    fun sentPlacesHash(): String? = prefs.getString(KEY_PLACES_HASH, null)

    @Synchronized
    fun setSentPlacesHash(hash: String, generation: Long = this.generation): Boolean = writeIfCurrent(generation) {
        putString(KEY_PLACES_HASH, hash)
    }

    /**
     * この送信先に送り始めた日（null なら、まだ決めていない）
     *
     * 確定版を送った後に中身が変わった日を送り直すのは、この日から後だけ。新しい送信先に、送っていない古い日の
     * 確定版を送らない。「過去の記録を送る」（[restartFrom]）だけが、この日を過去へ広げる。
     */
    fun startDate(): LocalDate? =
        prefs.getLong(KEY_START, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let { LocalDate.ofEpochDay(it) }

    /** 送り始めた日を決める（まだ決めていないときだけ） */
    @Synchronized
    fun ensureStartDate(date: LocalDate, generation: Long = this.generation): Boolean {
        if (startDate() != null) return generation == this.generation
        return writeIfCurrent(generation) { putLong(KEY_START, date.toEpochDay()) }
    }

    /**
     * 「過去の記録を送る」を選んだ時刻（この送信先にまだ選んでいなければ 0）
     *
     * これより前に取り込んだ場所は、場所の一覧に入れてよい。選ぶ前・選んだあとに取り込んだ場所は、
     * 過去の居場所をまとめて送ることになるので入れない（WebhookSyncManager）。
     */
    fun historyRequestedAt(): Long = prefs.getLong(KEY_HISTORY_REQUESTED_AT, 0L)

    private inline fun writeIfCurrent(generation: Long, block: android.content.SharedPreferences.Editor.() -> Unit): Boolean {
        if (generation != this.generation) return false
        prefs.edit().apply(block).apply()
        return true
    }

    /**
     * 確定版を送った後に中身が変わった日（移動手段の修正・場所の統合・作り直し）を、
     * どの時刻まで送り直したか
     *
     * まだ一度も確かめていなければ 0（すべての変更を拾う）。変更の記録（timeline_days.revisedAt）は
     * 確定した日の保存と同時に始まったので、更新前の古い日がまとめて送り直されることはない。
     * アプリの更新後、最初の送信より前に直した過去の日も、これで送り直される。
     * 送信の進み具合（cursor）がない（これから送る）ときは、変わった日もこれから送る分に含まれる。
     */
    fun revisionsCheckedAt(): Long = prefs.getLong(KEY_REVISIONS_CHECKED_AT, 0L)

    @Synchronized
    fun setRevisionsCheckedAt(at: Long, generation: Long = this.generation): Boolean = writeIfCurrent(generation) {
        putLong(KEY_REVISIONS_CHECKED_AT, at)
    }

    /**
     * [from] の日から送り直す（過去の記録をまとめて送るとき。送り始めた日も [from] にする）
     *
     * 進み具合を作り直すので設定の番号も進め、それまでに動いていた送信が古い進み具合を書かないようにする。
     *
     * @param now 今の時刻（[historyRequestedAt] に残す）
     * @param generation 送り直しを始めたときの設定の番号（その後に設定が変わっていたら何もしない）
     * @return 新しい設定の番号（この番号のまま送る）。設定が変わっていて作り直さなかったら null
     */
    @Synchronized
    fun restartFrom(from: LocalDate, now: Long, generation: Long = this.generation): Long? {
        // 「過去の記録を送る」を始めた後に送信先などを変えていたら、新しい送信先の進み具合を書き換えない
        if (!isCurrent(generation)) return null
        resetProgress()
        prefs.edit().putLong(KEY_CURSOR, from.toEpochDay()).putLong(KEY_START, from.toEpochDay())
            .putLong(KEY_HISTORY_REQUESTED_AT, now).apply()
        return ++this.generation
    }

    private fun resetProgress() {
        val editor = prefs.edit().remove(KEY_CURSOR).remove(KEY_PLACES_HASH).remove(KEY_REVISIONS_CHECKED_AT).remove(KEY_START)
            .remove(KEY_HISTORY_REQUESTED_AT)
        prefs.all.keys.filter { it.startsWith(KEY_HASH_PREFIX) }.forEach { editor.remove(it) }
        editor.apply()
    }

    private fun load(): WebhookConfig = WebhookConfig(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        url = prefs.getString(KEY_URL, "") ?: "",
        secret = prefs.getString(KEY_SECRET, "") ?: "",
        frequency = WebhookFrequency.fromKey(prefs.getString(KEY_FREQUENCY, null)),
        detail = WebhookDetail.fromKey(prefs.getString(KEY_DETAIL, null))
    )

    private fun loadStatus(): WebhookStatus? {
        val at = prefs.getLong(KEY_STATUS_AT, 0L).takeIf { it > 0 } ?: return null
        return WebhookStatus(
            at = at,
            success = prefs.getBoolean(KEY_STATUS_SUCCESS, false),
            message = prefs.getString(KEY_STATUS_MESSAGE, "") ?: ""
        )
    }
}
