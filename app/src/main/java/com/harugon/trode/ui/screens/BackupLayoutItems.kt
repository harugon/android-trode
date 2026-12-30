package com.harugon.trode.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Layers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.harugon.trode.R
import com.harugon.trode.backup.AutoBackupConfig
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.MonthlyFormat
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.screens.settings.OptionPickerDialog
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsDivider

private fun keepText(keep: Int) = if (keep == 1) txt(R.string.only_the_latest_one) else txt(R.string.the_latest, keep)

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
            title = txt(R.string.how_to_split_backups),
            description = txt(R.string.splitting_by_month_saves_only_the_months),
            options = listOf(BackupLayout.MONTHLY to txt(R.string.split_by_month_recommended), BackupLayout.FULL to txt(R.string.one_file_every_time)),
            selected = layout,
            onSelect = { choosingLayout = false; onLayoutChange(it) },
            onDismiss = { choosingLayout = false }
        )
    }
    if (choosingKeep) {
        OptionPickerDialog(
            title = txt(R.string.backups_to_keep),
            description = txt(R.string.if_you_lower_this_older_backups_are),
            options = (AutoBackupConfig.KEEP_CHOICES + keep).distinct().sorted().map { it to keepText(it) },
            selected = keep,
            onSelect = { choosingKeep = false; onKeepChange(it) },
            onDismiss = { choosingKeep = false }
        )
    }
    SettingsClickableItem(
        showChevron = false,
        icon = Icons.Default.CalendarMonth,
        title = txt(R.string.how_to_split),
        subtitle = when (layout) {
            BackupLayout.MONTHLY -> txt(R.string.split_by_month_keeps_the_last_versions, MonthlyFormat.KEEP_SETS)
            BackupLayout.FULL -> txt(R.string.one_file_every_time)
        },
        onClick = { choosingLayout = true }
    )
    if (layout == BackupLayout.FULL) {
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Layers,
            title = txt(R.string.backups_to_keep),
            subtitle = keepText(keep),
            onClick = { choosingKeep = true }
        )
    }
}
