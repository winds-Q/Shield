package org.windsandroidapp.project.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PacketParserTest {

    @Test
    fun buildsAndParsesIpv4UdpPacketWithoutChecksumOffsetBug() {
        val srcIp = byteArrayOf(10, 0, 0, 2)
        val dstIp = byteArrayOf(8, 8, 8, 8)
        val payload = "hello-udp-dns".toByteArray(Charsets.UTF_8)

        val raw = PacketParser.buildIpv4UdpPacket(srcIp, 54321, dstIp, 53, payload)
        val parsed = PacketParser.parsePacket(raw)

        assertNotNull(parsed)
        assertEquals("10.0.0.2", parsed!!.sourceIp)
        assertEquals("8.8.8.8", parsed.destIp)
        assertEquals(PacketParser.PROTO_UDP, parsed.protocol)
        assertEquals(54321, parsed.sourcePort)
        assertEquals(53, parsed.destPort)
        assertArrayEquals(payload, parsed.data)
    }

    @Test
    fun buildsAndParsesIpv4TcpPacketWithFlagsAndPayload() {
        val srcIp = byteArrayOf(10, 0, 0, 2)
        val dstIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)
        val payload = "GET / HTTP/1.1\r\nHost: example.com:80\r\n\r\n".toByteArray(Charsets.US_ASCII)

        val raw = PacketParser.buildIpv4TcpPacket(
            srcIp = srcIp,
            srcPort = 45678,
            dstIp = dstIp,
            dstPort = 80,
            seqNum = 1000L,
            ackNum = 2000L,
            flags = PacketParser.TCP_PSH or PacketParser.TCP_ACK,
            payload = payload
        )
        val parsed = PacketParser.parsePacket(raw)

        assertNotNull(parsed)
        assertEquals(PacketParser.PROTO_TCP, parsed!!.protocol)
        assertEquals(45678, parsed.sourcePort)
        assertEquals(80, parsed.destPort)
        assertEquals(1000L, parsed.seqNum)
        assertEquals(2000L, parsed.ackNum)
        assertTrue(parsed.isPsh)
        assertTrue(parsed.isAck)
        assertFalse(parsed.isSyn)
        assertArrayEquals(payload, parsed.data)
        assertEquals("example.com", PacketParser.extractHttpHost(parsed.data))
    }

    @Test
    fun parsesTcpPacketWithIpv4OptionsHeader() {
        // Build a normal 20-byte IP header TCP packet, then insert 4 bytes of IP options (IHL=6 -> 24 bytes)
        val srcIp = byteArrayOf(10, 0, 0, 2)
        val dstIp = byteArrayOf(1, 1, 1, 1)
        val payload = "OPT-TEST".toByteArray(Charsets.US_ASCII)
        val base = PacketParser.buildIpv4TcpPacket(
            srcIp, 12345, dstIp, 443, 10L, 20L, PacketParser.TCP_ACK, payload = payload
        )
        val ipHeader24 = ByteArray(24)
        System.arraycopy(base, 0, ipHeader24, 0, 20)
        ipHeader24[0] = 0x46.toByte() // Version=4, IHL=6 (24 bytes)
        val newTotalLen = base.size + 4
        ipHeader24[2] = ((newTotalLen shr 8) and 0xFF).toByte()
        ipHeader24[3] = (newTotalLen and 0xFF).toByte()
        val withOptions = ipHeader24 + base.copyOfRange(20, base.size)

        val parsed = PacketParser.parsePacket(withOptions)
        assertNotNull(parsed)
        assertArrayEquals(payload, parsed!!.data)
    }

    @Test
    fun parsesDnsQueryDomain() {
        val header = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00
        )
        val name = byteArrayOf(
            3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0, 0, 1, 0, 1
        )
        val result = PacketParser.parseDnsQuery(header + name)
        assertNotNull(result)
        assertEquals("www.example.com", result?.queryDomain)
    }

    @Test
    fun parsesDnsResponseARecordsWithCompressionPointer() {
        val out = ByteArrayOutputStream()
        // Header: ID=0xABCD, Flags=0x8180 (Response, NoError), QDCOUNT=1, ANCOUNT=2
        out.write(byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x81.toByte(), 0x80.toByte(), 0, 1, 0, 2, 0, 0, 0, 0))
        // Question: api.github.com (starts at offset 12)
        out.write(
            byteArrayOf(
                3, 'a'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(),
                6, 'g'.code.toByte(), 'i'.code.toByte(), 't'.code.toByte(), 'h'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(),
                3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                0, 0, 1, 0, 1
            )
        )
        // Answer 1: pointer 0xC00C, TYPE=A(1), CLASS=IN(1), TTL=60, RDLENGTH=4, IP=140.82.121.6
        out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 140.toByte(), 82, 121, 6))
        // Answer 2: pointer 0xC00C, TYPE=A(1), CLASS=IN(1), TTL=60, RDLENGTH=4, IP=140.82.121.7
        out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 140.toByte(), 82, 121, 7))

        val resp = PacketParser.parseDnsResponse(out.toByteArray())
        assertNotNull(resp)
        assertEquals("api.github.com", resp!!.queryDomain)
        assertEquals(listOf("140.82.121.6", "140.82.121.7"), resp.resolvedIpv4s)
    }

    @Test
    fun extractsTlsClientHelloSni() {
        val host = "secure.example.org".toByteArray(Charsets.US_ASCII)
        // Build minimal valid TLS 1.2 ClientHello with server_name extension (0x0000)
        val sniEntry = ByteArrayOutputStream().apply {
            write(0x00) // host_name
            write((host.size shr 8) and 0xFF)
            write(host.size and 0xFF)
            write(host)
        }.toByteArray()

        val sniExtData = ByteArrayOutputStream().apply {
            write((sniEntry.size shr 8) and 0xFF)
            write(sniEntry.size and 0xFF)
            write(sniEntry)
        }.toByteArray()

        val extensions = ByteArrayOutputStream().apply {
            write(0x00); write(0x00) // extension type: server_name
            write((sniExtData.size shr 8) and 0xFF)
            write(sniExtData.size and 0xFF)
            write(sniExtData)
        }.toByteArray()

        val clientHelloBody = ByteArrayOutputStream().apply {
            write(0x03); write(0x03) // TLS 1.2
            write(ByteArray(32))     // Random
            write(0x00)              // Session ID length = 0
            write(0x00); write(0x02); write(0x13); write(0x01) // Cipher suites
            write(0x01); write(0x00) // Compression methods
            write((extensions.size shr 8) and 0xFF)
            write(extensions.size and 0xFF)
            write(extensions)
        }.toByteArray()

        val handshake = ByteArrayOutputStream().apply {
            write(0x01) // ClientHello
            write((clientHelloBody.size shr 16) and 0xFF)
            write((clientHelloBody.size shr 8) and 0xFF)
            write(clientHelloBody.size and 0xFF)
            write(clientHelloBody)
        }.toByteArray()

        val record = ByteArrayOutputStream().apply {
            write(0x16) // Handshake
            write(0x03); write(0x01) // TLS 1.0 record layer
            write((handshake.size shr 8) and 0xFF)
            write(handshake.size and 0xFF)
            write(handshake)
        }.toByteArray()

        assertEquals("secure.example.org", PacketParser.extractTlsSni(record))
    }

    @Test
    fun safelyHandlesMalformedPackets() {
        assertNull(PacketParser.parsePacket(byteArrayOf(0x45, 0x00)))
        assertNull(PacketParser.parseDnsQuery(byteArrayOf(0x01, 0x02)))
        assertNull(PacketParser.parseDnsResponse(byteArrayOf(0x01, 0x02)))
        assertNull(PacketParser.extractTlsSni(byteArrayOf(0x16, 0x03, 0x01, 0x00, 0x10)))
    }
}
