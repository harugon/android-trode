package com.harugon.trode.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.theme.AppMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 日を移ったときの一覧の動き（上の日付と同じ向きに入れ替える）
 *
 * 日付は翌日へ移ると右から入ってくるので、一覧も同じ向きから入れる（日付だけ滑って一覧がその場で
 * 薄く入れ替わると、どちらへ移ったのかが伝わりにくい）。
 *
 * 新しい日の区間は読み込んでから届くので、日を移った時点では今の一覧を薄くして逃がし、
 * 新しい日の区間が届いたところで新しい一覧を入れる（読み込みを待つ間に、前の日の中身を入れてしまわないため）。
 */
class DaySwitchMotion internal constructor(initialDate: LocalDate) {
    internal val offset = Animatable(0f)
    internal val alpha = Animatable(1f)

    /** 一覧が表している日（入れ替えの動きを最後に始めた日） */
    internal var shownDate by mutableStateOf(initialDate)
        private set

    /**
     * 日を移って、新しい日の区間を入れている途中か。
     * この間に届いた区間は、項目ごとには薄く出さない（一覧ごと入れるので、二重に薄くしない）
     */
    var switching by mutableStateOf(false)
        private set

    /**
     * 新しい日の区間を待っていて、前の日の一覧を薄くして逃がしている間か。
     * この間は前の日の一覧が見えないので、押したり読み上げたりできないようにする（見えないカードで詳細が開かないように）
     */
    internal var waiting by mutableStateOf(false)
        private set

    /**
     * 表示する日 [date] と、いま一覧にある区間の日 [itemsDate] に合わせて動かす
     *
     * 区間の日が表示する日に追いつくまで（読み込み中）は今の一覧を逃がし、追いついたら新しい一覧を入れる。
     * 途中で次の日へ移ったら（このコルーチンは取り消される）、続きは次の呼び出しが今の位置から引き継ぐ。
     */
    internal suspend fun follow(date: LocalDate, itemsDate: LocalDate?) {
        if (date == shownDate && !switching) return
        val forward = date > shownDate
        if (itemsDate != date) {
            // 読み込みを待つ間: 今の一覧を、進む向きと逆へ少しずらして薄くする
            switching = true
            waiting = true
            coroutineScope {
                launch { alpha.animateTo(0f, tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut)) }
                launch { offset.animateTo(if (forward) -EXIT_SHIFT else EXIT_SHIFT, tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut)) }
            }
            return
        }
        // 読み込み終えた: 新しい一覧を、進む向きから入れる
        switching = true
        waiting = false
        shownDate = date
        alpha.snapTo(0f)
        offset.snapTo(if (forward) ENTER_SHIFT else -ENTER_SHIFT)
        coroutineScope {
            launch { alpha.animateTo(1f, tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) }
            launch { offset.animateTo(0f, tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) }
        }
        switching = false
    }

    private companion object {
        /** 入ってくるときにずらす量（dp）。全幅で滑らせると重いので、向きが分かるだけにする */
        const val ENTER_SHIFT = 32f
        const val EXIT_SHIFT = 16f
    }
}

/**
 * 表示している日 [date] と、一覧にある区間の日 [itemsDate]（読み込み中は前の日のまま）から、一覧の入れ替えの動きを作る
 */
@Composable
fun rememberDaySwitchMotion(date: LocalDate, itemsDate: LocalDate?): DaySwitchMotion {
    val motion = remember { DaySwitchMotion(date) }
    LaunchedEffect(date, itemsDate) { motion.follow(date, itemsDate) }
    return motion
}

/** 一覧に [DaySwitchMotion] の動きをつける（描画の段階で読むので、動いている間に一覧を組み立て直さない） */
fun Modifier.daySwitch(motion: DaySwitchMotion): Modifier = graphicsLayer {
    translationX = motion.offset.value * 1.dp.toPx()
    alpha = motion.alpha.value
}.then(
    // 前の日の一覧を逃がしている間は、指の操作を一覧に渡さず、読み上げの対象からも外す
    if (motion.waiting) {
        Modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
            .clearAndSetSemantics { }
    } else Modifier
)
