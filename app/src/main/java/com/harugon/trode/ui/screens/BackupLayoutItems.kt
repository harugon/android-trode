package com.harugon.trode.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Layers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.harugon.trode.backup.AutoBackupConfig
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.MonthlyFormat
import com.harugon.trode.ui.screens.settings.OptionPickerDialog
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsDivider

private fun keepText(keep: Int) = if (keep == 1) "最新の1個だけ" else "新しい${keep}個"

/** 自動バックアップの「分け方」と「残す数」の行（フォルダと Dropbox で同じものを使う） */
@Composable
internal fun BackupLayoutItems(
    layout: BackupLayout,
    keep: Int,
    onLayoutChange: (BackupLayout) -> Unit,
    onKeepChange: (Int) -> Unit
) {
    var choosingLayout by rememberSaveable { mutableStateOf(false) }
    var choosingKeep by rememberSaveable { mutableStateOf(false) }
    if (choosingLayout) {
        OptionPickerDialog(
            title = "バックアップの分け方",
            description = "月ごとに分けると、変わった月だけを置くので、容量と通信量が少なく済みます。復元ではフォルダごと選びます。" +
                "1つのファイルは、復元でそのファイルを選ぶだけですが、毎回すべての記録を置きます。" +
                "\n\n分け方を変えても、前に置いたファイルは消しません。要らなくなったら保存先で消してください。",
            options = listOf(BackupLayout.MONTHLY to "月ごとに分ける（おすすめ）", BackupLayout.FULL to "毎回、1つのファイルにまとめる"),
            selected = layout,
            onSelect = { choosingLayout = false; onLayoutChange(it) },
            onDismiss = { choosingLayout = false }
        )
    }
    if (choosingKeep) {
        OptionPickerDialog(
            title = "残す数",
            description = "減らすと、次のバックアップのあとに古いものを消します。1個だけにすると、間違って消した記録を前のバックアップから戻せないことがあります。",
            options = (AutoBackupConfig.KEEP_CHOICES + keep).distinct().sorted().map { it to keepText(it) },
            selected = keep,
            onSelect = { choosingKeep = false; onKeepChange(it) },
            onDismiss = { choosingKeep = false }
        )
    }
    SettingsClickableItem(
        showChevron = false,
        icon = Icons.Default.CalendarMonth,
        title = "分け方",
        subtitle = when (layout) {
            BackupLayout.MONTHLY -> "月ごとに分ける。直近${MonthlyFormat.KEEP_SETS}回分の状態を残します"
            BackupLayout.FULL -> "毎回、1つのファイルにまとめる"
        },
        onClick = { choosingLayout = true }
    )
    if (layout == BackupLayout.FULL) {
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Layers,
            title = "残す数",
            subtitle = keepText(keep),
            onClick = { choosingKeep = true }
        )
    }
}
