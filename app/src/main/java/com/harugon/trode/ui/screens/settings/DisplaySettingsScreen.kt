package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapLanguage
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.ui.PhotoAccess
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.theme.ThemeMode

/**
 * 設定 → 地図と表示（画面の明るさ・壁紙の色・地図・写真）
 */
@Composable
internal fun DisplaySettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?,
    section: SettingsSection? = null,
    onOpenMapStyle: () -> Unit
) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    // 実際に表示しているスタイル（ダークの切り替えを含む）
    val appliedMap = LocalMapSettings.current
    val photosEnabled by viewModel.photosEnabled.collectAsStateWithLifecycle()
    val screenshotsShown by viewModel.screenshotsShown.collectAsStateWithLifecycle()

    var showThemeDialog by rememberSaveable { mutableStateOf(section == SettingsSection.THEME) }
    if (showThemeDialog) {
        OptionPickerDialog(
            title = txt(R.string.light_or_dark),
            description = txt(R.string.in_dark_mode_timeline_colors_also_match),
            options = ThemeMode.entries.map { it to it.label },
            selected = appearance.themeMode,
            onSelect = {
                viewModel.setThemeMode(it)
                showThemeDialog = false
            },
            onDismiss = { showThemeDialog = false }
        )
    }

    var showLanguageDialog by rememberSaveable { mutableStateOf(section == SettingsSection.MAP_LANGUAGE) }
    if (showLanguageDialog) {
        OptionPickerDialog(
            title = txt(R.string.map_language),
            description = txt(R.string.used_for_place_names_on_mapbox_and),
            options = MapLanguage.entries.map { it to it.label },
            selected = appliedMap.language,
            onSelect = {
                viewModel.setMapLanguage(it)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false }
        )
    }

    // 写真の権限は設定アプリで変えられるので、画面に戻るたびに読み直す
    var photoAccess by remember { mutableStateOf(viewModel.photoAccess()) }
    LifecycleResumeEffect(Unit) {
        photoAccess = viewModel.photoAccess()
        if (photoAccess == PhotoAccess.NONE && photosEnabled) viewModel.setPhotosEnabled(false)
        onPauseOrDispose { }
    }
    val photoPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        photoAccess = viewModel.photoAccess()
        viewModel.setPhotosEnabled(true)
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(
        SettingsCategory.DISPLAY.title, onBack, snackbarHostState,
        listState = rememberLazyListState(if (section == SettingsSection.PHOTOS) 4 else 0)
    ) {
        item { SettingsSectionHeader(txt(R.string.screen)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DarkMode,
                    title = txt(R.string.light_or_dark),
                    subtitle = appearance.themeMode.label,
                    onClick = { showThemeDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Palette,
                    title = txt(R.string.use_wallpaper_colors),
                    subtitle = txt(R.string.matches_buttons_headings_and_the_color),
                    checked = appearance.dynamicColor,
                    onCheckedChange = viewModel::setDynamicColor
                )
            }
        }

        // 地図（背景のスタイル。メインの地図・移動のカードの地図の両方に使う）
        item { SettingsSectionHeader(txt(R.string.map)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Layers,
                    title = txt(R.string.map_style),
                    subtitle = appliedMap.summary + txt(R.string.mapbox_settings),
                    onClick = onOpenMapStyle
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Language,
                    title = txt(R.string.map_language),
                    subtitle = appliedMap.language.label,
                    onClick = { showLanguageDialog = true },
                    showChevron = false
                )
            }
        }

        // 写真（撮影時刻でタイムラインに付ける）
        item { SettingsSectionHeader(txt(R.string.photos)) }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.PhotoLibrary,
                    title = txt(R.string.show_photos_in_the_timeline),
                    subtitle = when {
                        !photosEnabled -> txt(R.string.shows_photos_with_the_stays_and_trips)
                        photoAccess == PhotoAccess.PARTIAL ->
                            txt(R.string.only_the_photos_you_selected_are_allowed)
                        else -> txt(R.string.photos_are_shown_with_the_stays_and)
                    },
                    checked = photosEnabled,
                    onCheckedChange = { enabled ->
                        if (!enabled) viewModel.setPhotosEnabled(false)
                        else if (photoAccess != PhotoAccess.NONE) viewModel.setPhotosEnabled(true)
                        else photoPermissionLauncher.launch(DevicePhotos.PERMISSIONS)
                    }
                )
                if (photosEnabled) {
                    SettingsDivider()
                    SettingsToggleItem(
                        icon = Icons.Default.Screenshot,
                        title = txt(R.string.show_screenshots_too),
                        subtitle = txt(R.string.show_screenshots_too_note),
                        checked = screenshotsShown,
                        onCheckedChange = viewModel::setScreenshotsShown
                    )
                }
            }
        }
    }
}
