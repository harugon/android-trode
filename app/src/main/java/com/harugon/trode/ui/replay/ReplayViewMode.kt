package com.harugon.trode.ui.replay

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 1日のリプレイの地図の見せ方
 *
 * カメラと地図の扱いは、見せ方の名前ではなく能力（[tilts]・[bearing]・[showsBuildings]）で分ける。
 *
 * @property key 設定に保存する値（名前を変えても保存した値は変えない）
 * @property label 切り替えのボタンに出す短い名前
 * @property description 読み上げで添える説明
 * @property tilts 地図を傾けるか
 * @property bearing 画面の上にする方角の決め方
 * @property showsBuildings 建物を立ち上げるか（[ReplayBuildings]）
 */
enum class ReplayViewMode(
    val key: String,
    @param:StringRes private val labelRes: Int,
    @param:StringRes private val descriptionRes: Int,
    val tilts: Boolean = false,
    val bearing: Bearing = Bearing.NORTH,
    val showsBuildings: Boolean = false
) {
    /** 1日の全体を収めて、印だけを動かす */
    OVERVIEW("overview", R.string.all_2, R.string.show_the_whole_day),

    /** 北を上にしたまま、印を真ん中に置いて追う */
    FOLLOW_2D("follow_2d", R.string.view_2d, R.string.follow_with_north_up),

    /** 進む向きを上にし、少し傾けて、印を下寄りに置いて追う */
    NAVIGATION("navigation", R.string.navigation, R.string.follow_with_your_heading_up, tilts = true, bearing = Bearing.HEADING, showsBuildings = true),

    /**
     * 移動を映像のように見せる（[ReplayCinematic]）
     *
     * 進む向きを真上に固定せず、長い区間の進路に沿った斜めの構図にし、ゆっくり回す。移動の手段で寄りと引きを変え、
     * 着く前に寄って起こす。
     */
    CINEMATIC("cinematic", R.string.cinema, R.string.look_back_on_your_trips_like_a_film, tilts = true, bearing = Bearing.COURSE, showsBuildings = true);

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    /** 画面の上にする方角の決め方 */
    enum class Bearing {
        /** 北を上にする */
        NORTH,

        /** 今の進む向きを上にする（ナビ） */
        HEADING,

        /** 長い区間の進路に沿った斜めの向き（シネマ。小さな曲がりやUターンでは回さない） */
        COURSE
    }

    /** 印を追う見せ方か（全体は追わない） */
    val follows: Boolean get() = this != OVERVIEW

    companion object {
        /** 初めて再生するときの見せ方 */
        val DEFAULT = NAVIGATION

        /** 保存した値から戻す（知らない値・未保存なら [DEFAULT]） */
        fun fromKey(key: String?): ReplayViewMode = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
