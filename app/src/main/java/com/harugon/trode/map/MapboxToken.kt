package com.harugon.trode.map

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
            trimmed.isEmpty() -> txt(R.string.enter_a_token)
            trimmed.startsWith("sk.") ->
                txt(R.string.secret_tokens_sk_cant_be_used_enter_a)
            !trimmed.startsWith("pk.") -> txt(R.string.enter_a_mapbox_public_token_starts_with)
            trimmed.any { it.isWhitespace() } -> txt(R.string.the_token_contains_spaces)
            else -> null
        }
    }

    /**
     * 実際にスタイルを読めるか確かめる（Mapbox Streets のスタイル JSON を取得する）
     */
    suspend fun verify(token: String): MapboxTokenCheck {
        formatProblem(token)?.let { return MapboxTokenCheck.Rejected(it) }
        val uri = MapStyle.MAPBOX_STREETS.styleUri(token) ?: return MapboxTokenCheck.Rejected(txt(R.string.enter_a_token))
        return withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(uri).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                }
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> MapboxTokenCheck.Valid
                    HttpURLConnection.HTTP_UNAUTHORIZED -> MapboxTokenCheck.Rejected(txt(R.string.the_token_isnt_valid_check_it_on_your))
                    HttpURLConnection.HTTP_FORBIDDEN ->
                        MapboxTokenCheck.Rejected(txt(R.string.this_token_cant_load_the_map_check_its))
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
