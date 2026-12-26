package com.harugon.trode.ui.components

import com.harugon.trode.ui.replay.ReplayViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maplibre.android.geometry.LatLng

/**
 * リプレイのカーソル表現（ナビ専用の進行方向矢印への切り替えと回転角の正規化）
 */
class ReplayCursorOverlayTest {

    @Test
    fun `ナビ再生中だけ進行方向矢印カーソルを使い、他モードや再生終了後は通常カーソルにする`() {
        assertEquals(ReplayCursorStyle.NAVIGATION_ARROW, replayCursorStyle(ReplayViewMode.NAVIGATION, ended = false))
        assertEquals(ReplayCursorStyle.STANDARD, replayCursorStyle(ReplayViewMode.NAVIGATION, ended = true))
        assertEquals(ReplayCursorStyle.STANDARD, replayCursorStyle(ReplayViewMode.FOLLOW_2D, ended = false))
        assertEquals(ReplayCursorStyle.STANDARD, replayCursorStyle(ReplayViewMode.OVERVIEW, ended = false))
        assertEquals(ReplayCursorStyle.STANDARD, replayCursorStyle(ReplayViewMode.CINEMATIC, ended = false))
    }

    @Test
    fun `ナビ矢印の回転角は0〜360度に正規化し、向き不明や不正値は上向き0度にする`() {
        assertEquals(0f, navigationArrowRotation(null), 0.001f)
        assertEquals(0f, navigationArrowRotation(Double.NaN), 0.001f)
        assertEquals(0f, navigationArrowRotation(Double.POSITIVE_INFINITY), 0.001f)
        assertEquals(0f, navigationArrowRotation(0.0), 0.001f)
        assertEquals(90f, navigationArrowRotation(90.0), 0.001f)
        assertEquals(270f, navigationArrowRotation(-90.0), 0.001f)
        assertEquals(30f, navigationArrowRotation(390.0), 0.001f)
        assertEquals(350f, navigationArrowRotation(-370.0), 0.001f)
    }

    @Test
    fun `地図の回転を引いた画面上の進行方向から矢印の向きが決まる`() {
        // 真東(90°)へ進んでいて地図も真東(90°)を上にしていれば、矢印は真上(0°)を向く
        assertEquals(0f, navigationArrowRotation(screenHeading(90.0, 90.0)), 0.001f)
        // 地図が北上(0°)のまま東(90°)へ進めば、矢印は右(90°)を向く
        assertEquals(90f, navigationArrowRotation(screenHeading(90.0, 0.0)), 0.001f)
        // 地図が東上(90°)のときに北(0°)へ曲がり始めると、矢印は左(270°)を向く
        assertEquals(270f, navigationArrowRotation(screenHeading(0.0, 90.0)), 0.001f)
    }

    @Test
    fun `画面に写した2点の差から矢印の向きを求める`() {
        assertEquals(0.0, projectedHeading(0f, -10f)!!, 0.001)
        assertEquals(90.0, projectedHeading(10f, 0f)!!, 0.001)
        // 傾けた地図で前後が半分に縮むと、右前45度の経路は画面では約63度に見える
        assertEquals(63.4, projectedHeading(10f, -5f)!!, 0.1)
        assertNull(projectedHeading(0f, 0f))
    }

    @Test
    fun `少し先の地点は、進む方角へ指定の距離だけ離れる`() {
        val from = LatLng(35.0, 139.0)
        val north = pointAhead(from, 0.0, 111.32)
        assertEquals(35.001, north.latitude, 1e-6)
        assertEquals(139.0, north.longitude, 1e-9)
        assertEquals(100.0, from.distanceTo(pointAhead(from, 90.0, 100.0)), 1.0)
    }
}
