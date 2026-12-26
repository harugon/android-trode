package com.harugon.trode.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/**
 * レシーバーの中の時間のかかる処理が終わるまで、プロセスを保つ（goAsync）
 */
@RunWith(RobolectricTestRunner::class)
class AsyncReceiversTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class TestReceiver(private val scope: CoroutineScope, private val gate: CompletableDeferred<Unit>) : BroadcastReceiver() {
        val done = CompletableDeferred<Unit>()
        override fun onReceive(context: Context?, intent: Intent?) {
            runAsync(scope, "TestReceiver") {
                gate.await()
                done.complete(Unit)
            }
        }
    }

    @Test
    fun `処理が終わるまで終わりを知らせず、終わったら知らせる`() {
        val gate = CompletableDeferred<Unit>()
        val receiver = TestReceiver(CoroutineScope(SupervisorJob() + Dispatchers.Default), gate)
        context.registerReceiver(receiver, IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED)

        context.sendBroadcast(Intent(ACTION).setPackage(context.packageName))
        shadowOf(Looper.getMainLooper()).idle()

        val shadow = shadowOf(receiver)
        assertTrue(shadow.wentAsync())
        val finished = shadowOf(shadow.originalPendingResult).future
        assertFalse(finished.isDone)

        gate.complete(Unit)
        runBlocking { withTimeout(5_000) { receiver.done.await() } }
        finished.get(5, TimeUnit.SECONDS)
        assertTrue(finished.isDone)
    }

    private companion object {
        const val ACTION = "com.harugon.trode.test.ASYNC_RECEIVER"
    }
}
