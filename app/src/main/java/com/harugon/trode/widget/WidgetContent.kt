package com.harugon.trode.widget

import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.service.RecordingSnapshot
import com.harugon.trode.service.RecordingStatus
import com.harugon.trode.service.RecordingStatusTexts
import com.harugon.trode.timeline.DaySummaries
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.navigation.AppDestination
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 今の様子（主表示のアイコン。タイムラインの滞在・移動の色の意味とそろえる）
 */
enum class WidgetActivity { STAY, MOVE, NONE }

/**
 * ウィジェットに出す内容
 *
 * @property status 記録の状態（アプリ・通知と同じ判定。RecordingStatusPolicy）
 * @property statusText 記録の状態の短い文言（例: 記録中・停止中・測位が古い）
 * @property statusDetail 状態の補足（例: 45分 届いていません）。なければ null
 * @property activity 今の様子（アイコン用）
 * @property mode 移動中なら移動手段（アイコンと色用）
 * @property headline 主表示（今いる場所・移動中の手段。位置が古いときは「最後に確認」と断定しない）
 * @property distance 今日の移動距離（例: 2.5km）
 * @property places 今日の訪問場所の数（例: 3か所）
 * @property lastFix 最後に位置が届いた時刻（例: 最終測位 15:42）。届いていなければ null
 * @property concealed アプリのロックのために、今いる場所・移動・今日の要約を隠しているか（[conceal]）
 * @property destination タップで開くアプリの画面（直す操作が要るときは記録の設定、それ以外はタイムライン）
 */
data class WidgetContent(
    val status: RecordingStatus,
    val statusText: String,
    val statusDetail: String?,
    val activity: WidgetActivity,
    val mode: MovementMode?,
    val headline: String,
    val distance: String,
    val places: String,
    val lastFix: String?,
    val destination: AppDestination = destinationOf(status),
    val concealed: Boolean = false
) {
    /** 表示の強さ（色を変える。注意と警告で色を分ける） */
    val tone: RecordingStatus.Tone get() = status.tone

    /** 直す操作が要る状態か（補足を警告の色にする） */
    val warning: Boolean get() = tone == RecordingStatus.Tone.ERROR

    /** 今日の要約（1行） */
    val today: String get() = txt(R.string.today_traveled, distance, places)

    /** 1行しか出せないときの文言（問題があれば状態、なければ今いる場所・移動の様子） */
    val singleLine: String get() = if (status == RecordingStatus.RECORDING && !concealed) headline else statusText

    /** 記録の状態だけを残す（アプリにロックをかけても、ホーム画面から行動が分かってしまわないように） */
    fun conceal(): WidgetContent = copy(
        activity = WidgetActivity.NONE,
        mode = null,
        headline = txt(R.string.open_the_app_to_view),
        distance = "",
        places = "",
        concealed = true
    )

    companion object {
        /**
         * タップで開く画面
         *
         * 直す操作が要る（警告の）ときは、状態と復旧の操作がある「設定 → 記録」。
         * 止めている・注意のときは、開始のボタンと警告のバナーがあるタイムライン。
         */
        fun destinationOf(status: RecordingStatus): AppDestination =
            if (status.tone == RecordingStatus.Tone.ERROR) AppDestination.RECORDING_SETTINGS else AppDestination.TIMELINE
    }
}

/**
 * ウィジェットの内容を作る（android.* に依存しない。JVMユニットテストで検証できる）
 */
object WidgetContents {

    private val timeOnly by localized { DateTimeFormatter.ofPattern("H:mm", textLocale()) }
    private val dateTime by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_mmm_d_h_mm), textLocale()) }

    /**
     * @param snapshot 記録の状態（ServiceStateManager.currentStatus）
     * @param showPlaceNames 場所の名前を出すか（出さなければ「滞在中」とだけ出す。WidgetSettingsStore）
     */
    fun of(
        entries: List<TimelineEntry>,
        snapshot: RecordingSnapshot,
        now: Long,
        zone: ZoneId,
        showPlaceNames: Boolean = true
    ): WidgetContent {
        val status = snapshot.status
        val lastFixAt = snapshot.lastFixAt

        // 今の様子。最後の区間が続いている扱いでも、位置が新しいときだけ「今そこにいる」と言う
        val current = entries.lastOrNull()
        val fresh = status.locationIsCurrent
        val placeName = current?.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME
        var activity = WidgetActivity.NONE
        var mode: MovementMode? = null
        val headline = when (val s = current?.segment) {
            is VisitSegment -> {
                activity = WidgetActivity.STAY
                when {
                    !showPlaceNames -> if (fresh && s.isOngoing) txt(R.string.staying) else txt(R.string.last_known_staying)
                    fresh && s.isOngoing -> txt(R.string.at, placeName)
                    else -> txt(R.string.last_known, placeName)
                }
            }
            is TripSegment -> {
                activity = WidgetActivity.MOVE
                mode = s.mode
                if (fresh && s.isOngoing) txt(R.string.traveling_by, s.displayLabel) else txt(R.string.last_known_moving_by, s.displayLabel)
            }
            else -> when (status) {
                RecordingStatus.WAITING_FIRST_FIX -> txt(R.string.getting_your_location)
                RecordingStatus.STOPPED -> txt(R.string.no_records_today)
                else -> txt(R.string.no_records_yet_today)
            }
        }

        val summary = DaySummaries.of(entries)
        return WidgetContent(
            status = status,
            statusText = status.shortLabel,
            statusDetail = RecordingStatusTexts.detail(snapshot),
            activity = activity,
            mode = mode,
            headline = headline,
            distance = UiFormats.kilometers(summary.distanceMeters / 1000),
            places = txtCount(R.plurals.places_2, summary.placeCount, summary.placeCount),
            lastFix = lastFixAt.takeIf { it > 0L }?.let { txt(R.string.last_fix_3, formatTime(it, now, zone)) }
        )
    }

    /**
     * ウィジェットの選択画面のプレビュー用（固定の架空の内容。実際の位置・履歴は使わない）
     */
    fun sample(): WidgetContent = WidgetContent(
        status = RecordingStatus.RECORDING,
        statusText = RecordingStatus.RECORDING.shortLabel,
        statusDetail = null,
        activity = WidgetActivity.STAY,
        mode = null,
        headline = txt(R.string.at_a_cafe),
        distance = "2.5km",
        places = txt(R.string.n3_places),
        lastFix = txt(R.string.last_fix_9_41)
    )

    /** 今日なら時刻だけ、それより前なら日付も付ける */
    private fun formatTime(at: Long, now: Long, zone: ZoneId): String {
        val time = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (if (time.toLocalDate() == today) timeOnly else dateTime).format(time)
    }
}

/** 更新のボタンを置く場所 */
enum class RefreshPlacement {
    /** 置かない（入らない・プレビュー） */
    NONE,

    /** 1段目（状態の行）の右端 */
    TOP,

    /** 今日の要約の行の右端（要約の行はボタンより高いので、高さが増えない） */
    BOTTOM
}

/**
 * ウィジェットに出す項目（置いた大きさと文字の大きさから決める。android.* に依存しない）
 *
 * 文字を大きくする設定でも文字が欠けたり重なったりしないよう、入らない項目は出さない。
 * Glance の大きさの段階（WidgetSizes）は「少なくともこの大きさ」なので、実際にはもっと広いことがある（控えめに見積もる）。
 *
 * @property detailed 詳細（2段以上）のレイアウトか
 * @property showBadge 今の様子のアイコンを出すか
 * @property twoLines コンパクトで、状態と今いる場所の2行を出せるか（出せなければ1行にまとめる）
 * @property showStats 今日の移動距離・訪問場所数を出すか
 * @property showDetail 状態の補足を出すか（詳細のとき）
 * @property headlineLines 今いる場所の行数（詳細のとき）
 * @property showLastFix 最終測位の時刻を出すか（詳細で幅があるとき）
 * @property refresh 更新のボタンを置く場所（詳細のとき）
 * @property singleLineSp 1行にまとめるときの文字の大きさ（sp。入らなければ小さくする）
 * @property usedHeight 出す項目の高さの合計（dp。上下の余白を除く。テストで、入りきることを確かめる）
 * @property availableHeight 項目に使える高さ（dp。上下の余白を除く）
 */
data class WidgetLayoutPlan(
    val detailed: Boolean,
    val showBadge: Boolean,
    val twoLines: Boolean,
    val showStats: Boolean,
    val showDetail: Boolean,
    val headlineLines: Int,
    val showLastFix: Boolean,
    val refresh: RefreshPlacement,
    val singleLineSp: Float = WidgetLayouts.COMPACT_HEADLINE_SP,
    val usedHeight: Float,
    val availableHeight: Float
)

object WidgetLayouts {

    /** 大きさの段階（dp）。WidgetSizes はこれから作る */
    const val NARROW_WIDTH = 110f
    const val COMPACT_WIDTH = 180f
    const val WIDE_WIDTH = 250f
    const val COMPACT_HEIGHT = 48f
    const val COMPACT_TALL_HEIGHT = 72f
    const val DETAILED_HEIGHT = 110f
    const val DETAILED_TALL_HEIGHT = 160f

    /** 上下の余白（コンパクト・詳細） */
    const val COMPACT_PADDING = 8f
    const val DETAILED_PADDING = 10f

    /** 詳細の今の様子のアイコンの大きさ */
    const val DETAILED_BADGE = 36f

    /** 更新のボタンのタップできる範囲（外枠）と、その中のアイコンの大きさ */
    const val REFRESH_TOUCH = 28f
    const val REFRESH_ICON = 18f

    /** 段と段の間 */
    const val ROW_GAP = 4f

    /** 文字の大きさ（sp）。WidgetUi の文字と同じ値 */
    const val STATUS_SP = 12f
    const val COMPACT_HEADLINE_SP = 15f
    const val DETAILED_HEADLINE_SP = 18f
    const val DETAIL_SP = 12f
    const val STAT_LABEL_SP = 11f
    const val STAT_VALUE_SP = 16f

    /** 1行にまとめるときの、いちばん小さい文字（これより小さくすると読めない） */
    const val MIN_SINGLE_LINE_SP = 11f

    /** 1行の高さ（文字の大きさに対する比） */
    private const val LINE_HEIGHT = 1.15f

    fun plan(widthDp: Float, heightDp: Float, fontScale: Float, hasDetail: Boolean, hasStats: Boolean = true): WidgetLayoutPlan {
        fun line(sp: Float) = sp * fontScale * LINE_HEIGHT
        val wide = widthDp >= WIDE_WIDTH

        if (heightDp < DETAILED_HEIGHT) {
            val available = heightDp - COMPACT_PADDING * 2
            val twoLineHeight = line(STATUS_SP) + line(COMPACT_HEADLINE_SP)
            val twoLines = available >= twoLineHeight
            // 要約は2行（距離・場所数）なので、2行出せるときだけ
            val showStats = hasStats && wide && twoLines && line(14f) + line(11f) <= available
            // 1行でも入らない（文字がとても大きい）ときは、入る大きさまで小さくする
            val singleLineSp = (available / (fontScale * LINE_HEIGHT))
                .let { kotlin.math.floor(it) }
                .coerceIn(MIN_SINGLE_LINE_SP, COMPACT_HEADLINE_SP)
            return WidgetLayoutPlan(
                detailed = false,
                showBadge = widthDp >= COMPACT_WIDTH,
                twoLines = twoLines,
                showStats = showStats,
                showDetail = false,
                headlineLines = 1,
                showLastFix = false,
                refresh = RefreshPlacement.NONE,
                singleLineSp = singleLineSp,
                usedHeight = if (twoLines) twoLineHeight else line(singleLineSp),
                availableHeight = available
            )
        }

        val available = heightDp - DETAILED_PADDING * 2
        // 1段目: 状態（更新のボタンを置くなら、ボタンの外枠の高さ）。その下に少し間を空ける
        val topText = line(STATUS_SP) + ROW_GAP
        val topWithButton = maxOf(line(STATUS_SP), REFRESH_TOUCH) + ROW_GAP
        // 2段目: 今の様子のアイコンと、今いる場所（と補足）の高い方
        fun middle(lines: Int, detail: Boolean) =
            maxOf(DETAILED_BADGE, line(DETAILED_HEADLINE_SP) * lines + if (detail) line(DETAIL_SP) else 0f)
        // 3段目: 今日の要約。右端に更新のボタンを置くので、ボタンの外枠より低くはならない
        val stats = maxOf(line(STAT_LABEL_SP) + line(STAT_VALUE_SP), REFRESH_TOUCH)

        val showDetail = hasDetail && topText + middle(1, detail = true) <= available
        val showStats = hasStats && topText + middle(1, showDetail) + stats <= available
        // 要約を出すなら、ボタンは要約の行に置く。出さないなら、入れば1段目に置く
        val refresh = when {
            showStats -> RefreshPlacement.BOTTOM
            topWithButton + middle(1, showDetail) <= available -> RefreshPlacement.TOP
            else -> RefreshPlacement.NONE
        }
        val top = if (refresh == RefreshPlacement.TOP) topWithButton else topText
        val bottom = if (showStats) stats else 0f
        val headlineLines = if (top + middle(2, showDetail) + bottom <= available) 2 else 1
        return WidgetLayoutPlan(
            detailed = true,
            showBadge = true,
            twoLines = true,
            showStats = showStats,
            showDetail = showDetail,
            headlineLines = headlineLines,
            showLastFix = wide,
            refresh = refresh,
            usedHeight = top + middle(headlineLines, showDetail) + bottom,
            availableHeight = available
        )
    }
}
