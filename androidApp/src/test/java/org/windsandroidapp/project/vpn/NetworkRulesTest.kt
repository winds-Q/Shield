package org.windsandroidapp.project.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkRulesTest {

    @Test
    fun trackerListMatchesExactAndSubdomains() {
        assertEquals("广告", TrackerList.categoryOf("doubleclick.net"))
        assertEquals("广告", TrackerList.categoryOf("ad.doubleclick.net."))
        assertEquals("统计分析", TrackerList.categoryOf("sub.umeng.com"))
        assertNull(TrackerList.categoryOf("example.com"))
    }

    @Test
    fun networkRulesEnforcePrecedenceAndSubdomainMatching() {
        try {
            NetworkRules.blockedPackages = setOf("com.example.blocked")
            NetworkRules.blockedDomains = setOf("ads.test.com")
            NetworkRules.blockTrackers = true

            assertEquals(BlockReason.APP, NetworkRules.blockReason("com.example.blocked", "example.com"))
            assertEquals(BlockReason.DOMAIN, NetworkRules.blockReason("com.example.ok", "sub.ads.test.com"))
            assertEquals(BlockReason.TRACKER, NetworkRules.blockReason("com.example.ok", "metrics.umeng.com"))
            assertNull(NetworkRules.blockReason("com.example.ok", "www.wikipedia.org"))

            NetworkRules.blockTrackers = false
            assertNull(NetworkRules.blockReason("com.example.ok", "metrics.umeng.com"))
        } finally {
            NetworkRules.blockedPackages = emptySet()
            NetworkRules.blockedDomains = emptySet()
            NetworkRules.blockTrackers = false
        }
    }

    @Test
    fun buildsValidDnsNxdomainResponseFromQuery() {
        val header = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00
        )
        val qname = byteArrayOf(
            3, 'a'.code.toByte(), 'd'.code.toByte(), 's'.code.toByte(),
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0, 0, 1, 0, 1
        )
        val resp = PacketParser.buildDnsNxdomainResponse(header + qname)
        assertNotNull(resp)
        assertEquals(0x12.toByte(), resp!![0])
        assertEquals(0x34.toByte(), resp[1])
        // QR=1 (0x80) and RCODE=3 (NXDOMAIN)
        assertEquals(0x80, resp[2].toInt() and 0x80)
        assertEquals(3, resp[3].toInt() and 0x0F)
    }
}
