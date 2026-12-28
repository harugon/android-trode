package com.harugon.trode.ui.screens

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.EditHistory
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.Notes
import com.harugon.trode.ui.NoteDraft
import com.harugon.trode.ui.NoteEditor
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.components.SingleLinePlaceholder
import kotlinx.coroutines.launch
import java.time.ZoneId

// メモとタグの部品（一覧のカード・行の吹き出し・書くシート）

/**
 * メモのカードの地の色（強調の色をごく薄く混ぜた色。自分で書いたものを、記録から作った行と見分ける）
 */
@Composable
private fun noteContainerColor(): Color {
    val scheme = MaterialTheme.colorScheme
    // 明るい画面では白に、暗い画面では一段明るい面に混ぜる（白に近い色のまま濁らず、暗い画面で沈まない）
    return if (scheme.background.luminance() > 0.5f) lerp(scheme.surfaceContainerLowest, scheme.tertiaryContainer, 0.08f)
    else lerp(scheme.surfaceContainerHigh, scheme.tertiary, 0.08f)
}

/**
 * 日・場所のメモのカード
 *
 * @param title 見出し（この日のメモ・この場所のメモ）
 * @param onEdit メモを書くシートを開く
 * @param onAddTag タグの欄を開いた状態でシートを開く
 */
@Composable
internal fun NoteCard(
    title: String,
    note: NoteEntity,
    onEdit: () -> Unit,
    onAddTag: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = noteContainerColor(), modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .clickable(onClickLabel = "メモを直す", role = Role.Button, onClick = onEdit)
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            NoteHeading(title)
            if (note.text.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(note.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            val tags = remember(note.tags) { NoteTags.decode(note.tags) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    tags.forEach { TagChip(it) }
                    AddTagButton(onAddTag)
                }
            }
        }
    }
}

@Composable
private fun NoteHeading(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.semantics { heading() }
        )
    }
}

/** タグの札（例: #読書） */
@Composable
private fun TagChip(tag: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(
            "#$tag",
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

/** タグを足すボタン（点線の枠。まだ付いていないものなので、付いているタグと見分ける） */
@Composable
private fun AddTagButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val shape = MaterialTheme.shapes.small
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .clickable(onClickLabel = "タグの欄を開く", role = Role.Button, onClick = onClick)
            .drawBehind {
                drawRoundRect(
                    color = line,
                    cornerRadius = CornerRadius(shape.topStart.toPx(size, this)),
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                )
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 32.dp)
            .semantics { contentDescription = "タグを追加" }
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
    }
}

/** 場所のメモ（まだなければ、書くボタンだけを出す） */
@Composable
internal fun PlaceNoteSection(note: NoteEntity?, onEdit: () -> Unit, onAddTag: () -> Unit, modifier: Modifier = Modifier) {
    if (note != null) {
        NoteCard("この場所のメモ", note, onEdit, onAddTag, modifier)
    } else {
        OutlinedButton(onClick = onEdit, modifier = modifier) {
            Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("この場所にメモを書く")
        }
    }
}

/** 行のメモの形（左上だけ角を小さくして、その行の中身から出た吹き出しに見せる） */
private val bubbleShape: Shape
    @Composable get() = MaterialTheme.shapes.large.copy(topStart = MaterialTheme.shapes.extraSmall.topStart)

/**
 * 訪問・移動のメモ（行の下・詳細の中の吹き出し）
 *
 * @param maxLines 一覧では長い文を途中までにする（全文は詳細に出す）
 * @param heading 場所のメモなど、何のメモかを添えるとき
 */
@Composable
internal fun NoteBubble(
    note: NoteEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    heading: String? = null
) {
    val shape = bubbleShape
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClickLabel = "メモを直す", role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        heading?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (note.text.isNotEmpty()) {
            Text(
                note.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis
            )
        }
        val tags = remember(note.tags) { NoteTags.decode(note.tags) }
        if (tags.isNotEmpty()) {
            Text(
                tags.joinToString("  ") { "#$it" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = if (note.text.isEmpty()) 0.dp else 4.dp)
            )
        }
    }
}

/** 一覧の行に出すメモの行数 */
internal const val NOTE_LINES_IN_LIST = 4

/**
 * 付け先がなくなったメモ（記録を直した・消したあとで、元の訪問・移動が見つからないもの）
 *
 * 近い時刻の別の区間へ勝手に付けず、ここに残して、付け先を選び直してもらう。
 */
@Composable
internal fun LooseNotesCard(notes: List<NoteEntity>, onOpen: (NoteEntity) -> Unit, modifier: Modifier = Modifier) {
    val zone = LocalAppClock.current.zone()
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "付け先がなくなったメモ",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                "記録が変わって、元の訪問・移動が見つかりません。タップすると付け直せます。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            notes.forEach { note ->
                NoteBubble(note, onClick = { onOpen(note) }, maxLines = NOTE_LINES_IN_LIST, heading = looseNoteTitle(note, zone))
            }
        }
    }
}

/** 付け先がなくなったメモの、元の付け先（例: 市立中央図書館・12/23 13:13〜14:26） */
internal fun looseNoteTitle(note: NoteEntity, zone: ZoneId): String {
    val time = EditHistory.timeRangeLabel(note.startTime ?: 0, note.endTime ?: 0, zone)
    return listOfNotNull(note.label, time).joinToString("・")
}

/**
 * メモを書く・直すシート
 *
 * @param suggestions もう一度使うタグの候補（付けているタグは入れない）
 * @param onSave 保存する（すべて空なら消す）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteSheet(
    editor: NoteEditor,
    suggestions: List<String>,
    onSave: (NoteDraft) -> Unit,
    onDelete: (NoteDraft) -> Unit
) {
    val draft = editor.draft ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(
        // 書きかけの文を、払っただけ・外を触っただけで失わないよう、変えていれば確かめる
        onDismissRequest = {
            if (editor.draft?.changed == true) {
                confirmDiscard = true
                scope.launch { sheetState.show() }
            } else {
                editor.close()
            }
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        NoteForm(
            draft = draft,
            suggestions = suggestions,
            editor = editor,
            onSave = { onSave(draft) },
            onDelete = { onDelete(draft) }
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("書きかけのメモを破棄しますか？") },
            text = { Text("保存していない変更は元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    editor.close()
                }) { Text("破棄", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("続けて書く") } }
        )
    }
}

/** シートの中身（題・本文・タグ・保存） */
@Composable
internal fun NoteForm(
    draft: NoteDraft,
    suggestions: List<String>,
    editor: NoteEditor,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val textFocus = remember { FocusRequester() }
    val tagFocus = remember { FocusRequester() }
    // 開いたら、すぐ書き始められるようにする（タグを足すために開いたときは、タグの欄へ）
    LaunchedEffect(draft.addingTag) { runCatching { (if (draft.addingTag) tagFocus else textFocus).requestFocus() } }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
    ) {
        Text(
            draft.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        val length = Notes.length(draft.text)
        // 書いてあるメモを開いたら、続きを書けるように終わりにカーソルを置く
        var field by remember { mutableStateOf(TextFieldValue(draft.text, TextRange(draft.text.length))) }
        OutlinedTextField(
            value = field,
            onValueChange = { value ->
                editor.write(value.text)
                // 長さの上限で切り詰めたときは、切り詰めた文を出す
                val kept = editor.draft?.text ?: value.text
                field = if (kept == value.text) value else TextFieldValue(kept, TextRange(kept.length))
            },
            placeholder = { Text("メモを書く") },
            supportingText = if (length >= Notes.MAX_TEXT * 9 / 10) {
                { Text("$length / ${Notes.MAX_TEXT}文字") }
            } else null,
            minLines = 2,
            maxLines = 8,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().focusRequester(textFocus).semantics { contentDescription = "メモの本文" }
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            draft.tags.forEach { tag ->
                InputChip(
                    selected = false,
                    onClick = { editor.removeTag(tag) },
                    label = { Text("#$tag", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = { Icon(Icons.Default.Close, contentDescription = "タグを外す", modifier = Modifier.size(18.dp)) }
                )
            }
            if (!draft.addingTag && draft.tags.size < NoteTags.MAX_TAGS) AddTagButton(editor::openTagInput)
        }
        if (draft.addingTag) {
            val full = draft.tags.size >= NoteTags.MAX_TAGS
            if (suggestions.isNotEmpty() && !full) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    suggestions.forEach { tag -> SuggestionChip(onClick = { editor.addTag(tag) }, label = { Text("#$tag") }) }
                }
            }
            OutlinedTextField(
                value = draft.tagInput,
                onValueChange = editor::typeTag,
                enabled = !full,
                placeholder = { SingleLinePlaceholder("タグ") },
                prefix = { Text("#") },
                supportingText = { Text(if (full) "タグは${NoteTags.MAX_TAGS}個までです" else "空白で区切ると続けて入れられます") },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.confirmTag() }),
                modifier = Modifier.fillMaxWidth().focusRequester(tagFocus).semantics { contentDescription = "タグ" }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(
                when (draft.target) {
                    NoteEntity.VISIT -> "この訪問だけに付きます"
                    NoteEntity.TRIP -> "この移動だけに付きます"
                    NoteEntity.DAY -> "この日に付きます"
                    else -> "この場所のすべての訪問に共通です"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (!draft.isNew) {
                TextButton(onClick = onDelete) { Text("削除", color = MaterialTheme.colorScheme.error) }
            }
            TextButton(onClick = onSave, enabled = draft.changed) { Text("保存") }
        }
    }
}

/**
 * 付け先がなくなったメモの操作（付け直す・この日のメモにする・直す・消す）
 *
 * @param items その日の訪問・移動（記録なしは入れない）
 * @param onAttach 選んだ区間に付ける
 * @param onMoveToDay この日のメモにする（もうこの日のメモがあれば null）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LooseNoteSheet(
    note: NoteEntity,
    items: List<TimelineItem>,
    onDismiss: () -> Unit,
    onAttach: (TimelineItem) -> Unit,
    onMoveToDay: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val zone = LocalAppClock.current.zone()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("メモを付け直す", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                NoteBubble(note, onClick = onEdit, heading = looseNoteTitle(note, zone))
            }
            if (items.isNotEmpty()) {
                SheetSection("付け先を選ぶ")
                items.forEach { item ->
                    SheetAction(
                        activityStyle(item).icon,
                        detailTitle(item),
                        timeRangeText(item, zone),
                        onClick = { onAttach(item) }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }
            onMoveToDay?.let { SheetAction(Icons.Default.Today, "この日のメモにする", "訪問や移動ではなく、日に付けます", onClick = it) }
            ListItem(
                headlineContent = { Text("メモを削除", color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(onClick = onDelete)
            )
        }
    }
}

/** 操作シートの区切りの見出し */
@Composable
private fun SheetSection(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 2.dp)
    )
}

@Composable
private fun SheetAction(icon: ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}
