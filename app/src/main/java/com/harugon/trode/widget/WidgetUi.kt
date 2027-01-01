package com.harugon.trode.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.service.RecordingStatus
import com.harugon.trode.timeline.MovementMode

/**
 * ウィジェットの表示（実際のウィジェットと、ウィジェットの選択画面のプレビューで共用する）
 *
 * 大きさで2つのレイアウトを切り替える:
 * - コンパクト（1段）: 記録の状態と、今いる場所・移動の様子を中心に短く。幅があれば今日の要約も小さく出す
 * - 詳細（2段以上）: 状態・最終測位、今いる場所・移動の様子、今日の移動距離と訪問場所数・更新のボタンを階層的に
 * どの項目を出すかは、置いた大きさと文字の大きさから決める（WidgetLayouts.plan）。
 */
object WidgetSizes {
    private fun size(width: Float, height: Float) = DpSize(width.dp, height.dp)

    /** 細いコンパクト（2×1 程度） */
    val NARROW = size(WidgetLayouts.NARROW_WIDTH, WidgetLayouts.COMPACT_HEIGHT)

    /** コンパクト（3×1 相当） */
    val COMPACT = size(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.COMPACT_HEIGHT)

    /** 幅の広いコンパクト（4×1 相当。今日の要約も出す） */
    val COMPACT_WIDE = size(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_HEIGHT)

    /** 背の高い1段（文字を大きくしても2行を出せるように） */
    val NARROW_TALL = size(WidgetLayouts.NARROW_WIDTH, WidgetLayouts.COMPACT_TALL_HEIGHT)
    val COMPACT_TALL = size(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.COMPACT_TALL_HEIGHT)
    val COMPACT_WIDE_TALL = size(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_TALL_HEIGHT)

    /** 詳細（3×2 相当） */
    val DETAILED = size(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.DETAILED_HEIGHT)

    /** 幅の広い詳細（4×2 相当） */
    val DETAILED_WIDE = size(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT)

    /** 背の高い詳細（今いる場所を2行で出す） */
    val DETAILED_TALL = size(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.DETAILED_TALL_HEIGHT)
    val DETAILED_WIDE_TALL = size(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_TALL_HEIGHT)

    val ALL = setOf(
        NARROW, COMPACT, COMPACT_WIDE,
        NARROW_TALL, COMPACT_TALL, COMPACT_WIDE_TALL,
        DETAILED, DETAILED_WIDE, DETAILED_TALL, DETAILED_WIDE_TALL
    )
}

/**
 * @param onClick タップしたとき（アプリの画面を開く）。プレビューでは null
 * @param onRefresh 更新のボタンを押したとき。プレビューでは null（ボタンを出さない）
 */
@Composable
fun StatusWidgetBody(content: WidgetContent, onClick: Action?, onRefresh: Action? = null) {
    val size = LocalSize.current
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val plan = WidgetLayouts.plan(size.width.value, size.height.value, fontScale, hasDetail = content.statusDetail != null, hasStats = !content.concealed)
    var modifier = GlanceModifier
        .fillMaxSize()
        // システムのウィジェットの背景として扱わせ、角丸を端末（ランチャー）の角丸に合わせる
        .appWidgetBackground()
        // テープのピンク（StatusWidgetTheme）
        .background(GlanceTheme.colors.surface)
        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
        .padding(
            horizontal = 14.dp,
            vertical = (if (plan.detailed) WidgetLayouts.DETAILED_PADDING else WidgetLayouts.COMPACT_PADDING).dp
        )
    if (onClick != null) modifier = modifier.clickable(onClick)
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        if (plan.detailed) {
            DetailedLayout(content, plan, onRefresh)
        } else {
            CompactLayout(content, plan)
        }
    }
}

@Composable
private fun CompactLayout(content: WidgetContent, plan: WidgetLayoutPlan) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (plan.showBadge) {
            ActivityBadge(content, size = 36)
            Spacer(GlanceModifier.width(10.dp))
        }
        Column(modifier = GlanceModifier.defaultWeight()) {
            if (plan.twoLines) {
                StatusLine(content)
                Text(
                    content.headline,
                    style = TextStyle(
                        fontSize = WidgetLayouts.COMPACT_HEADLINE_SP.sp,
                        fontWeight = FontWeight.Bold,
                        color = GlanceTheme.colors.onSurface
                    ),
                    maxLines = 1
                )
            } else {
                // 1行しか入らない（文字が大きい）: 状態のアイコンと、問題があれば状態・なければ今いる場所
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusIcon(content, size = 16)
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        content.singleLine,
                        style = TextStyle(
                            fontSize = plan.singleLineSp.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (content.status == RecordingStatus.RECORDING) GlanceTheme.colors.onSurface else toneColor(content)
                        ),
                        maxLines = 1
                    )
                }
            }
        }
        if (plan.showStats) {
            Spacer(GlanceModifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    content.distance,
                    style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface),
                    maxLines = 1
                )
                Text(
                    content.places,
                    style = TextStyle(fontSize = 11.sp, color = GlanceTheme.colors.onSurfaceVariant),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DetailedLayout(content: WidgetContent, plan: WidgetLayoutPlan, onRefresh: Action?) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        // 1段目: 記録の状態・最終測位・更新のボタン
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = GlanceModifier.defaultWeight()) { StatusLine(content) }
            if (plan.showLastFix) {
                content.lastFix?.let {
                    Text(it, style = TextStyle(fontSize = 11.sp, color = GlanceTheme.colors.onSurfaceVariant), maxLines = 1)
                }
            }
            if (plan.refresh == RefreshPlacement.TOP && onRefresh != null) {
                Spacer(GlanceModifier.width(8.dp))
                RefreshButton(onRefresh)
            }
        }
        Spacer(GlanceModifier.height(WidgetLayouts.ROW_GAP.dp))
        // 2段目: 今いる場所・移動の様子（いちばん大きく）
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ActivityBadge(content, size = WidgetLayouts.DETAILED_BADGE.toInt())
            Spacer(GlanceModifier.width(10.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    content.headline,
                    style = TextStyle(
                        fontSize = WidgetLayouts.DETAILED_HEADLINE_SP.sp,
                        fontWeight = FontWeight.Bold,
                        color = GlanceTheme.colors.onSurface
                    ),
                    maxLines = plan.headlineLines
                )
                if (plan.showDetail) {
                    content.statusDetail?.let {
                        Text(
                            it,
                            style = TextStyle(
                                fontSize = WidgetLayouts.DETAIL_SP.sp,
                                color = if (content.warning) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }
        if (plan.showStats) {
            Spacer(GlanceModifier.defaultWeight())
            // 3段目: 今日の要約（補助情報）と、更新のボタン（要約の行はボタンより高いので、高さが増えない）
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Stat(label = txt(R.string.todays_trips), value = content.distance, modifier = GlanceModifier.defaultWeight())
                Stat(label = txt(R.string.visits_2), value = content.places, modifier = GlanceModifier.defaultWeight())
                if (plan.refresh == RefreshPlacement.BOTTOM && onRefresh != null) RefreshButton(onRefresh)
            }
        }
    }
}

/** 状態の色（経路のウィジェットではアプリの RecordingStatus.color とそろえる。記録の状態のウィジェットでは StatusWidgetTheme が決める） */
@Composable
private fun toneColor(content: WidgetContent): ColorProvider = when (content.tone) {
    RecordingStatus.Tone.NORMAL -> GlanceTheme.colors.primary
    RecordingStatus.Tone.NEUTRAL -> GlanceTheme.colors.onSurfaceVariant
    RecordingStatus.Tone.CAUTION -> GlanceTheme.colors.tertiary
    RecordingStatus.Tone.ERROR -> GlanceTheme.colors.error
}

/** 状態ごとのアイコン（色だけに頼らない。アプリの RecordingStatus.icon と同じ意味の図柄） */
private fun statusIcon(status: RecordingStatus): Int = when (status) {
    RecordingStatus.RECORDING -> R.drawable.ic_widget_recording
    RecordingStatus.STOPPED -> R.drawable.ic_widget_paused
    RecordingStatus.WAITING_FIRST_FIX -> R.drawable.ic_widget_searching
    RecordingStatus.LOCATION_DELAYED -> R.drawable.ic_widget_delayed
    RecordingStatus.LOCATION_STALE -> R.drawable.ic_widget_warning
    RecordingStatus.NEEDS_RECOVERY -> R.drawable.ic_widget_error
    RecordingStatus.SAVE_FAILED -> R.drawable.ic_widget_storage
    RecordingStatus.LOCATION_OFF -> R.drawable.ic_widget_location_off
    RecordingStatus.NO_PERMISSION -> R.drawable.ic_widget_lock
}

@Composable
private fun StatusIcon(content: WidgetContent, size: Int) {
    Image(
        provider = ImageProvider(statusIcon(content.status)),
        contentDescription = null,
        modifier = GlanceModifier.size(size.dp),
        colorFilter = ColorFilter.tint(toneColor(content))
    )
}

/** 記録の状態（小さなアイコン + 文言。経路のウィジェットでも使う） */
@Composable
internal fun StatusLine(content: WidgetContent) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusIcon(content, size = 14)
        Spacer(GlanceModifier.width(4.dp))
        Text(
            content.statusText,
            style = TextStyle(fontSize = WidgetLayouts.STATUS_SP.sp, fontWeight = FontWeight.Medium, color = toneColor(content)),
            maxLines = 1
        )
    }
}

/** 更新のボタン（今の状態を読み直して描き直すだけ。GPS は動かさない） */
@Composable
private fun RefreshButton(onRefresh: Action) {
    Box(
        modifier = GlanceModifier
            .size(WidgetLayouts.REFRESH_TOUCH.dp)
            .cornerRadius((WidgetLayouts.REFRESH_TOUCH / 2).dp)
            .clickable(onRefresh)
            .semantics { contentDescription = txt(R.string.update_widget) },
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_widget_refresh),
            contentDescription = null,
            modifier = GlanceModifier.size(WidgetLayouts.REFRESH_ICON.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant)
        )
    }
}

/** 今の様子のアイコン（土の色の丸に、テープのピンクの絵） */
@Composable
private fun ActivityBadge(content: WidgetContent, size: Int) {
    Box(
        modifier = GlanceModifier
            .size(size.dp)
            .cornerRadius((size / 2).dp)
            .background(GlanceTheme.colors.onSurface),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(activityIcon(content)),
            contentDescription = when (content.activity) {
                WidgetActivity.STAY -> txt(R.string.stay_3)
                WidgetActivity.MOVE -> txt(R.string.trip_2)
                WidgetActivity.NONE -> null
            },
            modifier = GlanceModifier.size((size * 0.55).toInt().dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.surface)
        )
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: GlanceModifier) {
    Column(modifier = modifier) {
        Text(
            label,
            style = TextStyle(fontSize = WidgetLayouts.STAT_LABEL_SP.sp, color = GlanceTheme.colors.onSurfaceVariant),
            maxLines = 1
        )
        Text(
            value,
            style = TextStyle(
                fontSize = WidgetLayouts.STAT_VALUE_SP.sp,
                fontWeight = FontWeight.Medium,
                color = GlanceTheme.colors.onSurface
            ),
            maxLines = 1
        )
    }
}

private fun activityIcon(content: WidgetContent): Int = when (content.activity) {
    WidgetActivity.STAY -> R.drawable.ic_widget_place
    WidgetActivity.MOVE -> when (content.mode) {
        MovementMode.RUNNING -> R.drawable.ic_widget_run
        MovementMode.BICYCLE -> R.drawable.ic_widget_bike
        MovementMode.VEHICLE -> R.drawable.ic_widget_car
        MovementMode.WALKING, null -> R.drawable.ic_widget_walk
    }
    WidgetActivity.NONE -> if (content.concealed) R.drawable.ic_widget_lock else R.drawable.ic_widget_searching
}
