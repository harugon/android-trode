package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapCoverage
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import com.harugon.trode.map.MapStyleOverride
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.components.MapStylePreview

/**
 * 設定 → 地図と表示 → 地図のスタイル
 *
 * 同じ場所・同じズームの横長の見本を並べて見比べられるようにする。
 * - ラジオボタンは「選んだスタイル」、「表示中」の印は「実際に表示しているスタイル」。違うときは理由を一番上に出す
 *   （トークンが未設定・ダークで地図も暗くする）
 * - キーの要否・料金・出典を選択肢ごとに出す。地図の上の出典（i ボタン）と Mapbox のロゴはこの画面の設定では消えない
 */
@Composable
fun MapStyleScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: () -> Unit
) {
    // 選んだスタイル・トークン・実際に表示しているスタイル（MainActivity がダークの切り替えを含めて配る）
    val settings = LocalMapSettings.current
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()

    var showMapboxTokenDialog by remember { mutableStateOf(false) }
    if (showMapboxTokenDialog) {
        MapboxTokenDialogHost(viewModel = viewModel, onClose = { showMapboxTokenDialog = false })
    }
    val openTokenDialog = {
        viewModel.resetMapboxTokenEdit()
        showMapboxTokenDialog = true
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(title = txt(R.string.map_style), onBack = onBack, snackbarHostState = snackbarHostState) {
        item {
            AppliedStyleCard(
                settings = settings,
                darkMapEnabled = appearance.darkMap,
                onDarkMapChange = viewModel::setDarkMap,
                onSetToken = openTokenDialog
            )
        }
        item { CustomMapManager(settings, viewModel.mapSettingsStore, onSetToken = openTokenDialog) }
        mapStyleOptions(settings, onSelect = viewModel::setMapStyle, onSetToken = openTokenDialog)
        item {
            Text(
                text = txt(R.string.the_samples_show_the_area_around_tokyo, MapStyle.PREVIEW_ZOOM),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * スタイルの選択肢（世界で使える地図と、日本だけの地図に分ける。使い始めた国に合うほうを先に出す）
 */
internal fun LazyListScope.mapStyleOptions(settings: MapSettings, onSelect: (MapStyle) -> Unit, onSetToken: () -> Unit) {
    MapCoverage.ordered(settings.default).forEach { coverage ->
        item(key = coverage.name) {
            Column {
                SettingsSectionHeader(coverage.label)
                if (coverage == MapCoverage.JAPAN) {
                    Text(
                        text = txt(R.string.maps_that_include_other_countries_use, MapStyle.DEFAULT_WORLD.label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
        items(coverage.styles, key = { it.key }) { style ->
            MapStyleOption(style = style, settings = settings, onSelect = { onSelect(style) }, onSetToken = onSetToken)
        }
    }
}

/**
 * いま表示しているスタイルと、選んだスタイルと違う理由
 */
@Composable
internal fun AppliedStyleCard(
    settings: MapSettings,
    darkMapEnabled: Boolean,
    onDarkMapChange: (Boolean) -> Unit,
    onSetToken: () -> Unit
) {
    val override = settings.override
    SettingsCard {
        SettingsInfoItem(
            icon = Icons.Default.Visibility,
            title = txt(R.string.current_map),
            value = settings.custom?.name ?: settings.effective.label,
            supporting = when (override) {
                MapStyleOverride.NONE -> txt(R.string.showing_the_style_you_chose)
                MapStyleOverride.NO_TOKEN ->
                    txt(R.string.you_chose_but_is_shown_because_no_mapbox, settings.chosenLabel, settings.effective.label)
                MapStyleOverride.DARK_THEME ->
                    txt(R.string.you_chose_but_is_shown_because_of_dark, settings.chosenLabel, settings.effective.label)
            }
        )
        SettingsDivider()
        SettingsClickableItem(
            icon = Icons.Default.Key,
            title = txt(R.string.mapbox_access_token),
            subtitle = settings.mapboxToken?.let { txt(R.string.set, maskToken(it)) }
                ?: txt(R.string.set_this_to_use_mapbox_maps_or_the_dark),
            onClick = onSetToken,
            showChevron = false
        )
        // ダークのときの切り替えは、トークンがあるときだけ効く
        if (settings.custom == null && settings.mapboxToken != null) {
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.DarkMode,
                title = txt(R.string.darken_the_map_in_dark_mode),
                subtitle = txt(R.string.when_on_mapbox_dark_is_used_in_dark_mode),
                checked = darkMapEnabled,
                onCheckedChange = onDarkMapChange
            )
        }
    }
}

/**
 * スタイルの選択肢（横長の見本・名前・説明・キーの要否と料金・出典）
 *
 * カード全体を1つのラジオボタンとして扱う。トークンが必要なのに未設定なら選べない。
 */
@Composable
internal fun MapStyleOption(
    style: MapStyle,
    settings: MapSettings,
    onSelect: () -> Unit,
    onSetToken: () -> Unit
) {
    val enabled = style.styleUri(settings.mapboxToken) != null
    val selected = settings.custom == null && settings.locked == null && style == settings.selected
    val applied = settings.custom == null && style == settings.effective
    OutlinedCard(
        shape = MaterialTheme.shapes.large,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        else CardDefaults.outlinedCardBorder(enabled),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
    ) {
        // 同じ場所の隣り合う2枚のタイルを並べて、横長の見本にする
        Row(modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)) {
            repeat(2) { offset ->
                MapStylePreview(
                    style = style,
                    mapboxToken = settings.mapboxToken,
                    offsetX = offset,
                    modifier = Modifier.weight(1f).aspectRatio(1f)
                )
            }
        }
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.padding(12.dp))
            Column(modifier = Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = style.label + if (style == settings.default) txt(R.string.standard_2) else "",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (applied) {
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusLabel(txt(R.string.showing))
                    }
                }
                Text(
                    text = style.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!style.hasPreview) {
                    Text(
                        text = txt(R.string.there_is_no_sample_image_for_this_style),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                NoteLine(
                    icon = if (style.requiresToken) Icons.Default.Key else Icons.Default.CheckCircle,
                    text = style.usageNote
                )
                Text(
                    text = txt(R.string.source, style.credit),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!enabled) {
                    TextButton(onClick = onSetToken) { Text(txt(R.string.available_after_you_set_a_token)) }
                }
            }
        }
    }
}

/** 「表示中」の印（色だけでなく文字で伝える） */
@Composable
private fun StatusLabel(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun NoteLine(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp).padding(top = 2.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
