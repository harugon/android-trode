package com.harugon.trode.ui.screens.settings

import android.Manifest
import com.harugon.trode.BuildConfig
import com.harugon.trode.analytics.AnalyticsConsent
import android.content.pm.PackageManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.PhotoAccess
import com.harugon.trode.ui.SettingsOverviewViewModel
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.navigation.Routes

@Composable
internal fun PrivacySettingsScreen(
    onBack: (() -> Unit)?,
    onNavigate: (String) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    overview: SettingsOverviewViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val poi by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
    val source by viewModel.poiSource.collectAsStateWithLifecycle()
    val osmFallback by viewModel.osmFallback.collectAsStateWithLifecycle()
    val route by viewModel.routeLookupEnabled.collectAsStateWithLifecycle()
    val dropbox by overview.dropbox.collectAsStateWithLifecycle()
    val webhook by overview.webhook.collectAsStateWithLifecycle()
    val crash by overview.crashEnabled.collectAsStateWithLifecycle()
    val gapReports by overview.gapReportsEnabled.collectAsStateWithLifecycle()
    val map = LocalMapSettings.current.effective
    var permissions by remember { mutableStateOf("") }
    LifecycleResumeEffect(context) {
        val background = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val location = when {
            !RecordingPermissions.hasLocation(context) -> "未許可"
            else -> (if (background) "常に許可" else "使用中のみ") +
                if (RecordingPermissions.isApproximateOnly(context)) "（おおよそ）" else "（正確）"
        }
        val activity = if (RecordingPermissions.hasActivityRecognition(context)) "許可" else "未許可"
        val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled().onOff()
        val photos = when (viewModel.photoAccess()) {
            PhotoAccess.FULL -> "すべて許可"
            PhotoAccess.PARTIAL -> "一部のみ許可"
            PhotoAccess.NONE -> "未許可"
        }
        permissions = "位置情報　$location\n身体活動　$activity\n通知　$notifications\n写真　$photos"
        onPauseOrDispose { }
    }
    SettingsScaffold(SettingsCategory.PRIVACY.title, onBack) {
        item {
            SettingsCard {
                SettingsClickableItem(
                    Icons.Default.Security, "端末の権限を確認・変更", permissions,
                    { context.startActivity(overview.health.fallbackIntent()) }, showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.PrivacyTip, "プライバシーポリシー", "保存する情報・外部通信・削除方法",
                    { onNavigate(Routes.PRIVACY) }
                )
            }
        }
        item { SettingsSectionHeader("外部への送信") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    Icons.Default.Map, "地図の表示", "${map.label} から表示範囲の地図を取得",
                    { onNavigate(SettingsCategory.MAP_STYLE_ROUTE) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Storefront, "施設名の自動取得",
                    when {
                        !poi -> "オフ"
                        source == PoiSource.FSQ_OS_PLACES && osmFallback ->
                            "オン・${source.label} を端末内で検索。データのない国では座標を ${PoiSource.OPEN_STREET_MAP.label} に送信"
                        source == PoiSource.FSQ_OS_PLACES -> "オン・${source.label} を端末内で検索（座標の送信なし）"
                        else -> "オン・滞在先の座標を ${source.label} に送信"
                    },
                    { onNavigate(SettingsSection.POI.route) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Train, "電車・車の自動判別",
                    if (route) "オン・経路の一部を OpenStreetMap に送信" else "オフ",
                    { onNavigate(SettingsSection.TRIP.route) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Webhook, "Webhook",
                    if (webhook.isReady) "オン・タイムラインを送信（${webhook.detail.label}）" else "オフ",
                    { onNavigate(SettingsCategory.WEBHOOK.route) }
                )
                if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) {
                    SettingsDivider()
                    SettingsClickableItem(
                        Icons.Default.Backup, "Dropbox",
                        if (dropbox.active) "オン・選んだ記録を自動バックアップ" else "オフ",
                        { onNavigate(Routes.BACKUP) }
                    )
                }
                if (overview.crashAvailable) {
                    SettingsDivider()
                    SettingsClickableItem(
                        Icons.Default.BugReport, "クラッシュの送信",
                        if (crash && gapReports) "オン・記録の途切れも送信" else crash.onOff(),
                        { onNavigate(SettingsSection.CRASHES.route) }
                    )
                }
            }
        }
        if (overview.analytics.isAvailable) item {
            val consent by overview.analytics.consent.collectAsStateWithLifecycle()
            SettingsCard {
                SettingsToggleItem(
                    Icons.Default.Analytics, "利用状況を送る",
                    "使った画面や機能、途切れ・手直しの数の範囲、動作と通信の速さを開発者（Google の Firebase）へ送り、お知らせを受け取ります。位置・場所・検索した言葉は送りません。" +
                        "オフにするとすぐに止まり、未送信の分と計測用の ID を消します",
                    checked = consent == AnalyticsConsent.GRANTED,
                    onCheckedChange = overview.analytics::answer
                )
            }
        }
        item { SettingsFootnote("自動取得がオフでも、施設を外部サービスで手動検索すると座標などを送信します。その他の通信はプライバシーポリシーで確認できます。") }
    }
}
