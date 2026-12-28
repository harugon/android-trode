package com.harugon.updater

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.harugon.updater.VerificationRules.toHex
import java.io.File
import java.security.MessageDigest

/**
 * ダウンロードした APK の検証（13章）。サイズ・SHA-256・パッケージ名・versionCode・署名証明書・minSdk を確かめる。
 * 失敗したら呼び出し側で APK を削除する。最終的な署名検証は Android OS がインストール時に行う。
 */
internal class ApkVerifier(private val context: Context) {

    fun verify(file: File, info: UpdateInfo): VerificationResult {
        if (!file.isFile) return VerificationResult.Failed("file", "missing")
        val digest = VerificationRules.sha256Hex(file)
        val archive = readArchive(file)
        val installed = readInstalled()
        return VerificationRules.check(file.length(), digest, archive, installed, info)
    }

    private fun readArchive(file: File): ArchiveFacts? {
        val pm = context.packageManager
        val pi = getArchiveInfo(pm, file.absolutePath) ?: return null
        return ArchiveFacts(
            packageName = pi.packageName,
            versionCode = pi.longVersionCodeCompat(),
            minSdk = pi.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE,
            signerCertSha256 = currentSigners(pi),
        )
    }

    private fun readInstalled(): InstalledFacts {
        val pm = context.packageManager
        val pi = getInstalledInfo(pm, context.packageName)
        return InstalledFacts(
            packageName = context.packageName,
            versionCode = pi.longVersionCodeCompat(),
            sdkInt = Build.VERSION.SDK_INT,
            signerCertSha256 = allSigners(pi),
        )
    }

    companion object {
        /** インストール済みアプリの現在の署名証明書 SHA-256（update.json の signingCertificateSha256 と比べる値）。 */
        fun installedSigningCertificateSha256(context: Context): Set<String> {
            val pi = getInstalledInfo(context.packageManager, context.packageName)
            return currentSigners(pi)
        }

        @Suppress("DEPRECATION")
        @SuppressLint("PackageManagerGetSignatures")
        private fun getArchiveInfo(pm: PackageManager, path: String): PackageInfo? {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            return if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(path, flags)
            }
        }

        @Suppress("DEPRECATION")
        @SuppressLint("PackageManagerGetSignatures")
        private fun getInstalledInfo(pm: PackageManager, packageName: String): PackageInfo {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            return if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
        }

        /** 現在の署名者（複数署名者の APK ではその全員）。 */
        @Suppress("DEPRECATION")
        private fun currentSigners(pi: PackageInfo): Set<String> {
            val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
                val si = pi.signingInfo ?: return emptySet()
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory?.takeLast(1)?.toTypedArray()
            } else {
                pi.signatures
            }
            return sigs.orEmpty().map { certSha256(it) }.toSet()
        }

        /** インストール済みアプリの署名者。鍵ローテーション（APK Signature Scheme v3）の過去の証明書も含める。 */
        @Suppress("DEPRECATION")
        private fun allSigners(pi: PackageInfo): Set<String> {
            val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
                val si = pi.signingInfo ?: return emptySet()
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            } else {
                pi.signatures
            }
            return sigs.orEmpty().map { certSha256(it) }.toSet()
        }

        private fun certSha256(sig: Signature): String = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).toHex()

        @Suppress("DEPRECATION")
        private fun PackageInfo.longVersionCodeCompat(): Long =
            if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    }
}
