package com.harugon.trode.ask

import android.content.Context
import android.util.Log
import com.google.mlkit.common.MlKit
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemini Nano（端末に入っている Google の言語モデル。ML Kit の GenAI Prompt API から使う）
 *
 * 渡すのは質問の文と、合う場所が見つからないときの場所の名前・種類だけ。文は端末の中で処理されるが、SDK は利用状況の統計
 * （機種・処理時間・文字の量・識別子など）を Google へ送る。そのため、画面で説明を読んで同意するまでは
 * 何も呼ばない（ML Kit の自動の初期化もマニフェストで止め、[client] で初めて始める）。
 *
 * 試験提供（experimental）の機能（出力の形を縛る・指示の使い回し）は、製品では使えないので使わない。
 */
@Singleton
class GeminiNanoModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val consent: AskConsent
) : QuestionModel {

    private val _status = MutableStateFlow<QuestionModelStatus>(QuestionModelStatus.Unknown)
    override val status: StateFlow<QuestionModelStatus> = _status.asStateFlow()

    private var model: GenerativeModel? = null

    private fun client(): GenerativeModel? {
        if (!consent.accepted.value) return null
        return synchronized(this) {
            model ?: run {
                if (!initialized) {
                    MlKit.initialize(context)
                    initialized = true
                }
                Generation.getClient().also { model = it }
            }
        }
    }

    override suspend fun prepare() {
        val checked = guarded("状態を確かめられませんでした") { client()?.checkStatus() }
        // ダウンロードの途中の表示を、確かめた結果で上書きしない
        if (_status.value is QuestionModelStatus.Downloading && checked != FeatureStatus.AVAILABLE) return
        _status.value = when (checked) {
            FeatureStatus.AVAILABLE -> QuestionModelStatus.Ready
            FeatureStatus.DOWNLOADABLE -> QuestionModelStatus.Downloadable()
            // ほかのアプリや前回の操作で始まったダウンロードにも、download() で合流できる
            FeatureStatus.DOWNLOADING -> QuestionModelStatus.Downloadable()
            else -> if (consent.accepted.value) QuestionModelStatus.Unsupported else QuestionModelStatus.Unknown
        }
        if (_status.value == QuestionModelStatus.Ready) guarded("読み込めませんでした") { client()?.warmup() }
    }

    override suspend fun download() {
        val client = guarded("始められませんでした") { client() } ?: return
        _status.value = QuestionModelStatus.Downloading()
        try {
            client.download().collect { progress ->
                when (progress) {
                    is DownloadStatus.DownloadProgress -> _status.value = QuestionModelStatus.Downloading(progress.totalBytesDownloaded)
                    is DownloadStatus.DownloadCompleted -> _status.value = QuestionModelStatus.Ready
                    is DownloadStatus.DownloadFailed -> {
                        Log.w(TAG, "モデルをダウンロードできませんでした", progress.e)
                        _status.value = QuestionModelStatus.Downloadable(failed = true)
                    }
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            _status.value = QuestionModelStatus.Unknown
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "モデルをダウンロードできませんでした", e)
            _status.value = QuestionModelStatus.Downloadable(failed = true)
        }
        // 終わりの知らせがないまま流れが閉じたら、確かめ直す
        if (_status.value is QuestionModelStatus.Downloading) {
            _status.value = QuestionModelStatus.Unknown
            prepare()
        }
    }

    override suspend fun generate(prompt: String): String? {
        if (_status.value != QuestionModelStatus.Ready) return null
        val request = generateContentRequest(TextPart(prompt)) {
            // 同じ質問には、いつも同じ読み方をさせる
            temperature = 0f
            topK = 1
            seed = 0
            candidateCount = 1
            maxOutputTokens = MAX_OUTPUT_TOKENS
        }
        return withTimeoutOrNull(TIMEOUT_MS) {
            repeat(ATTEMPTS) { attempt ->
                try {
                    return@withTimeoutOrNull client()?.generateContent(request)?.candidates?.firstOrNull()?.text
                } catch (e: GenAiException) {
                    Log.w(TAG, "質問を読めませんでした（${e.errorCode}）", e)
                    // 混み合っているときだけ少し待って試す。使用量の上限・バックグラウンドなどは、待っても変わらない
                    if (e.errorCode != GenAiException.ErrorCode.BUSY || attempt == ATTEMPTS - 1) return@withTimeoutOrNull null
                    delay(e.retryDelay.toMillis().coerceIn(RETRY_MS, TIMEOUT_MS))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "質問を読めませんでした", e)
                    return@withTimeoutOrNull null
                }
            }
            null
        }
    }

    override fun release() {
        synchronized(this) {
            model?.close()
            model = null
        }
        if (_status.value !is QuestionModelStatus.Downloading) _status.value = QuestionModelStatus.Unknown
    }

    private suspend fun <T> guarded(message: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, message, e)
        null
    }

    private companion object {
        const val TAG = "GeminiNanoModel"
        const val MAX_OUTPUT_TOKENS = 200
        const val TIMEOUT_MS = 20_000L
        const val RETRY_MS = 500L
        const val ATTEMPTS = 3

        /** MlKit.initialize は、プロセスで1度だけ呼べる */
        @Volatile
        var initialized = false
    }
}
