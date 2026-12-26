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
    SettingsScaffold(title = "地図のスタイル", onBack = onBack, snackbarHostState = snackbarHostState) {
        item {
            AppliedStyleCard(
                settings = settings,
                darkMapEnabled = appearance.darkMap,
                onDarkMapChange = viewModel::setDarkMap,
                onSetToken = openTokenDialog
            )
        }
        items(MapStyle.entries, key = { it.key }) { style ->
            MapStyleOption(
                style = style,
                settings = settings,
                onSelect = { viewModel.setMapStyle(style) },
                onSetToken = openTokenDialog
            )
        }
        item {
            Text(
                text = "見本は東京駅のあたり（ズーム${MapStyle.PREVIEW_ZOOM}）です。見本にあなたの位置は使いません。" +
                        "地図の上の出典（i ボタン）と Mapbox のロゴは、地図の利用条件のため常に表示します。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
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
            title = "表示中の地図",
            value = settings.effective.label,
            supporting = when (override) {
                MapStyleOverride.NONE -> "選んだスタイルで表示しています"
                MapStyleOverride.NO_TOKEN ->
                    "「${settings.selected.label}」を選んでいますが、Mapbox のアクセストークンが未設定のため${settings.effective.label}で表示しています"
                MapStyleOverride.DARK_THEME ->
                    "「${settings.selected.label}」を選んでいますが、ダークで表示中のため${settings.effective.label}で表示しています"
            }
        )
        SettingsDivider()
        SettingsClickableItem(
            icon = Icons.Default.Key,
            title = "Mapbox アクセストークン",
            subtitle = settings.mapboxToken?.let { "設定済み（${maskToken(it)}）" }
                ?: "Mapbox の地図やダーク表示を使う場合に設定します",
            onClick = onSetToken,
            showChevron = false
        )
        // ダークのときの切り替えは、トークンがあるときだけ効く
        if (settings.mapboxToken != null) {
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.DarkMode,
                title = "ダークのときは地図も暗くする",
                subtitle = "オンにすると、ダークの間は選んだスタイルより Mapbox Dark を優先します",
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
    val selected = style == settings.selected
    val applied = style == settings.effective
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
                        text = style.label + if (style == MapStyle.DEFAULT) "（標準）" else "",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (applied) {
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusLabel("表示中")
                    }
                }
                Text(
                    text = style.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!style.hasPreview) {
                    Text(
                        text = "このスタイルには見本の画像がありません。選んでから地図で確かめてください",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                NoteLine(
                    icon = if (style.requiresToken) Icons.Default.Key else Icons.Default.CheckCircle,
                    text = style.usageNote
                )
                Text(
                    text = "出典: ${style.credit}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!enabled) {
                    TextButton(onClick = onSetToken) { Text("トークンを設定すると選べます") }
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
