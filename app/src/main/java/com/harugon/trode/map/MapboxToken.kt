package com.harugon.trode.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mapbox のアクセストークンの確認結果
 */
sealed interface MapboxTokenCheck {
    /** 使える */
    data object Valid : MapboxTokenCheck

    /** 入力が正しくない（理由を画面に出す） */
    data class Rejected(val reason: String) : MapboxTokenCheck

    /** 通信できず確かめられなかった */
    data object Unreachable : MapboxTokenCheck
}

/**
 * Mapbox のアクセストークンの確認
 */
object MapboxToken {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    /**
     * 形式の確認（通信しない）
     *
     * アプリに入れるのは公開トークン（pk.）だけにする。シークレットトークン（sk.）は
     * 端末に置くと漏れたときに Mapbox のアカウントを操作されるおそれがある。
     *
     * @return 問題があれば理由、なければ null
     */
    fun formatProblem(token: String): String? {
        val trimmed = token.trim()
        return when {
            trimmed.isEmpty() -> "トークンを入力してください"
            trimmed.startsWith("sk.") ->
                "シークレットトークン（sk.）は使えません。公開トークン（pk.）を入力してください"
            !trimmed.startsWith("pk.") -> "Mapbox の公開トークン（pk. で始まる）を入力してください"
            trimmed.any { it.isWhitespace() } -> "トークンに空白が含まれています"
            else -> null
        }
    }

    /**
     * 実際にスタイルを読めるか確かめる（Mapbox Streets のスタイル JSON を取得する）
     */
    suspend fun verify(token: String): MapboxTokenCheck {
        formatProblem(token)?.let { return MapboxTokenCheck.Rejected(it) }
        val uri = MapStyle.MAPBOX_STREETS.styleUri(token) ?: return MapboxTokenCheck.Rejected("トークンを入力してください")
        return withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(uri).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                }
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> MapboxTokenCheck.Valid
                    HttpURLConnection.HTTP_UNAUTHORIZED -> MapboxTokenCheck.Rejected("トークンが無効です。Mapbox のアカウント画面で確認してください")
                    HttpURLConnection.HTTP_FORBIDDEN ->
                        MapboxTokenCheck.Rejected("このトークンでは地図を読めません（URL の制限やスコープを確認してください）")
                    else -> MapboxTokenCheck.Unreachable
                }
            } catch (e: IOException) {
                MapboxTokenCheck.Unreachable
            } finally {
                connection?.disconnect()
            }
        }
    }
}
