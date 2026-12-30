package com.harugon.trode.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

/**
 * Android のバックアップ・機種変更の転送の対象（data_extraction_rules.xml）
 *
 * クラウドは 25MB の上限で黙って止まるので使わない。機種変更の転送は記録の DB ごと移す。
 */
@RunWith(RobolectricTestRunner::class)
class DataExtractionRulesTest {

    private data class Rule(val tag: String, val domain: String, val path: String)

    /** 区分（cloud-backup / device-transfer）ごとの include・exclude */
    private fun rules(): Map<String, List<Rule>> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = context.resources.getXml(R.xml.data_extraction_rules)
        val result = mutableMapOf<String, MutableList<Rule>>()
        var section: String? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "cloud-backup", "device-transfer" -> section = parser.name.also { result.getOrPut(it) { mutableListOf() } }
                "include", "exclude" -> result.getValue(section!!) += Rule(
                    parser.name,
                    parser.getAttributeValue(null, "domain"),
                    parser.getAttributeValue(null, "path")
                )
            }
        }
        return result
    }

    @Test
    fun `クラウドのバックアップには何も送らない`() {
        val cloud = rules().getValue("cloud-backup")
        assertTrue("include があると、その分だけ送られる", cloud.none { it.tag == "include" })
        val excluded = cloud.filter { it.path == "." }.map { it.domain }.toSet()
        assertEquals(
            setOf(
                "root", "file", "database", "sharedpref", "external",
                "device_root", "device_file", "device_database", "device_sharedpref"
            ),
            excluded
        )
    }

    @Test
    fun `機種変更の転送では記録の DB を移し、秘密を含む設定は移さない`() {
        val transfer = rules().getValue("device-transfer")
        assertTrue("include があると、それ以外が移らない", transfer.none { it.tag == "include" })
        // 外す DB は、計測の SDK がためた未送信の分だけ
        assertTrue(transfer.filter { it.domain == "database" }.all { it.path.startsWith("google_app_measurement") })
        assertFalse(transfer.any { it.domain == "root" })
        assertFalse("領域ごと外していない", transfer.any { it.path == "." })
        val excludedPrefs = transfer.filter { it.domain == "sharedpref" }.map { it.path }
        assertTrue(excludedPrefs.containsAll(listOf("webhook.xml", "mapbox_token.xml", "custom_maps.xml", "dropbox_settings.xml", "analytics_consent.xml", "diagnostics_settings.xml")))
        assertFalse("Wi-Fi をオフにした答えは移す", "wifi_trial.xml" in excludedPrefs)
        assertFalse("インストール ID は DB と一緒に移す", "webhook_identity.xml" in excludedPrefs)
    }
}
