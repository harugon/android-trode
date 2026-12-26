package com.harugon.trode.ui.replay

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
    val label: String,
    val description: String,
    val tilts: Boolean = false,
    val bearing: Bearing = Bearing.NORTH,
    val showsBuildings: Boolean = false
) {
    /** 1日の全体を収めて、印だけを動かす */
    OVERVIEW("overview", "全体", "1日の全体を表示"),

    /** 北を上にしたまま、印を真ん中に置いて追う */
    FOLLOW_2D("follow_2d", "2D", "北を上にして追う"),

    /** 進む向きを上にし、少し傾けて、印を下寄りに置いて追う */
    NAVIGATION("navigation", "ナビ", "進む向きを上にして追う", tilts = true, bearing = Bearing.HEADING, showsBuildings = true),

    /**
     * 移動を映像のように見せる（[ReplayCinematic]）
     *
     * 進む向きを真上に固定せず、長い区間の進路に沿った斜めの構図にし、ゆっくり回す。移動の手段で寄りと引きを変え、
     * 着く前に寄って起こす。
     */
    CINEMATIC("cinematic", "シネマ", "移動を映像のように振り返る", tilts = true, bearing = Bearing.COURSE, showsBuildings = true);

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
