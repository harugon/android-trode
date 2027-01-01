package com.harugon.trode.widget

import com.harugon.trode.timeline.TimelineEntry
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import com.harugon.trode.lock.AppLock
import android.content.Context
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.PreviewSizeMode
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import com.harugon.trode.BuildConfig
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.ui.navigation.AppLinks
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException

/**
 * ホーム画面のウィジェット: 記録の状態・今いる場所・今日の要約
 *
 * 記録が止まっていることに、アプリを開かなくても気づけるようにする。
 * 更新は記録の状態・日付が変わったとき（RecordingStatusUpdater）。位置が届くたびには描き直さない。
 * 予備として死活監視（15分ごと）でも更新する。
 * タップで、状態に合ったアプリの画面（問題があれば設定 → 記録、なければタイムライン）を開く。
 * 記録の開始・停止はウィジェットからはしない（アプリの画面で行う）。
 * 置いた大きさと文字の大きさに合わせて、出す項目を変える（WidgetUi・WidgetLayouts）。
 */
class StatusWidget : GlanceAppWidget() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun timelineRepository(): TimelineRepository
        fun serviceStateManager(): ServiceStateManager
        fun widgetSettingsStore(): WidgetSettingsStore
        fun appLock(): AppLock
        fun clock(): AppClock
    }

    companion object {
        private const val TAG = "StatusWidget"
        private const val PREFS_NAME = "status_widget"
        private const val KEY_PREVIEW_VERSION = "preview_version"

        /**
         * 置いてあるウィジェットをすべて更新する（置いていなければ、タイムラインを読まずにすぐ戻る）
         *
         * 失敗しても例外を投げない（呼ぶ側の記録・死活監視を止めない）。
         *
         * @return 更新できたか（置いていなくて何もしなかったときも true）。false なら次の確認でもう一度更新する
         */
        suspend fun refresh(context: Context): Boolean {
            return try {
                if (GlanceAppWidgetManager(context).getGlanceIds(StatusWidget::class.java).isNotEmpty()) {
                    StatusWidget().updateAll(context)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "ウィジェットを更新できませんでした: ${e.message}")
                false
            }
        }

        /**
         * ウィジェットの選択画面に出すプレビューを登録する（記録の状態・今日の経路の2つ。アプリの版ごとに1回）
         *
         * システムが呼び出しの回数を制限しているので、登録できたときだけ済みにする。
         * 対応していないランチャーでは、status_widget_info.xml の previewLayout が使われる。
         */
        suspend fun publishPreviews(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getInt(KEY_PREVIEW_VERSION, -1) == BuildConfig.VERSION_CODE) return
            try {
                val manager = GlanceAppWidgetManager(context)
                val results = listOf(
                    manager.setWidgetPreviews(StatusWidgetReceiver::class),
                    manager.setWidgetPreviews(RouteWidgetReceiver::class)
                )
                val result = results.firstOrNull { it != GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }
                    ?: GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
                if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
                    prefs.edit().putInt(KEY_PREVIEW_VERSION, BuildConfig.VERSION_CODE).apply()
                } else {
                    Log.d(TAG, "ウィジェットのプレビューを登録できませんでした（回数の制限）: $result")
                }
            } catch (e: Exception) {
                Log.w(TAG, "ウィジェットのプレビューを登録できませんでした: ${e.message}")
            }
        }
    }

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetSizes.ALL)

    override val previewSizeMode: PreviewSizeMode = SizeMode.Responsive(setOf(WidgetSizes.COMPACT_WIDE, WidgetSizes.DETAILED_WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
        val initial = load(entry, entry.appLock().enabled.value)
        provideContent {
            // 表示中にロックの設定を変えたら、読み直しを待たずに隠す（戻すときは、読み直せてから出す）
            val concealed by entry.appLock().enabled.collectAsState()
            val shown by produceState(initial, concealed) {
                if (value.concealed != concealed) value = load(entry, concealed)
            }
            val content = if (concealed) shown.conceal() else shown
            StatusWidgetTheme {
                StatusWidgetBody(
                    content,
                    onClick = actionStartActivity(AppLinks.intent(context, content.destination)),
                    onRefresh = actionRunCallback<RefreshWidgetAction>()
                )
            }
        }
    }

    /** ロックのために隠すなら、今日の記録は読まない（すぐに描ける） */
    private suspend fun load(entry: WidgetEntryPoint, concealed: Boolean): WidgetContent {
        val clock = entry.clock()
        val content = WidgetContents.of(
            entries = if (concealed) emptyList() else todayEntries(entry),
            // 記録の状態はアプリ・通知と同じ判定（RecordingStatusPolicy）を使う
            snapshot = entry.serviceStateManager().currentStatus(),
            now = clock.millis(),
            zone = clock.zone(),
            showPlaceNames = entry.widgetSettingsStore().showPlaceNames.value
        )
        return if (concealed) content.conceal() else content
    }

    /** ウィジェットの選択画面のプレビュー（固定の架空の内容。実際の位置・履歴は出さない） */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent {
            StatusWidgetTheme {
                StatusWidgetBody(WidgetContents.sample(), onClick = null)
            }
        }
    }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()
}

/** 今日の区間（今日はタイムラインと同じく、今の時刻を含む日。読めなければ空） */
internal suspend fun todayEntries(entry: StatusWidget.WidgetEntryPoint): List<TimelineEntry> {
    val zone = entry.clock().zone()
    val repository = entry.timelineRepository()
    val day = runCatching { repository.today(zone) }.getOrElse { entry.clock().today(zone) }
    return runCatching { repository.buildDay(day, repository.getPlaces(), zone) }.getOrDefault(emptyList())
}
