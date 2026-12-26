package com.harugon.trode.ask

import kotlinx.coroutines.flow.StateFlow

/** 端末内の言語モデルの状態 */
sealed interface QuestionModelStatus {
    /** まだ確かめていない（説明を読んで同意するまでは、確かめることもしない） */
    data object Unknown : QuestionModelStatus

    /** この端末では使えない（非対応の機種など） */
    data object Unsupported : QuestionModelStatus

    /** 使えるが、モデルがまだ端末に入っていない */
    data class Downloadable(val failed: Boolean = false) : QuestionModelStatus

    /** @property bytes 受け取った大きさ（分からなければ null） */
    data class Downloading(val bytes: Long? = null) : QuestionModelStatus

    data object Ready : QuestionModelStatus
}

/** 質問を読む、端末内の言語モデル */
interface QuestionModel {
    val status: StateFlow<QuestionModelStatus>

    /** 使えるかを確かめ、使えるなら最初の質問に備えて読み込んでおく */
    suspend fun prepare()

    /** モデルを端末に入れる */
    suspend fun download()

    /** [prompt] への返事（使えない・時間がかかりすぎる・失敗したときは null） */
    suspend fun generate(prompt: String): String?

    /** 読み込んだモデルを手放す */
    fun release()
}
