package com.harugon.trode.ui.screens

import com.harugon.trode.backup.BackupManifest
import com.harugon.trode.ui.BackupState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 復元の確認で、戻せないものを先に伝える */
class BackupRestoreWarningTest {

    private val manifest = BackupManifest(appVersion = "1", appVersionCode = 1, dbVersion = 3, createdAt = 0)

    @Test
    fun `すべて戻せるなら何も出さない`() {
        assertEquals("", restoreWarning(BackupState.ReadyToRestore(manifest)))
    }

    @Test
    fun `戻せない月と、いちばん新しいものではないことを出す`() {
        val text = restoreWarning(BackupState.ReadyToRestore(manifest, listOf("2026-03", "other"), olderSet = true))
        assertTrue(text, text.contains("2026年3月、日付の不明な記録"))
        assertTrue(text, text.contains("その前のものを使います"))
    }
}
