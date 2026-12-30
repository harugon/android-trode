package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.theme.LocalDarkTheme

// 滞在・場所の編集画面の共通の枠（全画面。上に見出し、下に確定のボタン）

/** 編集画面を、下のバーや地図に重ねて全画面で出す */
@Composable
internal fun EditorDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val dark = LocalDarkTheme.current
        SideEffect {
            // ダイアログは自分のウィンドウを持つので、時刻や電池の印の色もこの画面の明るさに合わせる
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).run {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
    }
}

/**
 * 編集画面の確定のボタン
 *
 * @property label 何がどう変わるか分かる言葉（例: 「喫茶ノラ」に変更）
 * @property enabled 確定できるか（変えていない・直せない値のときは false）
 */
internal class EditorAction(val label: String, val enabled: Boolean, val onClick: () -> Unit)

/** これより低いウィンドウ（横向きのスマートフォン）では、見出しを1段にする */
private val COMPACT_HEIGHT = 480.dp

/** これより広いウィンドウでは、固定するものを中身の隣に置く */
private val BESIDE_WIDTH = 840.dp

/** 固定するものを中身の上に置くときの高さと、それを出すのに要るウィンドウの高さ */
private val PANE_HEIGHT = 200.dp
private val PANE_MIN_WINDOW = 600.dp

/** 見出しの下の説明と、固定するものの間 */
private val PANE_TOP_GAP = 12.dp

/**
 * 編集画面の枠（見出し・中身・確定のボタン）
 *
 * - 変えたものがあれば、閉じる前に破棄してよいか確かめる
 * - 保存している間は、閉じる・もう一度確定するのどちらもできない（2重に保存しない）
 * - 保存できなかったら、入力を残したままわけを出す。対象が変わっていたら、確定の代わりに読み直してもらう
 *
 * @param subtitle 見出しの下に書く、どの滞在を直しているか（中身で分かるなら null）
 * @param onClose 閉じる（[nested] なら1つ前の画面に戻る）
 * @param nested 編集メニューや滞在の確認から開いたか（左上の印を「戻る」にする）
 * @param changed 確定していない変更があるか
 * @param onReload 対象を読み直す
 * @param pane 中身の上に固定するもの（地図など。横に広い画面では中身の隣に置き、文字の入力中など高さが足りないときは隠す）
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun EditorScaffold(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    nested: Boolean = false,
    changed: Boolean = false,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    action: EditorAction? = null,
    pane: (@Composable (Modifier) -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val saving = save.isBusy
    val close = {
        when {
            saving -> Unit
            changed -> confirmDiscard = true
            else -> onClose()
        }
    }
    BackHandler(onBack = close)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < COMPACT_HEIGHT
        val beside = compact || maxWidth >= BESIDE_WIDTH
        val listState = rememberLazyListState()
        val typing = WindowInsets.isImeVisible
        val showPane = if (beside) !(compact && typing) else maxHeight >= PANE_MIN_WINDOW && !typing
        val behavior = if (compact) TopAppBarDefaults.pinnedScrollBehavior() else TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val heading: @Composable () -> Unit = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        val details: (@Composable () -> Unit)? = subtitle?.let { { Text(it, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis) } }
        val icon: @Composable () -> Unit = {
            IconButton(onClick = close, enabled = !saving) {
                if (nested) Icon(Icons.AutoMirrored.Filled.ArrowBack, txt(R.string.back_to_the_previous_screen)) else Icon(Icons.Default.Close, txt(R.string.close))
            }
        }
        Scaffold(
            modifier = Modifier.nestedScroll(behavior.nestedScrollConnection),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                when {
                    !compact -> MediumFlexibleTopAppBar(title = heading, subtitle = details, navigationIcon = icon, scrollBehavior = behavior)
                    details == null -> TopAppBar(title = heading, navigationIcon = icon, scrollBehavior = behavior)
                    else -> TopAppBar(title = heading, subtitle = details, navigationIcon = icon, scrollBehavior = behavior)
                }
            },
            bottomBar = { EditorBottomBar(save, onReload, action) }
        ) { padding ->
            val list: @Composable (Modifier) -> Unit = {
                ReadableLazyColumn(
                    modifier = it,
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                    content = content
                )
            }
            if (pane == null) list(Modifier.fillMaxSize().padding(padding))
            // 隠すかどうかだけを変え、一覧の置き方は変えない（キーボードが出たときに、入力中の欄が作り直されないように）
            else if (beside) Row(Modifier.fillMaxSize().padding(padding)) {
                if (showPane) pane(Modifier.weight(1f).fillMaxHeight())
                list(Modifier.weight(1f).fillMaxHeight())
            } else Column(Modifier.fillMaxSize().padding(padding)) {
                if (showPane) pane(Modifier.padding(top = PANE_TOP_GAP).fillMaxWidth().height(PANE_HEIGHT))
                list(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(txt(R.string.discard_changes)) },
            text = { Text(txt(R.string.your_changes_on_this_screen_havent_been)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onClose()
                }) { Text(txt(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(txt(R.string.keep_editing)) } }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditorBottomBar(save: VisitSave, onReload: () -> Unit, action: EditorAction?) {
    if (action == null && save == VisitSave.Idle) return
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val problem = when (save) {
            is VisitSave.Failed -> save.message
            VisitSave.Stale -> txt(R.string.the_records_for_this_time_changed_while)
            else -> null
        }
        AnimatedVisibility(problem != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.widthIn(max = ACTION_MAX_WIDTH).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null)
                    Text(problem.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val size = ButtonDefaults.MediumContainerHeight
        val saving = save.isBusy
        val stale = save == VisitSave.Stale
        // 選ぶとその場で保存する画面（確定のボタンがない）で保存できなかったら、わけだけを出す
        if (action == null && !saving && !stale) return@Column
        Button(
            onClick = { if (stale) onReload() else action?.onClick?.invoke() },
            shapes = ButtonDefaults.shapesFor(size),
            enabled = stale || (action?.enabled == true && !saving),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            modifier = Modifier.widthIn(max = ACTION_MAX_WIDTH).fillMaxWidth().heightIn(min = size)
        ) {
            if (saving) AppLoadingIndicator(Modifier.size(32.dp).padding(end = 8.dp))
            Text(
                when {
                    saving -> txt(R.string.saving)
                    stale -> txt(R.string.load_the_latest)
                    else -> action?.label.orEmpty()
                },
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
            )
        }
    }
}

/** 確定のボタンの幅の上限（広い画面で、横に間延びさせない） */
private val ACTION_MAX_WIDTH = 560.dp

/** 編集画面の区切りの見出し（すぐ下のつながった項目より少し離す） */
internal fun LazyListScope.editorSection(title: String, subtitle: String? = null) {
    item(key = "section:$title") { StatsSectionHeader(title, Modifier.padding(top = 12.dp, bottom = 8.dp), subtitle) }
}

/** 補足の文（色だけの薄い文字。読めないほど薄くはしない） */
@Composable
internal fun EditorNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 編集画面のつながった項目の色（使えない項目も、わけの文は薄くしない） */
@Composable
internal fun editorItemColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    disabledSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer
)

/** 1つの操作（[index]/[count] は、つながった項目の中での位置。角の丸さが変わる） */
@Composable
internal fun EditorItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    detail: String?,
    onClick: (() -> Unit)?,
    trailing: (@Composable () -> Unit)? = null
) {
    SegmentedListItem(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = editorItemColors(),
        leadingContent = { Icon(icon, contentDescription = null) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = trailing
    ) { Text(title) }
}
