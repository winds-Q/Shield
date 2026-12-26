package org.windsandroidapp.project.ui.monitor

import org.junit.Assert.assertEquals
import org.junit.Test
import org.windsandroidapp.project.vpn.PacketCaptureService
import org.windsandroidapp.project.vpn.PacketParser

class MonitorFormattingTest {

    @Test
    fun formatsBytesHumanReadably() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("2.00 MB", formatBytes(2L * 1024L * 1024L))
    }

    @Test
    fun formatsDurationsHumanReadably() {
        assertEquals("< 1 ms", formatDuration(0))
        assertEquals("245 ms", formatDuration(245))
        assertEquals("1.50 s", formatDuration(1500))
        assertEquals("2m 5s", formatDuration(125_000))
    }

    @Test
    fun infersApplicationLayerProtocolsAccurately() {
        assertEquals("DNS", PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_UDP, 53))
        assertEquals("QUIC / HTTP3", PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_UDP, 443))
        assertEquals("HTTPS (TLS)", PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_TCP, 443))
        assertEquals("FCM Push", PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_TCP, 5228))
        assertEquals(
            "HTTPS (TLS)",
            PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_TCP, 8443, hasTlsSni = true)
        )
        assertEquals(
            "HTTP",
            PacketCaptureService.inferAppLayerProtocol(PacketParser.PROTO_TCP, 8080, hasHttpHost = true)
        )
    }
}
