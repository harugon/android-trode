package com.harugon.trode.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 編集ダイアログで候補から選んだ施設を、名前の欄のまま保存したときだけ出どころとして扱うことを確かめる
 */
class PlacePickTest {

    private val ref = ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_PLACES, "gers-123")
    private val pick = PlacePick("ブルーボトル", ref)

    @Test
    fun `選んだ名前のまま保存すると、出どころを付ける（前後の空白は保存時に取るので見ない）`() {
        assertEquals(ref, pick.refFor("ブルーボトル"))
        assertEquals(ref, pick.refFor(" ブルーボトル "))
    }

    @Test
    fun `名前を書き換えた・空にしたときは自由入力として扱う`() {
        assertNull(pick.refFor("ブルーボトル 丸の内"))
        assertNull(pick.refFor(""))
        assertNull(pick.refFor(null))
    }
}
