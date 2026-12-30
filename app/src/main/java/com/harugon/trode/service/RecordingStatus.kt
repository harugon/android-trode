package com.harugon.trode.service

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 記録の状態（アプリ・ホーム画面のウィジェット・通知で、同じ判定と同じ言葉を使うための分類）
 *
 * 判定（RecordingStatusPolicy）は android.* に依存しないので、JVM ユニットテストで確かめられる。
 * 表示（色・アイコン）は使う側で決める。色だけで見分けさせないよう、状態ごとに文言とアイコンも変える。
 *
 * @property label 状態の文言（設定の行の説明・通知の見出し・TalkBack の読み上げ）
 * @property shortLabel 狭い場所（ウィジェットの1行）に出す短い文言
 * @property tone 表示の強さ
 */
enum class RecordingStatus(@param:StringRes private val labelRes: Int, @param:StringRes private val shortLabelRes: Int, val tone: Tone) {
    /** 記録していて、位置も新しい */
    RECORDING(R.string.recording, R.string.recording, Tone.NORMAL),

    /** ユーザーが止めている */
    STOPPED(R.string.stopped, R.string.stopped, Tone.NEUTRAL),

    /** 記録を始めてから、まだ位置が一度も届いていない（始めて間もない） */
    WAITING_FIRST_FIX(R.string.waiting_for_location, R.string.waiting_for_fix, Tone.CAUTION),

    /** しばらく（10分）位置が届いていない。屋内・地下などで一時的に届かないこともあるので注意にとどめる */
    LOCATION_DELAYED(R.string.location_is_delayed, R.string.fix_delayed, Tone.CAUTION),

    /** 長く（30分）位置が届いていない */
    LOCATION_STALE(R.string.cant_get_location, R.string.fix_is_old, Tone.ERROR),

    /** 記録をオンにしているのに、記録のサービスが動いていない（再起動で直ることが多い） */
    NEEDS_RECOVERY(R.string.recording_has_stopped_needs_attention, R.string.needs_attention, Tone.ERROR),

    /** 位置は届いているのに、DB に書けない（ほとんどは端末の空き容量がないため） */
    SAVE_FAILED(R.string.cant_save_records, R.string.cant_save, Tone.ERROR),

    /** 端末の位置情報がオフ */
    LOCATION_OFF(R.string.device_location_is_off, R.string.location_off, Tone.ERROR),

    /** 記録に必要な権限（位置情報・身体活動）がない */
    NO_PERMISSION(R.string.permissions_needed_for_recording_are, R.string.no_permission, Tone.ERROR);

    val label: String get() = txt(labelRes)
    val shortLabel: String get() = txt(shortLabelRes)

    enum class Tone {
        /** 正常 */
        NORMAL,

        /** 止めているだけ（問題ではない） */
        NEUTRAL,

        /** 注意（様子を見てよいが、続くなら確かめる） */
        CAUTION,

        /** 警告（記録できていない。直す操作が要る） */
        ERROR
    }

    /** 問題として目立たせるか（注意も含む） */
    val isProblem: Boolean get() = tone == Tone.CAUTION || tone == Tone.ERROR

    /**
     * 最後の位置を「今いる場所」「今の移動」と言い切ってよいか
     *
     * 位置が新しく届いているときだけ。古いときは「最後に確認: …」のように、確認した時点のこととして伝える。
     */
    val locationIsCurrent: Boolean get() = this == RECORDING
}

/**
 * 状態の判定の入力（端末・保存済みの値から読み取ったもの）
 *
 * @property enabled 記録をオンにしているか
 * @property permissionsGranted 記録に必要な権限がそろっているか（RecordingPermissions）
 * @property locationEnabled 端末の位置情報がオンか
 * @property serviceRunning 記録のサービスが動いているか（ServiceStateManager の判定。最近位置が届いていれば動いているとみなす）
 * @property startFailed 記録のサービスを開始できなかったか
 * @property saveFailing 記録を DB に書けない状態が続いているか（SaveFailure.shouldReport）
 * @property lastFixAt 最後に位置を採用した時刻（なければ 0）
 * @property enabledAt 記録をオンにした時刻（分からなければ 0）
 * @property serviceStartedAt 記録のサービスが（再）開始した時刻（端末の起動・自動の復旧を含む。分からなければ 0）
 */
data class RecordingInputs(
    val enabled: Boolean,
    val permissionsGranted: Boolean,
    val locationEnabled: Boolean,
    val serviceRunning: Boolean,
    val startFailed: Boolean = false,
    val saveFailing: Boolean = false,
    val lastFixAt: Long,
    val enabledAt: Long = 0L,
    val serviceStartedAt: Long = 0L
)

/**
 * 判定の結果
 *
 * @property status 記録の状態
 * @property lastFixAt 最後に位置を採用した時刻（なければ 0。止めている間も、最後の時刻として表示に使う）
 * @property silentForMs 位置が届いていない時間（最後の位置・記録をオンにした時刻・サービスが開始した時刻の
 *   いちばん新しいものから。分からなければ 0）
 */
data class RecordingSnapshot(
    val status: RecordingStatus,
    val lastFixAt: Long,
    val silentForMs: Long
) {
    companion object {
        /** まだ判定していないときの値 */
        val STOPPED = RecordingSnapshot(RecordingStatus.STOPPED, lastFixAt = 0L, silentForMs = 0L)
    }
}

/**
 * 記録の状態の判定
 *
 * 複数の問題が重なったときは、直す操作が根本に近いものを優先する:
 * 止めている > 権限がない > 位置情報がオフ > サービスが動いていない > 保存できない > 初めての位置を待っている > 位置が遅れている・古い
 * （権限や位置情報がオフのままでは、サービスを再起動しても位置は届かない）。
 *
 * 位置の新しさは2段階で見る:
 * - 10分（CAUTION_MS）届かなければ「遅れ」（注意）。静止中でも1分ごとに位置を取るので、10分は明らかに遅い。
 *   ただし屋内・地下鉄では一時的に届かないことがあるので、警告にはしない
 * - 30分（STALE_MS）届かなければ「古い」（警告）
 *
 * サービスが止まっている（要復旧）のと、サービスは動いているが位置が届かない（遅れ・古い）は区別する。
 * 前者は再起動で直り、後者は電波・設定の問題のことが多い。
 *
 * 記録をオンにした・サービスが開始し直した後は、それより前の位置を「届いた」に数えず、
 * 開始した時刻から数える（開始した直後に、前回の古い位置で「古い」と警告しない）。
 */
object RecordingStatusPolicy {

    /** これより長く位置が届かなければ注意（アプリ内の警告のバナー・端末設定の警告と同じ目安） */
    const val CAUTION_MS = 10 * 60 * 1000L

    /** これより長く位置が届かなければ警告 */
    const val STALE_MS = 30 * 60 * 1000L

    fun evaluate(inputs: RecordingInputs, now: Long): RecordingSnapshot {
        // 前回記録していたときの位置は、記録をオンにし直した・サービスが開始し直した後の「位置が届いた」には数えない
        val startedAt = maxOf(inputs.enabledAt, inputs.serviceStartedAt)
        val fixSinceStart = inputs.lastFixAt > 0L && inputs.lastFixAt >= startedAt
        val reference = maxOf(inputs.lastFixAt, startedAt)
        // 端末の時計が戻された（reference が未来）ときは、届いたばかりとみなす
        val silentFor = if (reference > 0L) (now - reference).coerceAtLeast(0L) else 0L

        val status = when {
            !inputs.enabled -> RecordingStatus.STOPPED
            !inputs.permissionsGranted -> RecordingStatus.NO_PERMISSION
            !inputs.locationEnabled -> RecordingStatus.LOCATION_OFF
            !inputs.serviceRunning || inputs.startFailed -> RecordingStatus.NEEDS_RECOVERY
            inputs.saveFailing -> RecordingStatus.SAVE_FAILED
            silentFor > STALE_MS -> RecordingStatus.LOCATION_STALE
            silentFor > CAUTION_MS -> RecordingStatus.LOCATION_DELAYED
            // 始めてから一度も届いていない（いつ始めたか分からないときも含む）
            !fixSinceStart -> RecordingStatus.WAITING_FIRST_FIX
            else -> RecordingStatus.RECORDING
        }
        return RecordingSnapshot(status = status, lastFixAt = inputs.lastFixAt, silentForMs = silentFor)
    }
}

/**
 * 状態の補足の文言（ウィジェット・通知で共用する）
 */
object RecordingStatusTexts {

    /** 状態の補足（例: 45分 届いていません）。補足がなければ null */
    fun detail(snapshot: RecordingSnapshot): String? = when (snapshot.status) {
        RecordingStatus.RECORDING -> null
        RecordingStatus.STOPPED -> txt(R.string.you_can_resume_recording_in_the_app)
        RecordingStatus.WAITING_FIRST_FIX -> txt(R.string.recording_is_on_waiting_for_a_location)
        RecordingStatus.LOCATION_DELAYED,
        RecordingStatus.LOCATION_STALE -> txt(R.string.no_location_for, elapsed(snapshot.silentForMs))
        RecordingStatus.NEEDS_RECOVERY -> txt(R.string.resume_recording_in_the_app)
        RecordingStatus.SAVE_FAILED -> txt(R.string.check_the_free_space_on_your_device)
        RecordingStatus.LOCATION_OFF -> txt(R.string.turn_on_location_on_your_device)
        RecordingStatus.NO_PERMISSION -> txt(R.string.allow_location_and_physical_activity)
    }

    /** 経過時間（2時間までは分、それより長ければ時間） */
    fun elapsed(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes < 120) txt(R.string.min, minutes) else txt(R.string.h, minutes / 60)
    }
}
