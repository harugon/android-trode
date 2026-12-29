package com.harugon.trode.screenshots

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * 画面を、読み上げと同じ仕組み（ユーザー補助）で操作して撮る
 *
 * 指の動きではなく操作の名前で動かすので、部品の位置や大きさを変えても同じ画面になる。
 */
internal class Screen(private val automation: UiAutomation, private val outputDir: File, private val maps: Maps) {

    init {
        // メニューなど、別のウィンドウに出る部品も探す
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }

    /** 名前（読み上げの説明か文字）が [label] の部品を押す */
    fun click(label: String) = act(label, AccessibilityNodeInfo.ACTION_CLICK)

    /** スライダー [label] を [value]（0〜1）にする */
    fun slide(label: String, value: Float) = act(
        label,
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
        Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
    )

    /** 部品に付いている、[action] という名前の操作をする */
    fun custom(action: String) {
        val node = waitFor("操作「$action」") { it.actionList.any { a -> a.label == action } }
        check(node.performAction(node.actionList.first { it.label == action }.id)) { "「$action」を操作できませんでした" }
    }

    fun waitFor(label: String): AccessibilityNodeInfo = waitFor("「$label」") { it.named(label) }

    /**
     * 地図を描き終え、画面が動かなくなるまで待って撮る
     *
     * CI では地図を CPU で描くので、傾けた地図の1枚に十数秒かかる。画面が変わらないだけでは、描いている途中と見分けられない。
     */
    fun capture(name: String) {
        awaitMap()
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        var last = shot()
        var stable = 0
        while (stable < STABLE_COUNT && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(STEP_MS)
            val next = shot()
            stable = if (next.sameAs(last)) stable + 1 else 0
            last = next
        }
        save(last, name)
        check(stable >= STABLE_COUNT) { "$name: 画面が止まりませんでした" }
    }

    /** 操作が地図に伝わり、描き終えるまで待つ */
    fun awaitMap() {
        SystemClock.sleep(MIN_WAIT_MS)
        maps.awaitIdle()
    }

    /** うまくいかなかったときの画面と、部品の一覧を残す */
    fun dump(name: String) {
        automation.clearCache()
        save(shot(), "failed_$name")
        File(outputDir, "failed_$name.txt").writeText(nodes().joinToString("\n") {
            "${it.className} desc=${it.contentDescription} text=${it.text} ${it.actionList.mapNotNull { a -> a.label }}"
        })
    }

    private fun act(label: String, action: Int, arguments: Bundle? = null) {
        val node = waitFor("「$label」") { it.named(label) && it.owner(action) != null }.owner(action)!!
        check(node.performAction(action, arguments)) { "「$label」を操作できませんでした" }
    }

    private fun waitFor(what: String, condition: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + FIND_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            // 前に読んだ部品の一覧が残っていると、画面が変わったことに気づけない
            automation.clearCache()
            nodes().firstOrNull(condition)?.let { return it }
            SystemClock.sleep(200)
        }
        error("$what が画面に出ませんでした")
    }

    private fun nodes(): Sequence<AccessibilityNodeInfo> {
        fun walk(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(walk(it)) }
        }
        return automation.windows.asSequence().mapNotNull { it.root }.filter { it.packageName == PACKAGE }.flatMap(::walk)
    }

    private fun AccessibilityNodeInfo.named(label: String) =
        contentDescription?.toString() == label || text?.toString() == label

    /** この部品か、これを包む部品のうち、[action] を受けるもの */
    private fun AccessibilityNodeInfo.owner(action: Int): AccessibilityNodeInfo? =
        generateSequence(this) { it.parent }.firstOrNull { node -> node.isEnabled && node.actionList.any { it.id == action } }

    private fun shot(): Bitmap = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)

    private fun save(bitmap: Bitmap, name: String) {
        outputDir.mkdirs()
        File(outputDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val PACKAGE = "com.harugon.trode"
        const val MIN_WAIT_MS = 5_000L
        const val STEP_MS = 1_000L
        const val STABLE_COUNT = 5
        const val FIND_TIMEOUT_MS = 45_000L
        const val TIMEOUT_MS = 90_000L
    }
}
