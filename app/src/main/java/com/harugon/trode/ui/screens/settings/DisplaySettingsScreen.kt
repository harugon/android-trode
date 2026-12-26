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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

    var showThemeDialog by rememberSaveable { mutableStateOf(section == SettingsSection.THEME) }
    if (showThemeDialog) {
        OptionPickerDialog(
            title = "画面の明るさ",
            description = "ダークにすると、タイムラインの色も暗い背景に合わせます",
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
            title = "地図の表示言語",
            description = "Mapbox と OpenFreeMap の地名に使います。翻訳がない場合は現地語で表示します。国土地理院は日本語のままです。",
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
        item { SettingsSectionHeader("画面") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DarkMode,
                    title = "画面の明るさ",
                    subtitle = appearance.themeMode.label,
                    onClick = { showThemeDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Palette,
                    title = "壁紙の色を使う",
                    subtitle = "ボタンや見出し、滞在の色を端末の壁紙に合わせます（オフのときは Trode の色）",
                    checked = appearance.dynamicColor,
                    onCheckedChange = viewModel::setDynamicColor
                )
            }
        }

        // 地図（背景のスタイル。メインの地図・移動のカードの地図の両方に使う）
        item { SettingsSectionHeader("地図") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Layers,
                    title = "地図のスタイル",
                    subtitle = appliedMap.summary + "・Mapbox の設定",
                    onClick = onOpenMapStyle
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Language,
                    title = "地図の表示言語",
                    subtitle = appliedMap.language.label,
                    onClick = { showLanguageDialog = true },
                    showChevron = false
                )
            }
        }

        // 写真（撮影時刻でタイムラインに付ける）
        item { SettingsSectionHeader("写真") }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.PhotoLibrary,
                    title = "写真をタイムラインに表示",
                    subtitle = when {
                        !photosEnabled -> "その時間に撮った写真を、滞在・移動に並べます（写真の位置情報は使いません）"
                        photoAccess == PhotoAccess.PARTIAL ->
                            "選んだ写真だけ許可されています。ほかの写真も出すには、アプリの権限で「すべて許可」にしてください"
                        else -> "その時間に撮った写真を、滞在・移動に並べています。写真をタップすると外せます"
                    },
                    checked = photosEnabled,
                    onCheckedChange = { enabled ->
                        if (!enabled) viewModel.setPhotosEnabled(false)
                        else if (photoAccess != PhotoAccess.NONE) viewModel.setPhotosEnabled(true)
                        else photoPermissionLauncher.launch(DevicePhotos.PERMISSIONS)
                    }
                )
            }
        }
    }
}
