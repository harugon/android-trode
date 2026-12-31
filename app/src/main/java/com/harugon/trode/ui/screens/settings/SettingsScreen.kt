package com.harugon.trode.ui.screens.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.SettingsOverviewViewModel
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.ListDetailScaffold
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.components.RecordingHealthDialog
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.screens.DiagnosticsScreen
import com.harugon.trode.ui.screens.settings.SettingsCategory.*
import com.harugon.trode.update.AppUpdates

internal val SettingsCategory.icon: ImageVector
    get() = when (this) {
        RECORDING -> Icons.Default.GpsFixed
        DISPLAY -> Icons.Default.Palette
        PLACES -> Icons.Default.Place
        REGIONS -> Icons.Default.Public
        NOTIFICATIONS -> Icons.Default.Notifications
        DATA -> Icons.Default.Backup
        WEBHOOK -> Icons.Default.Webhook
        PRIVACY -> Icons.Default.PrivacyTip
        QUALITY -> Icons.AutoMirrored.Filled.FactCheck
        ADVANCED -> Icons.Default.Tune
        ABOUT -> Icons.Default.Info
    }

/**
 * 幅を変えても同じルートを使い、選択中のカテゴリを維持する。
 *
 * 左右に並べているときは、一覧がいつも見えていてほかのカテゴリへ直接移れるので、カテゴリの画面に「戻る」を出さない。
 *
 * @param home 設定のトップ。設定から開いたのでなければ null（「記録の問題」から開いたカテゴリなど。一覧を並べず、画面いっぱいに出す）
 * @param detailModifier 左右に並べているときに、右の詳細だけに付ける動き
 */
@Composable
internal fun SettingsScreen(
    home: ViewModelStoreOwner?,
    category: SettingsCategory?,
    section: SettingsSection?,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    onSelect: (String) -> Unit,
    detailModifier: Modifier = Modifier
) {
    val wide = home != null && LocalWindowLayout.current?.useListDetail == true
    val back = onBack.takeUnless { wide || category == null }
    SettingsPanes(wide, category, menu = { selected -> home?.let { SettingsMenu(it, selected, onSelect) } }) { detail ->
        Box(if (wide) detailModifier else Modifier) {
            when (detail) {
                RECORDING -> RecordingSettingsScreen(onBack = back, onNavigate = onNavigate)
                DISPLAY -> DisplaySettingsScreen(onBack = back, section = section) {
                    onNavigate(SettingsCategory.MAP_STYLE_ROUTE)
                }
                PLACES -> PlaceSettingsScreen(onBack = back, onNavigate = onNavigate, section = section)
                REGIONS -> RegionSettingsScreen(onBack = back)
                NOTIFICATIONS -> NotificationSettingsScreen(onBack = back)
                DATA -> DataSettingsScreen(back, onNavigate)
                WEBHOOK -> WebhookSettingsScreen(back, section == SettingsSection.WEBHOOK_OPTIONS)
                PRIVACY -> PrivacySettingsScreen(back, onNavigate)
                QUALITY -> DiagnosticsScreen(
                    onBack = back, onOpenQuality = { onNavigate(Routes.quality()) }, onOpenProblems = { onNavigate(Routes.recordProblems()) },
                    section = section
                )
                ADVANCED -> AdvancedSettingsScreen(onBack = back, onNavigate = onNavigate, section = section)
                ABOUT -> AboutSettingsScreen(onBack = back, section = section)
            }
        }
    }
}

/**
 * カテゴリから開く個別の画面（地図のスタイル・バックアップなど）
 *
 * 左右に並べているときは、一覧を残したまま右の詳細に出す（一覧では [parent] を選んだままにする）。
 *
 * @param home 設定のトップ。設定から開いたのでなければ null（タイムラインから開いた記録の確認など。画面いっぱいに出す）
 */
@Composable
internal fun SettingsSubScreen(
    home: ViewModelStoreOwner?,
    parent: SettingsCategory,
    onSelect: (String) -> Unit,
    detailModifier: Modifier,
    content: @Composable () -> Unit
) {
    val wide = home != null && LocalWindowLayout.current?.useListDetail == true
    SettingsPanes(wide, parent, menu = { selected -> home?.let { SettingsMenu(it, selected, onSelect) } }) {
        Box(if (wide) detailModifier else Modifier) { content() }
    }
}

@Composable
internal fun SettingsPanes(
    wide: Boolean,
    category: SettingsCategory?,
    menu: @Composable (SettingsCategory?) -> Unit,
    detail: @Composable (SettingsCategory) -> Unit
) {
    ListDetailScaffold(
        wide = wide,
        showDetail = category != null,
        list = { menu(if (wide) category ?: RECORDING else null) },
        detail = { detail(category ?: RECORDING) }
    )
}

internal fun Boolean.onOff() = if (this) txt(R.string.on) else txt(R.string.off)

/** @param home 検索語と一覧の位置を持つ設定のトップ（カテゴリを移っても保つ） */
@Composable
private fun SettingsMenu(
    home: ViewModelStoreOwner,
    selected: SettingsCategory?,
    onSelect: (String) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(home, key = "settingsMenu"),
    overview: SettingsOverviewViewModel = hiltViewModel(home)
) {
    val query by overview.query.collectAsStateWithLifecycle()
    val recording by viewModel.isServiceEnabled.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val map = LocalMapSettings.current
    val wifi by viewModel.wifiTrialEnabled.collectAsStateWithLifecycle()
    val poi by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
    val widget by viewModel.showWidgetPlaceNames.collectAsStateWithLifecycle()
    val params by viewModel.timelineParams.collectAsStateWithLifecycle()
    val backup by overview.backup.collectAsStateWithLifecycle()
    val dropbox by overview.dropbox.collectAsStateWithLifecycle()
    val webhook by overview.webhook.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showIssues by remember { mutableStateOf(false) }
    var issues by remember { mutableStateOf(overview.health.currentIssues()) }
    LifecycleResumeEffect(recording) {
        issues = overview.health.currentIssues()
        if (issues.isEmpty()) showIssues = false
        onPauseOrDispose { }
    }
    if (showIssues && issues.isNotEmpty()) {
        RecordingHealthDialog(
            issues = issues,
            onOpenSettings = { issue ->
                try {
                    context.startActivity(overview.health.settingsIntent(issue))
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(overview.health.fallbackIntent())
                }
            },
            onAcknowledge = {
                overview.health.acknowledge(issues)
                showIssues = false
            }
        )
    }
    val count by overview.todayCount.collectAsStateWithLifecycle()
    val regions by overview.regions.collectAsStateWithLifecycle()
    val summaries = mapOf(
        RECORDING to txt(R.string.permissions_battery_wi_fi, wifi.onOff()),
        DISPLAY to txt(R.string.pack_and_size, appearance.themeMode.label, map.label),
        PLACES to txt(R.string.home_work_automatic_venue_names, poi.onOff()),
        REGIONS to regions,
        NOTIFICATIONS to txt(R.string.place_names_in_widgets, widget.onOff()),
        DATA to txt(R.string.automatic_backup, (backup.enabled || dropbox.active).onOff()),
        WEBHOOK to when {
            webhook.isReady -> txt(R.string.webhook_on, webhook.frequency.label)
            webhook.enabled -> txt(R.string.check_the_destination_settings)
            else -> txt(R.string.webhook_off)
        },
        PRIVACY to txt(R.string.permissions_and_what_is_sent_out),
        QUALITY to (count?.let { txt(R.string.to_check_today_battery_logs, it) } ?: txt(R.string.recording_gaps_battery_logs)),
        ADVANCED to txt(R.string.gps_accuracy_m_stay_min, params.maxAccuracyM.toInt(), params.stayMinDurationMs / 60_000),
        ABOUT to txt(R.string.version_sources, BuildConfig.VERSION_NAME)
    )
    val listState = rememberLazyListState(overview.menuIndex, overview.menuOffset)
    SettingsDirectory(
        query, overview::search, selected, summaries,
        issue = issues.firstOrNull()?.takeIf { recording }?.title,
        onShowIssues = { showIssues = true },
        backupFailed = (backup.enabled && backup.lastError != null) || (dropbox.active && dropbox.lastError != null),
        onSelect = {
            overview.menuIndex = listState.firstVisibleItemIndex
            overview.menuOffset = listState.firstVisibleItemScrollOffset
            onSelect(it)
        },
        listState = listState,
        snackbar = rememberSettingsSnackbar(viewModel.messages)
    ) { RecordingStatusBlock(viewModel, onPermissions = { onSelect(Routes.ONBOARDING) }) { onSelect(QUALITY.route) } }
}

@Composable
internal fun SettingsDirectory(
    query: String,
    onSearch: (String) -> Unit,
    selected: SettingsCategory?,
    summaries: Map<SettingsCategory, String>,
    issue: String?,
    onShowIssues: () -> Unit,
    backupFailed: Boolean,
    onSelect: (String) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    recording: @Composable () -> Unit
) {
    val focus = LocalFocusManager.current
    val updatesAvailable = AppUpdates.isAvailable
    val results = remember(query, updatesAvailable) { searchSettings(query, updatesAvailable = updatesAvailable) }
    fun select(route: String) {
        focus.clearFocus()
        onSelect(route)
    }
    fun clear() {
        onSearch("")
        focus.clearFocus()
    }
    BackHandler(query.isNotEmpty()) { clear() }
    SettingsScaffold(txt(R.string.settings), null, snackbar, listState) {
        item("search") {
            SettingsSearchField(query, onSearch, ::clear)
        }
        val showRecording = matchesRecordingToggle(query)
        if (showRecording) item("recording") { recording() }
        if (query.isNotBlank()) {
            if (results.isEmpty() && !showRecording) item {
                Text(txt(R.string.no_settings_match_try_other_words))
            }
            items(results, key = { it.title }) { result ->
                SettingsCard {
                    SettingsClickableItem(result.category.icon, result.title, result.category.title.takeUnless { it == result.title }, {
                        select(result.destination)
                    })
                }
            }
        } else {
            if (issue != null) item {
                SettingsCard {
                    SettingsClickableItem(
                        Icons.Default.Warning, issue, txt(R.string.see_details_and_how_to_fix),
                        onShowIssues, hasWarning = true, showChevron = false
                    )
                }
            }
            if (backupFailed) item {
                SettingsCard {
                    SettingsClickableItem(
                        Icons.Default.Backup, txt(R.string.automatic_backup_failed), txt(R.string.see_details),
                        { select(Routes.BACKUP) }, hasWarning = true
                    )
                }
            }
            SettingsGroup.entries.forEach { group ->
                item { SettingsSectionHeader(group.title) }
                item(group.name) {
                    SettingsCategoryCard(group, selected, summaries) { select(it.route) }
                }
            }
        }
    }
}

@Composable
internal fun SettingsCategoryCard(
    group: SettingsGroup,
    selected: SettingsCategory?,
    summaries: Map<SettingsCategory, String>,
    onSelect: (SettingsCategory) -> Unit
) {
    SettingsCard {
        SettingsCategory.entries.filter { it.group == group }.forEachIndexed { index, category ->
            if (index > 0) SettingsDivider()
            SettingsClickableItem(
                category.icon, category.title, summaries[category], { onSelect(category) },
                showChevron = selected == null,
                isSelected = selected == category
            )
        }
    }
}

@Composable
internal fun SettingsSearchField(query: String, onChange: (String) -> Unit, onClear: () -> Unit, label: String = txt(R.string.search_settings)) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        leadingIcon = { Icon(Icons.Default.Search, null) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        trailingIcon = if (query.isEmpty()) null else {
            { IconButton(onClick = onClear) { Icon(Icons.Default.Close, txt(R.string.clear_search)) } }
        }
    )
}
