package com.harugon.trode.ui.components

import com.harugon.trode.service.RecordingStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * アプリでの記録の状態の表示（判定そのものは RecordingStatusPolicyTest）
 */
class RecordingStatusViewsTest {

    @Test
    fun `状態ごとに別のアイコンを使い、色だけに頼らない`() {
        val icons = RecordingStatus.entries.map { it.icon }
        assertEquals(icons.size, icons.toSet().size)
    }
}
