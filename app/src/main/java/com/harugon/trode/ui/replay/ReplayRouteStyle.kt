package com.harugon.trode.ui.replay

/**
 * 1日のリプレイで、経路をどう描くか
 *
 * @property key 設定に保存する値（名前を変えても保存した値は変えない）
 * @property label 切り替えのボタンに出す短い名前
 * @property description 読み上げで添える説明
 */
enum class ReplayRouteStyle(val key: String, val label: String, val description: String) {
    /** 1日の経路をすべて出し、これから進む先を明るく、通った経路を薄く描く（ナビのように行き先が分かる） */
    AHEAD("ahead", "先を明るく", "これから進む経路を明るく、通った経路を薄く描く"),

    /** 通った経路だけを、再生に合わせて描き足していく（1日の線が少しずつ描かれていく） */
    TRAIL("trail", "描いていく", "通った経路だけを、再生に合わせて描いていく");

    companion object {
        /** 初めて再生するときの描き方 */
        val DEFAULT = AHEAD

        /** 保存した値から戻す（知らない値・未保存なら [DEFAULT]） */
        fun fromKey(key: String?): ReplayRouteStyle = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
