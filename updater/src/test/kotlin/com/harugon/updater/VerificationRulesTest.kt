package com.harugon.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationRulesTest {
    private val payload = "fake apk".toByteArray()
    private val digest = VerificationRules.sha256Hex(payload)
    private val cert = "c".repeat(64)
    private val info = UpdateInfo(
        packageName = "com.harugon.trode",
        versionCode = 1012,
        versionName = "0.4.0",
        releaseTag = "v0.4.0",
        minSdk = 37,
        targetSdk = 37,
        sizeBytes = payload.size.toLong(),
        sha256 = digest,
        signingCertificateSha256 = cert,
        downloadUrl = "https://updates.example.com/trode.apk",
    )
    private val installed = InstalledFacts("com.harugon.trode", 1001, 37, setOf(cert))
    private val archive = ArchiveFacts("com.harugon.trode", 1012, 37, setOf(cert))

    private fun run(
        size: Long = payload.size.toLong(),
        sha: String = digest,
        a: ArchiveFacts? = archive,
        i: InstalledFacts = installed,
        m: UpdateInfo = info,
    ) = VerificationRules.check(size, sha, a, i, m)

    private fun failedOn(r: VerificationResult): String = (r as VerificationResult.Failed).check

    @Test fun validApkPasses() = assertEquals(VerificationResult.Ok, run())

    @Test fun sha256MatchesKnownVector() =
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", VerificationRules.sha256Hex("abc".toByteArray()))

    @Test fun missingMetadataDigestsAreSkipped() {
        // sha256・署名証明書を配信側が返さないときは、サイズ・パッケージ名・versionCode・インストール済みアプリとの署名一致だけで通す
        assertEquals(VerificationResult.Ok, run(m = info.copy(sha256 = null, signingCertificateSha256 = null)))
        assertEquals("signature", failedOn(run(a = archive.copy(signerCertSha256 = setOf("d".repeat(64))), m = info.copy(sha256 = null, signingCertificateSha256 = null))))
    }

    @Test fun tamperedApkFails() { // TC-005
        assertEquals("sha256", failedOn(run(sha = "0".repeat(64))))
        assertEquals("size", failedOn(run(size = 1)))
    }

    @Test fun differentSigningKeyFails() { // TC-006
        assertEquals("signature", failedOn(run(a = archive.copy(signerCertSha256 = setOf("d".repeat(64))))))
    }

    @Test fun metadataCertificateMustMatchApk() {
        assertEquals("signature", failedOn(run(m = info.copy(signingCertificateSha256 = "e".repeat(64)))))
    }

    @Test fun differentPackageFails() { // TC-007
        assertEquals("packageName", failedOn(run(a = archive.copy(packageName = "com.evil"))))
    }

    @Test fun versionCodeMustMatchAndBeNewer() { // TC-020
        assertEquals("versionCode", failedOn(run(a = archive.copy(versionCode = 1013))))
        assertEquals("versionCode", failedOn(run(i = installed.copy(versionCode = 1012))))
    }

    @Test fun minSdkMustBeSupported() {
        assertEquals("minSdk", failedOn(run(a = archive.copy(minSdk = 38))))
    }

    @Test fun unreadableArchiveFails() {
        assertTrue(run(a = null) is VerificationResult.Failed)
    }

    @Test fun rotatedKeyHistoryIsAccepted() {
        val rotated = "f".repeat(64)
        val r = run(
            a = archive.copy(signerCertSha256 = setOf(rotated)),
            i = installed.copy(signerCertSha256 = setOf(cert, rotated)),
            m = info.copy(signingCertificateSha256 = rotated),
        )
        assertEquals(VerificationResult.Ok, r)
    }
}
