package com.harugon.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json

class UpdateCheckerTest {
    private val base = "https://updates.example.com"
    private val appId = "trode"
    private val local = LocalAppInfo("com.harugon.trode", 1001, 37)

    private fun res(
        code: Long? = 1012,
        pkg: String? = "com.harugon.trode",
        minSdk: Int? = 37,
        sha: String? = "A".repeat(64),
        cert: String? = "b".repeat(64),
        size: Long? = 100,
        tag: String? = "v1.0.12",
        id: String? = "trode",
    ) = UpdateJson(
        appId = id,
        packageName = pkg,
        versionName = "1.0.12",
        versionCode = code,
        releaseTag = tag,
        downloadUrl = "https://other.example.com/trode.apk",
        sizeBytes = size,
        sha256 = sha,
        signingCertificateSha256 = cert,
        minSdk = minSdk,
        targetSdk = 37,
    )

    private fun decide(r: UpdateJson) = UpdateChecker.decide(local, r, base, appId)

    @Test fun newerVersionIsAvailable() {
        val d = decide(res())
        assertTrue(d is CheckDecision.Available)
        d as CheckDecision.Available
        assertEquals(1012L, d.info.versionCode)
        assertEquals("a".repeat(64), d.info.sha256) // 小文字にそろえる
        // APK の取得先は応答の downloadUrl ではなく、設定した配信元から作る
        assertEquals("https://updates.example.com/trode.apk", d.info.downloadUrl)
    }

    @Test fun sameOrLowerVersionIsNotAnUpdate() {
        assertEquals(CheckDecision.UpToDate, decide(res(code = 1001)))
        assertEquals(CheckDecision.UpToDate, decide(res(code = 900)))
    }

    @Test fun missingVersionCodeIsInvalid() {
        assertTrue(decide(res(code = null)) is CheckDecision.Invalid)
    }

    @Test fun otherPackageOrAppIsRejected() {
        assertTrue(decide(res(pkg = "com.evil")) is CheckDecision.Invalid)
        assertTrue(decide(res(pkg = null)) is CheckDecision.Invalid)
        assertTrue(decide(res(id = "ocapture")) is CheckDecision.Invalid)
    }

    @Test fun unsupportedSdkIsNotApplicable() {
        assertEquals(CheckDecision.NotApplicable("INCOMPATIBLE_SDK"), decide(res(minSdk = 38)))
    }

    @Test fun unknownMinSdkIsAccepted() {
        assertTrue(decide(res(minSdk = null)) is CheckDecision.Available)
    }

    @Test fun malformedDigestIsRejected() {
        assertTrue(decide(res(sha = "xyz")) is CheckDecision.Invalid)
        assertTrue(decide(res(cert = "xyz")) is CheckDecision.Invalid)
    }

    @Test fun missingDigestAndCertificateAreAllowedAsNull() {
        val d = decide(res(sha = null, cert = null))
        assertTrue(d is CheckDecision.Available)
        d as CheckDecision.Available
        assertNull(d.info.sha256)
        assertNull(d.info.signingCertificateSha256)
    }

    @Test fun sizeAndTagAreRequired() {
        assertTrue(decide(res(size = null)) is CheckDecision.Invalid)
        assertTrue(decide(res(size = 0)) is CheckDecision.Invalid)
        assertTrue(decide(res(tag = null)) is CheckDecision.Invalid)
    }

    @Test fun parsesWorkerResponse() {
        val text = """
            {"appId":"trode","name":"Trode","packageName":"com.harugon.trode","versionName":"1.0.12","versionCode":1012,
             "releaseTag":"v1.0.12","downloadUrl":"https://updates.example.com/trode.apk","apkAssetName":"Trode-1.0.12.apk",
             "sizeBytes":1234,"sha256":null,"signingCertificateSha256":null,"minSdk":null,"targetSdk":null,
             "publishedAt":"2026-12-12T00:00:00Z","releaseNotes":"x","unknownField":1}
        """.trimIndent()
        val r = Json { ignoreUnknownKeys = true }.decodeFromString(UpdateJson.serializer(), text)
        assertEquals(1012L, r.versionCode)
        assertNull(r.sha256)
        assertTrue(decide(r) is CheckDecision.Available)
    }

    @Test fun downloadMustStayOnTheConfiguredHost() {
        assertFalse(UpdateChecker.isAllowedDownloadUrl("https://evil.example.com/trode.apk", base))
        assertFalse(UpdateChecker.isAllowedDownloadUrl("http://updates.example.com/trode.apk", base))
        assertFalse(UpdateChecker.isAllowedDownloadUrl("https://updates.example.com:8443/trode.apk", base))
        assertFalse(UpdateChecker.isAllowedDownloadUrl("https://user@updates.example.com/trode.apk", base))
        assertFalse(UpdateChecker.isAllowedDownloadUrl("https://updates.example.com/../trode.apk", base))
        assertTrue(UpdateChecker.isAllowedDownloadUrl("https://UPDATES.example.com/trode.apk", base))
        assertTrue(UpdateChecker.isAllowedDownloadUrl(UpdateChecker.apkUrl(base, appId), base))
    }
}
