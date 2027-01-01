package com.harugon.trode.widget

import android.content.Context
import android.content.res.Configuration
import android.util.Log
import androidx.compose.runtime.Composable
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.PreviewSizeMode
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.harugon.trode.time.today
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException

/**
 * ホーム画面のウィジェット: 今日の経路の図
 *
 * 今日の移動を線で、滞在した場所を点で描いた小さな図と、記録の状態・今日の移動距離・訪問場所数を出す。
 * 地図は描かない（線と点だけ）ので、どこの街かは分からない。
 * 更新は記録中の確認のついで（[RouteWidgetSchedule] の間隔ごと）と、記録の開始・停止・死活監視のとき。
 * タップでタイムラインを開く。
 */
class RouteWidget : GlanceAppWidget() {

    companion object {
        private const val TAG = "RouteWidget"

        /** 置いてあるウィジェットをすべて更新する（置いていなければすぐ戻る。失敗しても例外を投げない） */
        /**
         * 描き直しの合図（数字が増えるたびに、表示中のウィジェットが中身を読み直す）
         *
         * Glance は表示中（セッションが続いている間）に updateAll しても provideGlance を呼び直さず、
         * 組み立て直すだけなので、合図を見て読み直さないと前の中身のまま描かれる。
         */
        private val refreshes = MutableStateFlow(0L)

        suspend fun refresh(context: Context): Boolean {
            refreshes.update { it + 1 }
            return try {
                if (GlanceAppWidgetManager(context).getGlanceIds(RouteWidget::class.java).isNotEmpty()) {
                    RouteWidget().updateAll(context)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "経路のウィジェットを更新できませんでした: ${e.message}")
                false
            }
        }

        /** 選択画面のプレビューの大きさ（4×2 相当） */
        private val PREVIEW_SIZE = DpSize(WidgetLayouts.WIDE_WIDTH.dp, WidgetLayouts.DETAILED_TALL_HEIGHT.dp)
    }

    /** 図は置いた大きさぴったりの画像にする（大きさの段階ごとに画像を作ると、画像の合計が大きくなる） */
    override val sizeMode: SizeMode = SizeMode.Exact

    override val previewSizeMode: PreviewSizeMode = SizeMode.Responsive(setOf(PREVIEW_SIZE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, StatusWidget.WidgetEntryPoint::class.java)
        val startedAt = refreshes.value
        val initial = load(entry, entry.appLock().enabled.value)
        provideContent {
            // 表示中に描き直しを頼まれたら、記録の状態・今日の移動・場所名の設定を読み直す
            val requested by refreshes.collectAsState()
            val concealed by entry.appLock().enabled.collectAsState()
            val shown by produceState(initial, requested, concealed) {
                if (requested != startedAt || value.content.concealed != concealed) value = load(entry, concealed)
            }
            RouteWidgetTheme {
                RouteWidgetBody(
                    if (concealed) shown.content.conceal() else shown.content,
                    shown.sketch,
                    onClick = actionStartActivity(AppLinks.intent(context, AppDestination.TIMELINE))
                )
            }
        }
    }

    /** ウィジェットに描く中身（記録の状態と今日の要約、経路の図） */
    private class Shown(val content: WidgetContent, val sketch: RouteSketch)

    /** ロックのために隠すなら、今日の記録は読まない（すぐに描ける） */
    private suspend fun load(entry: StatusWidget.WidgetEntryPoint, concealed: Boolean): Shown {
        val clock = entry.clock()
        val zone = clock.zone()
        val entries = if (concealed) emptyList() else todayEntries(entry)
        val content = WidgetContents.of(
            entries = entries,
            snapshot = entry.serviceStateManager().currentStatus(),
            now = clock.millis(),
            zone = zone,
            showPlaceNames = entry.widgetSettingsStore().showPlaceNames.value
        )
        return Shown(if (concealed) content.conceal() else content, RouteSketches.of(entries))
    }

    /** ウィジェットの選択画面のプレビュー（架空の形と数字。実際の位置・履歴は出さない） */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent {
            RouteWidgetTheme {
                RouteWidgetBody(WidgetContents.sample(), RouteSketches.sample(), onClick = null)
            }
        }
    }
}

class RouteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RouteWidget()
}

/**
 * 経路のウィジェットを描き直す間隔（android.* に依存しない）
 *
 * 記録中は1分ごとに状態を確かめるが、図は位置が少し増えても見た目がほとんど変わらないので、[MIN_INTERVAL_MS] ごとに描く。
 * 記録の状態か日付が変わったとき、記録の開始・停止・死活監視（force）では間隔にかかわらず描く。
 */
class RouteWidgetSchedule(private val minIntervalMs: Long = MIN_INTERVAL_MS) {
    private var renderedAt = 0L
    private var renderedKey: Any? = null

    /**
     * @param key 描いた内容の目印（記録の状態と日付、ロックのために隠したか）。変わったら間隔にかかわらず描く
     *   （日付が変わったのに昨日の経路を出し続けたり、記録の停止・測位の異常が遅れて出たりしないように）
     */
    fun shouldRender(key: Any, now: Long, force: Boolean): Boolean =
        force || renderedAt <= 0L || key != renderedKey || now - renderedAt !in 0 until minIntervalMs

    fun rendered(key: Any, now: Long) {
        renderedKey = key
        renderedAt = now
    }

    companion object {
        const val MIN_INTERVAL_MS = 10 * 60 * 1000L
    }
}

/**
 * @param onClick タップしたとき（タイムラインを開く）。プレビューでは null
 */
@Composable
fun RouteWidgetBody(content: WidgetContent, sketch: RouteSketch, onClick: Action?) {
    val context = LocalContext.current
    val size = LocalSize.current
    val fontScale = context.resources.configuration.fontScale
    val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val padding = WidgetLayouts.DETAILED_PADDING
    // 1段目（状態と今日の要約）の高さ。残りを図にする
    val stacked = RouteWidgetLayout.stacksHeader(size.width.value, fontScale)
    val headerHeight = RouteWidgetLayout.headerHeight(stacked, fontScale)
    val imageWidth = size.width.value - RouteWidgetLayout.SIDE_PADDING * 2
    val imageHeight = size.height.value - padding * 2 - headerHeight

    var modifier = GlanceModifier
        .fillMaxSize()
        .appWidgetBackground()
        .background(GlanceTheme.colors.surface)
        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
        .padding(horizontal = RouteWidgetLayout.SIDE_PADDING.dp, vertical = padding.dp)
    if (onClick != null) modifier = modifier.clickable(onClick)
    Column(modifier = modifier) {
        if (content.concealed) {
            StatusLine(content)
        } else if (stacked) {
            // 幅が狭い・文字が大きいときは、記録の状態と今日の要約を2段にする（横に並べると状態の文字が切れる）
            StatusLine(content)
            DaySummaryLine(content)
        } else {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = GlanceModifier.defaultWeight()) { StatusLine(content) }
                Spacer(GlanceModifier.width(8.dp))
                DaySummaryLine(content)
            }
        }
        Spacer(GlanceModifier.height(WidgetLayouts.ROW_GAP.dp))
        Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
            if (content.concealed || sketch.isEmpty || imageWidth < MIN_IMAGE_DP || imageHeight < MIN_IMAGE_DP) {
                Text(
                    if (sketch.isEmpty && !content.concealed) txt(R.string.no_trips_yet_today) else content.headline,
                    style = TextStyle(fontSize = WidgetLayouts.DETAIL_SP.sp, color = GlanceTheme.colors.onSurfaceVariant),
                    maxLines = 2
                )
            } else {
                Image(
                    provider = ImageProvider(
                        RouteSketchRenderer.render(sketch, imageWidth, imageHeight, context.resources.displayMetrics.density, night)
                    ),
                    contentDescription = txt(R.string.drawing_of_todays_route_traveled, content.distance, content.places),
                    modifier = GlanceModifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

/** 図を出すいちばん小さい大きさ（dp。これより小さいと線が見分けられないので、文字にする） */
private const val MIN_IMAGE_DP = 40f

/** 今日の要約（移動した距離と訪れた場所の数） */
@Composable
private fun DaySummaryLine(content: WidgetContent) {
    Text(
        txt(R.string.range_and_duration, content.distance, content.places),
        style = TextStyle(fontSize = WidgetLayouts.STATUS_SP.sp, fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface),
        maxLines = 1
    )
}

/**
 * 経路のウィジェットの1段目の並べ方（android.* に依存しない）
 */
object RouteWidgetLayout {
    /** 左右の余白（dp） */
    const val SIDE_PADDING = 14f

    /** 記録の状態と今日の要約を横に並べるのに要る幅（dp、文字の大きさ 1.0 のとき） */
    const val ONE_ROW_WIDTH = 200f

    /** 置いた幅と文字の大きさから、1段目を2段に分けるか */
    fun stacksHeader(widthDp: Float, fontScale: Float): Boolean =
        widthDp - SIDE_PADDING * 2 < ONE_ROW_WIDTH * fontScale

    /** 1段目の高さ（dp） */
    fun headerHeight(stacked: Boolean, fontScale: Float): Float {
        val line = WidgetLayouts.STATUS_SP * fontScale * 1.15f
        return (if (stacked) line * 2 else line) + WidgetLayouts.ROW_GAP
    }
}
