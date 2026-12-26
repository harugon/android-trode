package com.harugon.updater

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 配信サーバーの `GET /{appId}.json` のレスポンス。
 * GitHub Releases の update.json から取れなかった項目は null になる。未知の項目は読み捨てる。
 */
@Serializable
internal data class UpdateJson(
    val appId: String? = null,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val releaseTag: String? = null,
    val downloadUrl: String? = null,
    val apkAssetName: String? = null,
    val sizeBytes: Long? = null,
    val sha256: String? = null,
    val signingCertificateSha256: String? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val publishedAt: String? = null,
    val releaseNotes: String? = null,
)

/**
 * 更新の対象となるリリース。端末側の検証に必要な値を持つ。
 * [sha256]・[signingCertificateSha256] は配信側が返したときだけ入り、入っていれば必ず照合する。
 */
@Serializable
data class UpdateInfo(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val releaseTag: String,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val sizeBytes: Long,
    val sha256: String? = null,
    val signingCertificateSha256: String? = null,
    val downloadUrl: String,
    val publishedAt: String? = null,
    val releaseNotes: String = "",
)

/** 更新履歴の1件（16章「更新履歴」）。 */
@Serializable
data class UpdateHistoryEntry(
    @SerialName("at") val atEpochMillis: Long,
    val versionName: String,
    val versionCode: Long,
    val result: String,
    val message: String? = null,
)
