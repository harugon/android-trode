package com.harugon.trode.integration

import android.util.Log
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1回の送信の結果
 */
sealed interface WebhookResult {
    data class Success(val code: Int) : WebhookResult

    /** サーバーがエラーを返した（URL やシークレットの設定を見直す必要がある） */
    data class HttpError(val code: Int) : WebhookResult

    /** 接続できなかった（電波・サーバー停止など。あとで再試行する） */
    data class NetworkError(val message: String?) : WebhookResult
}

/**
 * Webhook の HTTP 送信
 *
 * POST で JSON を送り、2xx を成功とみなす。シークレットがあれば本文に署名する。
 * ヘッダーの一覧は docs/webhook.md を参照。
 *
 * open にしているのは、送信の流れ（WebhookSyncManager）のテストで通信しない偽物に差し替えるため。
 */
@Singleton
open class WebhookClient @Inject constructor(private val clock: AppClock) {
    companion object {
        private const val TAG = "WebhookClient"
        private const val USER_AGENT = "Trode-Webhook/1.0 (+https://github.com/harugon/android-trode)"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        const val HEADER_EVENT = "X-Trode-Event"
        const val HEADER_DELIVERY = "X-Trode-Delivery"
        const val HEADER_TIMESTAMP = "X-Trode-Timestamp"
        const val HEADER_SIGNATURE = "X-Trode-Signature"
    }

    open suspend fun post(
        url: String,
        secret: String,
        event: String,
        deliveryId: String,
        body: String
    ): WebhookResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        // 送信を打ち切られたら（送信をオフにしたときなど）、待っている通信を切る（読み書きが IOException で終わる）
        // 送っている最中の接続（送り終えたら null。打ち切りを見張る側と、送る側の別のスレッドから読み書きする）
        val open = AtomicReference<HttpURLConnection?>(null)
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                open.getAndSet(null)?.disconnect()
            }
        }
        try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val timestamp = clock.millis() / 1000
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                // 転送先で本文が変わらないよう、リダイレクトには従わない
                instanceFollowRedirects = false
                setFixedLengthStreamingMode(bytes.size)
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty(HEADER_EVENT, event)
                setRequestProperty(HEADER_DELIVERY, deliveryId)
                setRequestProperty(HEADER_TIMESTAMP, timestamp.toString())
                if (secret.isNotEmpty()) {
                    setRequestProperty(HEADER_SIGNATURE, WebhookSignature.sign(secret, timestamp, body))
                }
            }
            open.set(connection)
            connection.outputStream.use { it.write(bytes) }

            val code = connection.responseCode
            if (code in 200..299) {
                WebhookResult.Success(code)
            } else {
                Log.w(TAG, "送信先がエラーを返しました: HTTP $code")
                WebhookResult.HttpError(code)
            }
        } catch (e: IOException) {
            Log.w(TAG, "送信先への接続に失敗: ${e.message}")
            WebhookResult.NetworkError(e.message)
        } catch (e: IllegalArgumentException) {
            // URL の形式が不正（設定画面で弾いているが念のため）
            WebhookResult.NetworkError(e.message)
        } finally {
            open.set(null)
            watcher.cancel()
            connection?.disconnect()
        }
    }
}
