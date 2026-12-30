package com.harugon.trode.ui.replay

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 1日のリプレイで、経路をどう描くか
 *
 * @property key 設定に保存する値（名前を変えても保存した値は変えない）
 * @property label 切り替えのボタンに出す短い名前
 * @property description 読み上げで添える説明
 */
enum class ReplayRouteStyle(val key: String, @param:StringRes private val labelRes: Int, @param:StringRes private val descriptionRes: Int) {
    /** 1日の経路をすべて出し、これから進む先を明るく、通った経路を薄く描く（ナビのように行き先が分かる） */
    AHEAD("ahead", R.string.light_up_ahead, R.string.draws_the_route_ahead_brightly_and_the),

    /** 通った経路だけを、再生に合わせて描き足していく（1日の線が少しずつ描かれていく） */
    TRAIL("trail", R.string.draw_as_you_go, R.string.draws_only_the_route_already_taken);

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    companion object {
        /** 初めて再生するときの描き方 */
        val DEFAULT = AHEAD

        /** 保存した値から戻す（知らない値・未保存なら [DEFAULT]） */
        fun fromKey(key: String?): ReplayRouteStyle = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
