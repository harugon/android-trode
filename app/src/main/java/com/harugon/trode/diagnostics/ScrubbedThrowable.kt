package com.harugon.trode.diagnostics

import java.util.Collections
import java.util.IdentityHashMap

/**
 * 文面から位置や秘密の情報になりうる文字列を消した例外（外部へのクラッシュ送信に渡す）
 *
 * 例外の文面は後から変えられないので、発生箇所を写した別の例外にする。元の種類の名前は文面の頭に残す。
 */
class ScrubbedThrowable private constructor(text: String, cause: Throwable?) : Throwable(text, cause) {

    /** 端末内のクラッシュログにも元の種類の名前で出す */
    override fun toString(): String = message.orEmpty()

    companion object {
        /** [original] と、その原因のどれかの文面に消すものがあれば写しを、なければそのまま返す（種類ごとの集計を崩さない） */
        fun of(original: Throwable): Throwable = try {
            if (chain(original).none { it.needsScrub() }) original else copy(original, newSeen())
        } catch (_: Exception) {
            // 文面を確かめられない（getMessage が落ちるなど）ときは、文面を捨てて発生箇所だけにする
            ScrubbedThrowable(original.javaClass.name, null).apply { stackTrace = original.stackTrace }
        }

        private fun newSeen(): MutableSet<Throwable> = Collections.newSetFromMap(IdentityHashMap())

        /** 原因と、一緒に添えられた例外をすべてたどる（循環していても止まる） */
        private fun chain(root: Throwable): Set<Throwable> {
            val seen = newSeen()
            val queue = ArrayDeque(listOf(root))
            while (queue.isNotEmpty()) {
                val t = queue.removeFirst()
                if (!seen.add(t)) continue
                t.cause?.let(queue::add)
                queue.addAll(t.suppressed)
            }
            return seen
        }

        private fun Throwable.needsScrub(): Boolean =
            listOfNotNull(message, localizedMessage).any { CrashScrubber.scrub(it) != it }

        private fun copy(t: Throwable, seen: MutableSet<Throwable>): ScrubbedThrowable {
            seen.add(t)
            val text = t.javaClass.name + t.localizedMessage?.let { ": " + CrashScrubber.scrub(it) }.orEmpty()
            val result = ScrubbedThrowable(text, t.cause?.takeIf { it !in seen }?.let { copy(it, seen) })
            result.stackTrace = t.stackTrace
            t.suppressed.filter { it !in seen }.forEach { result.addSuppressed(copy(it, seen)) }
            return result
        }
    }
}
