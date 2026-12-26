package com.harugon.updater

/** 端末側の情報。 */
internal data class LocalAppInfo(
    val packageName: String,
    val versionCode: Long,
    val sdkInt: Int,
)

/** 更新確認の判定結果。 */
internal sealed interface CheckDecision {
    data object UpToDate : CheckDecision
    data class Available(val info: UpdateInfo) : CheckDecision
    /** 端末が対応しない。 */
    data class NotApplicable(val reason: String) : CheckDecision
    /** 配信側の応答が端末の条件と矛盾する（不正な応答として扱う）。 */
    data class Invalid(val reason: String) : CheckDecision
}

/**
 * バージョン・互換性の判定。配信サーバー の応答を信用しきらず、端末側でも再検証する。
 * 更新するのは `remoteVersionCode > localVersionCode` のときだけで、versionName は判定に使わない。
 */
internal object UpdateChecker {
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** APK の取得先。応答の downloadUrl（サーバーの設定次第で変わる）は使わず、設定した配信元から作る。 */
    fun apkUrl(apiBase: String, appId: String): String = "$apiBase/$appId.apk"

    fun decide(local: LocalAppInfo, res: UpdateJson, apiBase: String, appId: String): CheckDecision {
        res.appId?.let { if (it != appId) return CheckDecision.Invalid("appId mismatch") }
        val pkg = res.packageName ?: return CheckDecision.Invalid("packageName missing")
        if (pkg != local.packageName) return CheckDecision.Invalid("packageName mismatch")
        // update.json が添付されていないリリースは versionCode が無く、新旧を判定できない
        val code = res.versionCode ?: return CheckDecision.Invalid("versionCode missing")
        if (code <= local.versionCode) return CheckDecision.UpToDate
        val minSdk = res.minSdk
        if (minSdk != null && minSdk > local.sdkInt) return CheckDecision.NotApplicable("INCOMPATIBLE_SDK")
        val tag = res.releaseTag?.takeIf { it.isNotBlank() && it.length <= 64 } ?: return CheckDecision.Invalid("releaseTag")
        val sha = res.sha256?.let { s -> s.lowercase().takeIf { HEX64.matches(it) } ?: return CheckDecision.Invalid("sha256") }
        val cert = res.signingCertificateSha256?.let { s -> s.lowercase().takeIf { HEX64.matches(it) } ?: return CheckDecision.Invalid("signingCertificateSha256") }
        val size = res.sizeBytes?.takeIf { it > 0 } ?: return CheckDecision.Invalid("sizeBytes")
        return CheckDecision.Available(
            UpdateInfo(
                packageName = pkg,
                versionCode = code,
                versionName = res.versionName?.takeIf { it.isNotBlank() } ?: tag.removePrefix("v"),
                releaseTag = tag,
                minSdk = minSdk,
                targetSdk = res.targetSdk,
                sizeBytes = size,
                sha256 = sha,
                signingCertificateSha256 = cert,
                downloadUrl = apkUrl(apiBase, appId),
                publishedAt = res.publishedAt,
                releaseNotes = res.releaseNotes.orEmpty(),
            ),
        )
    }

    /** ダウンロード URL が設定したベース URL と同じ https のスキーム・ホスト・ポート・パス配下か。 */
    fun isAllowedDownloadUrl(url: String, apiBase: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val b = runCatching { java.net.URI(apiBase) }.getOrNull() ?: return false
        if (u.scheme != "https" || b.scheme != "https") return false
        if (u.rawUserInfo != null) return false
        if (!u.host.equals(b.host, ignoreCase = true) || u.port != b.port) return false
        val basePath = b.rawPath.trimEnd('/')
        val path = u.rawPath ?: return false
        if (path.contains("..")) return false
        return path.startsWith("$basePath/")
    }
}
