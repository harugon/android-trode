package com.harugon.updater

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** APK 検証の結果（13章）。 */
sealed interface VerificationResult {
    data object Ok : VerificationResult
    data class Failed(val check: String, val detail: String) : VerificationResult
}

/** 端末から読んだ APK の情報（Android API に依存しない形）。 */
internal data class ArchiveFacts(
    val packageName: String,
    val versionCode: Long,
    val minSdk: Int,
    /** APK の現在の署名者の証明書 SHA-256（小文字16進）。 */
    val signerCertSha256: Set<String>,
)

internal data class InstalledFacts(
    val packageName: String,
    val versionCode: Long,
    val sdkInt: Int,
    /** インストール済みアプリの署名者の証明書 SHA-256。鍵ローテーション後は過去の証明書も含めてよい。 */
    val signerCertSha256: Set<String>,
)

/**
 * 13章の検証ルール。Android の API から事実を集める部分（[ApkVerifier]）と分け、JVM の単体テストで確かめられるようにする。
 * 署名証明書の比較基準はメタデータではなく、インストール済みアプリの署名情報とする。
 */
internal object VerificationRules {
    fun check(
        fileSize: Long,
        fileSha256: String,
        archive: ArchiveFacts?,
        installed: InstalledFacts,
        info: UpdateInfo,
    ): VerificationResult {
        fun fail(check: String, detail: String) = VerificationResult.Failed(check, detail)
        if (fileSize != info.sizeBytes) return fail("size", "expected ${info.sizeBytes}, got $fileSize")
        // 配信側が sha256 を返したときだけ照合する（update.json も SHA256SUMS.txt も無いリリースでは null）
        if (info.sha256 != null && !fileSha256.equals(info.sha256, ignoreCase = true)) return fail("sha256", "digest mismatch")
        if (archive == null) return fail("archive", "not a readable APK")
        if (archive.packageName != installed.packageName) return fail("packageName", archive.packageName)
        if (info.packageName != installed.packageName) return fail("packageName", "metadata ${info.packageName}")
        if (archive.versionCode != info.versionCode) return fail("versionCode", "apk ${archive.versionCode} != metadata ${info.versionCode}")
        if (archive.versionCode <= installed.versionCode) return fail("versionCode", "not newer than installed ${installed.versionCode}")
        if (archive.minSdk > installed.sdkInt) return fail("minSdk", "requires ${archive.minSdk}")
        if (archive.signerCertSha256.isEmpty() || installed.signerCertSha256.isEmpty()) return fail("signature", "no certificates")
        if (archive.signerCertSha256.none { it in installed.signerCertSha256 }) return fail("signature", "signer differs from installed app")
        val metaCert = info.signingCertificateSha256?.lowercase()
        if (metaCert != null && metaCert !in archive.signerCertSha256) return fail("signature", "metadata certificate differs")
        return VerificationResult.Ok
    }

    fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256Hex(file: File): String = file.inputStream().use { sha256Hex(it) }

    fun sha256Hex(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(DEFAULT_BUFFER_SIZE * 8)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return md.digest().toHex()
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
