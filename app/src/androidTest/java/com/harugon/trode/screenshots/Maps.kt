package com.harugon.trode.screenshots

import android.app.Instrumentation
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.maplibre.android.maps.MapView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 画面に出ている地図が、タイルを読み込んで描き終えるのを待つ */
internal class Maps(private val instrumentation: Instrumentation) {

    /** 地図を動かした直後は、動かす前の「描き終えた」が遅れて届くことがあるので、続けて何度か確かめる */
    fun awaitIdle() = repeat(ROUNDS) { awaitIdleOnce() }

    /** 操作が画面に伝わり、リプレイのカメラが動くまで待つ（カメラは画面の1コマごとに動く。描き終わりは待たない） */
    fun awaitCamera() {
        val frames = CountDownLatch(CAMERA_FRAMES)
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                frames.countDown()
                if (frames.count > 0) Choreographer.getInstance().postFrameCallback(this)
            }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        check(frames.await(TIMEOUT_S, TimeUnit.SECONDS)) { "画面が動きませんでした" }
    }

    private fun awaitIdleOnce() {
        var views = emptyList<MapView>()
        instrumentation.runOnMainSync { views = visible() }
        views.forEach { view ->
            val idle = CountDownLatch(1)
            val listener = MapView.OnDidBecomeIdleListener { idle.countDown() }
            instrumentation.runOnMainSync {
                view.addOnDidBecomeIdleListener(listener)
                // もう描き終えていると知らせが来ないので、描き直させる
                view.getMapAsync { it.triggerRepaint() }
            }
            val finished = idle.await(TIMEOUT_S, TimeUnit.SECONDS)
            instrumentation.runOnMainSync { view.removeOnDidBecomeIdleListener(listener) }
            check(finished) { "地図を描き終えませんでした" }
        }
    }

    private fun visible(): List<MapView> {
        fun find(view: View): List<MapView> = when (view) {
            is MapView -> listOf(view).filter { it.isShown }
            is ViewGroup -> (0 until view.childCount).flatMap { find(view.getChildAt(it)) }
            else -> emptyList()
        }
        return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .flatMap { find(it.window.decorView) }
    }

    private companion object {
        const val ROUNDS = 3
        const val CAMERA_FRAMES = 30

        /** 傾けた地図は、CI では1回描き直すのに1分以上かかることがある */
        const val TIMEOUT_S = 480L
    }
}
