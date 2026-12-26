package com.harugon.trode.integration

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebhookUrlTest {

    private fun valid(url: String) = WebhookSettingsStore.isValidUrl(url)

    @Test
    fun `https はどの送信先でも使える`() {
        assertTrue(valid("https://example.com/trode/webhook"))
        assertTrue(valid("  https://example.com:8443/webhook  "))
        assertTrue(valid("https://203.0.113.5/webhook"))
    }

    @Test
    fun `http は家庭内・VPN 内の送信先だけに使える`() {
        assertTrue(valid("http://localhost:8787/webhook"))
        assertTrue(valid("http://127.0.0.1:8787/webhook"))
        assertTrue(valid("http://192.168.1.10:8787/webhook"))
        assertTrue(valid("http://10.0.0.5/webhook"))
        assertTrue(valid("http://172.16.0.1/webhook"))
        assertTrue(valid("http://172.31.255.255/webhook"))
        assertTrue(valid("http://169.254.1.1/webhook"))
        assertTrue(valid("http://100.64.0.1/webhook"))
        assertTrue(valid("http://100.127.255.255/webhook"))
        assertTrue(valid("http://[::1]:8787/webhook"))
        assertTrue(valid("http://[fd12:3456::1]/webhook"))
        assertTrue(valid("http://[fe80::1]/webhook"))
        assertTrue(valid("http://raspberrypi:8787/webhook"))
        assertTrue(valid("http://nas.local/webhook"))
        assertTrue(valid("http://NAS.LAN/webhook"))
        assertTrue(valid("http://server.home.arpa/webhook"))
        assertTrue(valid("http://pc.tail1234.ts.net:8787/webhook"))
    }

    @Test
    fun `インターネット上の送信先には http を使えない`() {
        assertFalse(valid("http://example.com/webhook"))
        assertFalse(valid("http://203.0.113.5/webhook"))
        assertFalse(valid("http://172.32.0.1/webhook"))
        assertFalse(valid("http://100.128.0.1/webhook"))
        assertFalse(valid("http://8.8.8.8/webhook"))
        assertFalse(valid("http://[2001:db8::1]/webhook"))
        // 末尾が似ているだけの名前
        assertFalse(valid("http://evil-local.com/webhook"))
        assertFalse(valid("http://192.168.1.10.example.com/webhook"))
    }

    @Test
    fun `形式が正しくない URL は使えない`() {
        assertFalse(valid(""))
        assertFalse(valid("https://"))
        assertFalse(valid("https://a b/webhook"))
        assertFalse(valid("ftp://example.com/webhook"))
        assertFalse(valid("example.com/webhook"))
        assertFalse(valid("https:///webhook"))
    }
}
