package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.components.ReadableLazyColumn

// 設定画面で共通に使う部品（Material 3 の ListItem・Switch・TopAppBar・Scaffold をもとにする）。
// 余白・文字の段階・タップ領域（1行 56dp 以上）をここでそろえ、各画面では直書きしない

/** 操作できない項目の薄さ（Material 3 の無効な部品と同じ） */
private const val DISABLED_ALPHA = 0.38f

/** 設定の各画面の左右の余白 */
internal val SettingsHorizontalPadding = 16.dp

/**
 * 設定の各画面の枠（戻るボタン付きの上のバー・スナックバー・スクロールする一覧）
 *
 * @param onBack null なら戻るボタンを出さない（下のバーから開く設定のトップ）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScaffold(
    title: String,
    onBack: (() -> Unit)?,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back))
                        }
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { paddingValues ->
        ReadableLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding(),
            contentPadding = PaddingValues(start = SettingsHorizontalPadding, end = SettingsHorizontalPadding, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

/** 区切りの見出し（TalkBack では見出しとして読み、見出しの間を移動できる） */
@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(top = 12.dp, bottom = 4.dp, start = 4.dp, end = 4.dp)
            .semantics { heading() }
    )
}

/**
 * 項目をまとめるカード
 *
 * 背景（surface）より一段濃い surfaceContainerLow にして、まとまりが見えるようにする。
 */
@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(content = content)
    }
}

/** カードの中の項目の区切り線（アイコンの右から引く） */
@Composable
fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = SettingsHorizontalPadding),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

/** カードの中では背景を塗らない（カードの色を見せる） */
@Composable
private fun settingsListItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun LeadingIcon(icon: ImageVector, tint: Color) {
    Icon(imageVector = icon, contentDescription = null, tint = tint)
}

/**
 * スイッチの行
 *
 * 行全体を1つのスイッチとして扱う（toggleable + Role.Switch）。Switch には操作を持たせないので、
 * TalkBack では「タイトル・説明・オン/オフ」を1か所で読み、行のどこをタップしても1回だけ切り替わる。
 *
 * @param onCheckedChange 切り替えたい値を受け取る（確認ダイアログや権限の要求を挟んでもよい）
 * @param enabled false なら操作できない（題名とアイコンを薄くする。理由を書く説明文は薄くせず読めるようにする）
 */
@Composable
fun SettingsToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hasWarning: Boolean = false,
    enabled: Boolean = true,
    iconTint: Color? = null
) {
    val warningColor = MaterialTheme.colorScheme.error
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange
        ),
        headlineContent = {
            Text(title, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA))
        },
        supportingContent = subtitle?.let {
            { Text(it, color = if (hasWarning) warningColor else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        leadingContent = {
            val tint = iconTint ?: if (hasWarning) warningColor else MaterialTheme.colorScheme.onSurfaceVariant
            LeadingIcon(icon, if (enabled) tint else tint.copy(alpha = DISABLED_ALPHA))
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = settingsListItemColors()
    )
}

/**
 * タップすると画面やダイアログを開く行
 *
 * @param isDestructive 削除など取り消せない操作（赤で出す。色だけに頼らず、題名にも「削除」を入れる）
 * @param showChevron 別の画面へ進む行に「>」を出す（その場でダイアログを開く行・外部のページを開く行は出さない）
 */
@Composable
fun SettingsClickableItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
    showChevron: Boolean = true,
    hasWarning: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true
) {
    val accent = when {
        isDestructive || hasWarning -> MaterialTheme.colorScheme.error
        else -> null
    }
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
    // 選んでいる行は地が secondaryContainer になるので、補足とアイコンもその上の文字の色にそろえる（onSurfaceVariant では 4.5:1 に届かない）
    val supportingColor = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    ListItem(
        modifier = Modifier
            .then(if (isSelected) Modifier.semantics { selected = true } else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        headlineContent = {
            Text(
                title,
                color = when {
                    !enabled -> dim
                    isDestructive -> MaterialTheme.colorScheme.error
                    else -> Color.Unspecified
                }
            )
        },
        supportingContent = subtitle?.let {
            { Text(it, color = if (hasWarning) MaterialTheme.colorScheme.error else supportingColor) }
        },
        leadingContent = { LeadingIcon(icon, if (enabled) accent ?: supportingColor else dim) },
        trailingContent = if (showChevron) {
            {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else null,
        colors = if (isSelected) ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            headlineColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) else settingsListItemColors()
    )
}

/**
 * 値を見せるだけの行（タップできない）
 *
 * 値は題名の下に出す。右端に置くと、文字を大きくしたときに題名が細く押しつぶされるため。
 *
 * @param supporting 値の下に添える補足
 */
@Composable
fun SettingsInfoItem(
    icon: ImageVector,
    title: String,
    value: String,
    supporting: String? = null
) {
    ListItem(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (supporting != null) {
                    Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        leadingContent = { LeadingIcon(icon, MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = settingsListItemColors()
    )
}

/** 項目の下に添える補足の文（アイコンの右にそろえる） */
@Composable
fun SettingsFootnote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 56.dp, end = SettingsHorizontalPadding, bottom = 12.dp)
    )
}

/**
 * 選択肢から1つ選ぶダイアログ
 *
 * 行全体を1つのラジオボタンとして扱い（selectable + Role.RadioButton）、選ぶとすぐ閉じる。
 */
@Composable
fun <T> OptionPickerDialog(
    title: String,
    description: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(modifier = Modifier.selectableGroup()) {
                    options.forEach { (value, label) ->
                        ListItem(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = value == selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(value) }
                                ),
                            headlineContent = { Text(label) },
                            leadingContent = { RadioButton(selected = value == selected, onClick = null) },
                            colors = settingsListItemColors()
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(txt(R.string.close)) }
        }
    )
}
