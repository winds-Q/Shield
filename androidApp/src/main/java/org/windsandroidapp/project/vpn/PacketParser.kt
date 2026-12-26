package org.windsandroidapp.project.vpn

import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * Parses and constructs raw IPv4 / TCP / UDP packets for the local TUN VPN engine,
 * and extracts domains from DNS queries, DNS responses (A records), TLS SNI, and HTTP Host.
 */
object PacketParser {

    const val PROTO_TCP = 6
    const val PROTO_UDP = 17

    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10

    data class ParsedPacket(
        val sourceIp: String,
        val destIp: String,
        val sourceIpBytes: ByteArray,
        val destIpBytes: ByteArray,
        val protocol: Int,
        val sourcePort: Int,
        val destPort: Int,
        val data: ByteArray,
        val seqNum: Long = 0L,
        val ackNum: Long = 0L,
        val tcpFlags: Int = 0,
        val windowSize: Int = 65535
    ) {
        val isSyn: Boolean get() = (tcpFlags and TCP_SYN) != 0
        val isAck: Boolean get() = (tcpFlags and TCP_ACK) != 0
        val isFin: Boolean get() = (tcpFlags and TCP_FIN) != 0
        val isRst: Boolean get() = (tcpFlags and TCP_RST) != 0
        val isPsh: Boolean get() = (tcpFlags and TCP_PSH) != 0
    }

    data class DnsQuery(
        val transactionId: Int,
        val queryDomain: String?
    )

    data class DnsResponse(
        val transactionId: Int,
        val queryDomain: String?,
        val resolvedIpv4s: List<String>
    )

    /**
     * Parse a raw IPv4 packet from the TUN interface.
     * Returns null for non-IPv4, malformed, or unsupported protocol packets.
     */
    fun parsePacket(rawData: ByteArray, length: Int = rawData.size): ParsedPacket? {
        val effectiveLen = length.coerceAtMost(rawData.size)
        if (effectiveLen < 20) return null

        val buffer = ByteBuffer.wrap(rawData, 0, effectiveLen)
        val versionAndIhl = buffer.get(0).toInt() and 0xFF
        val version = versionAndIhl shr 4
        val ihl = versionAndIhl and 0x0F
        if (version != 4) return null

        val ipHeaderLen = ihl * 4
        val ipTotalLen = (buffer.getShort(2).toInt() and 0xFFFF).coerceAtMost(effectiveLen)
        if (ipHeaderLen < 20 || ipHeaderLen > ipTotalLen) return null

        val protocol = buffer.get(9).toInt() and 0xFF

        val srcIpBytes = ByteArray(4)
        val dstIpBytes = ByteArray(4)
        System.arraycopy(rawData, 12, srcIpBytes, 0, 4)
        System.arraycopy(rawData, 16, dstIpBytes, 0, 4)
        val sourceIp = formatIpv4(srcIpBytes)
        val destIp = formatIpv4(dstIpBytes)

        return when (protocol) {
            PROTO_TCP -> parseTcp(rawData, ipHeaderLen, ipTotalLen, sourceIp, destIp, srcIpBytes, dstIpBytes)
            PROTO_UDP -> parseUdp(rawData, ipHeaderLen, ipTotalLen, sourceIp, destIp, srcIpBytes, dstIpBytes)
            else -> null
        }
    }

    private fun parseTcp(
        rawData: ByteArray,
        ipHeaderLen: Int,
        ipTotalLen: Int,
        sourceIp: String,
        destIp: String,
        srcIpBytes: ByteArray,
        dstIpBytes: ByteArray
    ): ParsedPacket? {
        if (ipTotalLen - ipHeaderLen < 20) return null
        val buf = ByteBuffer.wrap(rawData, ipHeaderLen, ipTotalLen - ipHeaderLen)

        val sourcePort = buf.short.toInt() and 0xFFFF
        val destPort = buf.short.toInt() and 0xFFFF
        val seqNum = buf.int.toLong() and 0xFFFFFFFFL
        val ackNum = buf.int.toLong() and 0xFFFFFFFFL
        val dataOffsetAndFlags = buf.short.toInt() and 0xFFFF
        val tcpHeaderLen = (dataOffsetAndFlags shr 12) * 4
        val tcpFlags = dataOffsetAndFlags and 0x3F
        val windowSize = buf.short.toInt() and 0xFFFF

        if (tcpHeaderLen < 20 || ipHeaderLen + tcpHeaderLen > ipTotalLen) return null

        val payloadStart = ipHeaderLen + tcpHeaderLen
        val payloadLen = ipTotalLen - payloadStart
        val payload = if (payloadLen > 0) {
            rawData.copyOfRange(payloadStart, payloadStart + payloadLen)
        } else {
            ByteArray(0)
        }

        return ParsedPacket(
            sourceIp = sourceIp,
            destIp = destIp,
            sourceIpBytes = srcIpBytes,
            destIpBytes = dstIpBytes,
            protocol = PROTO_TCP,
            sourcePort = sourcePort,
            destPort = destPort,
            data = payload,
            seqNum = seqNum,
            ackNum = ackNum,
            tcpFlags = tcpFlags,
            windowSize = windowSize
        )
    }

    private fun parseUdp(
        rawData: ByteArray,
        ipHeaderLen: Int,
        ipTotalLen: Int,
        sourceIp: String,
        destIp: String,
        srcIpBytes: ByteArray,
        dstIpBytes: ByteArray
    ): ParsedPacket? {
        if (ipTotalLen - ipHeaderLen < 8) return null
        val buf = ByteBuffer.wrap(rawData, ipHeaderLen, ipTotalLen - ipHeaderLen)

        val sourcePort = buf.short.toInt() and 0xFFFF
        val destPort = buf.short.toInt() and 0xFFFF
        val udpLength = buf.short.toInt() and 0xFFFF
        buf.short // Skip 2-byte UDP checksum!

        val maxPayload = ipTotalLen - ipHeaderLen - 8
        val payloadLen = (udpLength - 8).coerceIn(0, maxPayload)
        val payloadStart = ipHeaderLen + 8
        val payload = if (payloadLen > 0) {
            rawData.copyOfRange(payloadStart, payloadStart + payloadLen)
        } else {
            ByteArray(0)
        }

        return ParsedPacket(
            sourceIp = sourceIp,
            destIp = destIp,
            sourceIpBytes = srcIpBytes,
            destIpBytes = dstIpBytes,
            protocol = PROTO_UDP,
            sourcePort = sourcePort,
            destPort = destPort,
            data = payload
        )
    }

    /**
     * Extract the queried domain name from a DNS query packet (QR = 0).
     */
    fun parseDnsQuery(data: ByteArray): DnsQuery? {
        if (data.size < 12) return null
        val buffer = ByteBuffer.wrap(data)
        val transactionId = buffer.short.toInt() and 0xFFFF
        val flags = buffer.short.toInt() and 0xFFFF

        val isQuery = (flags and 0x8000) == 0
        val opcode = (flags shr 11) and 0x0F
        if (!isQuery || opcode != 0) return null

        val qdCount = buffer.short.toInt() and 0xFFFF
        if (qdCount == 0) return null
        buffer.position(12)

        val domain = readDnsName(data, 12)?.first
        return DnsQuery(transactionId = transactionId, queryDomain = domain)
    }

    /**
     * Parse a DNS response packet (QR = 1) to extract resolved IPv4 addresses (TYPE A)
     * mapped back to the queried domain name.
     */
    fun parseDnsResponse(data: ByteArray): DnsResponse? {
        if (data.size < 12) return null
        val buffer = ByteBuffer.wrap(data)
        val transactionId = buffer.short.toInt() and 0xFFFF
        val flags = buffer.short.toInt() and 0xFFFF

        val isResponse = (flags and 0x8000) != 0
        val rcode = flags and 0x000F
        if (!isResponse || rcode != 0) return null

        val qdCount = buffer.short.toInt() and 0xFFFF
        val anCount = buffer.short.toInt() and 0xFFFF
        buffer.short // NSCOUNT
        buffer.short // ARCOUNT

        var offset = 12
        var queryDomain: String? = null

        for (i in 0 until qdCount) {
            val nameResult = readDnsName(data, offset) ?: return null
            if (i == 0) queryDomain = nameResult.first
            offset = nameResult.second + 4 // QTYPE(2) + QCLASS(2)
            if (offset > data.size) return null
        }

        val resolvedIps = mutableListOf<String>()
        for (i in 0 until anCount) {
            val nameResult = readDnsName(data, offset) ?: break
            offset = nameResult.second
            if (offset + 10 > data.size) break

            val type = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val clazz = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
            // TTL = 4 bytes at offset+4..offset+7
            val rdLength = ((data[offset + 8].toInt() and 0xFF) shl 8) or (data[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLength > data.size) break

            if (type == 1 && clazz == 1 && rdLength == 4) {
                val ipBytes = data.copyOfRange(offset, offset + 4)
                resolvedIps.add(formatIpv4(ipBytes))
            }
            offset += rdLength
        }

        return DnsResponse(transactionId, queryDomain, resolvedIps)
    }

    /**
     * Reads a DNS name with RFC 1035 compression pointer support and strict bounds/loop guards.
     * @return Pair(domainName, nextOffsetAfterNameInPacket) or null on malformed input.
     */
    private fun readDnsName(data: ByteArray, startOffset: Int): Pair<String?, Int>? {
        val labels = mutableListOf<String>()
        var offset = startOffset
        var nextOffset = -1
        var jumps = 0

        while (offset < data.size) {
            val len = data[offset].toInt() and 0xFF
            if (len == 0) {
                if (nextOffset == -1) nextOffset = offset + 1
                break
            }
            if ((len and 0xC0) == 0xC0) {
                if (offset + 1 >= data.size) return null
                if (nextOffset == -1) nextOffset = offset + 2
                val pointer = ((len and 0x3F) shl 8) or (data[offset + 1].toInt() and 0xFF)
                if (pointer >= data.size || ++jumps > 16) return null
                offset = pointer
                continue
            }
            if (len > 63 || offset + 1 + len > data.size) return null
            val label = String(data, offset + 1, len, Charsets.UTF_8)
            labels.add(label)
            offset += 1 + len
            if (labels.sumOf { it.length + 1 } > 255) return null
        }

        val finalNext = if (nextOffset != -1) nextOffset else offset
        val domain = if (labels.isEmpty()) null else labels.joinToString(".")
        return Pair(domain, finalNext)
    }

    /**
     * Extract Server Name Indication (SNI) hostname from a TLS ClientHello TCP payload.
     */
    fun extractTlsSni(payload: ByteArray): String? {
        // Minimum TLS record (5) + Handshake header (4) + version (2) + random (32) + sidLen (1)
        if (payload.size < 44) return null
        if ((payload[0].toInt() and 0xFF) != 0x16) return null // TLS Handshake record
        val recordMajor = payload[1].toInt() and 0xFF
        if (recordMajor != 0x03) return null

        val recordLength = ((payload[3].toInt() and 0xFF) shl 8) or (payload[4].toInt() and 0xFF)
        val recordEnd = (5 + recordLength).coerceAtMost(payload.size)
        if (recordEnd < 44) return null

        // Handshake message type: ClientHello (0x01)
        if ((payload[5].toInt() and 0xFF) != 0x01) return null

        var offset = 5 + 4 + 2 + 32 // Past handshake header(4) + client version(2) + random(32)
        if (offset >= recordEnd) return null

        // Session ID
        val sessionIdLen = payload[offset].toInt() and 0xFF
        offset += 1 + sessionIdLen
        if (offset + 2 > recordEnd) return null

        // Cipher Suites
        val cipherSuitesLen = ((payload[offset].toInt() and 0xFF) shl 8) or (payload[offset + 1].toInt() and 0xFF)
        offset += 2 + cipherSuitesLen
        if (offset + 1 > recordEnd) return null

        // Compression Methods
        val compMethodsLen = payload[offset].toInt() and 0xFF
        offset += 1 + compMethodsLen
        if (offset + 2 > recordEnd) return null

        // Extensions
        val extensionsLen = ((payload[offset].toInt() and 0xFF) shl 8) or (payload[offset + 1].toInt() and 0xFF)
        offset += 2
        val extensionsEnd = (offset + extensionsLen).coerceAtMost(recordEnd)

        while (offset + 4 <= extensionsEnd) {
            val extType = ((payload[offset].toInt() and 0xFF) shl 8) or (payload[offset + 1].toInt() and 0xFF)
            val extLen = ((payload[offset + 2].toInt() and 0xFF) shl 8) or (payload[offset + 3].toInt() and 0xFF)
            offset += 4
            if (offset + extLen > extensionsEnd) break

            if (extType == 0x0000 && extLen >= 5) { // server_name extension
                val listLen = ((payload[offset].toInt() and 0xFF) shl 8) or (payload[offset + 1].toInt() and 0xFF)
                var sniOffset = offset + 2
                val listEnd = (sniOffset + listLen).coerceAtMost(offset + extLen)
                while (sniOffset + 3 <= listEnd) {
                    val nameType = payload[sniOffset].toInt() and 0xFF
                    val nameLen = ((payload[sniOffset + 1].toInt() and 0xFF) shl 8) or
                        (payload[sniOffset + 2].toInt() and 0xFF)
                    sniOffset += 3
                    if (sniOffset + nameLen > listEnd) break
                    if (nameType == 0x00 && nameLen > 0) {
                        return String(payload, sniOffset, nameLen, Charsets.US_ASCII)
                    }
                    sniOffset += nameLen
                }
            }
            offset += extLen
        }
        return null
    }

    /**
     * Extract the Host header from a plaintext HTTP request (never extracts URL paths or body).
     */
    fun extractHttpHost(payload: ByteArray): String? {
        if (payload.size < 16) return null
        val text = String(payload, 0, payload.size.coerceAtMost(1024), Charsets.US_ASCII)
        val firstLineEnd = text.indexOf("\r\n")
        if (firstLineEnd <= 0) return null
        val firstLine = text.substring(0, firstLineEnd)
        val isHttp = firstLine.startsWith("GET ") ||
            firstLine.startsWith("POST ") ||
            firstLine.startsWith("PUT ") ||
            firstLine.startsWith("DELETE ") ||
            firstLine.startsWith("HEAD ") ||
            firstLine.startsWith("PATCH ") ||
            firstLine.startsWith("OPTIONS ") ||
            firstLine.startsWith("CONNECT ")
        if (!isHttp) return null

        val headerEnd = text.indexOf("\r\n\r\n").let { if (it > 0) it else text.length }
        val lines = text.substring(firstLineEnd + 2, headerEnd).split("\r\n")
        for (line in lines) {
            if (line.startsWith("Host:", ignoreCase = true)) {
                val hostVal = line.substring(5).trim()
                if (hostVal.isNotEmpty()) {
                    return hostVal.substringBefore(':')
                }
            }
        }
        return null
    }

    // ==================== Packet Construction for Route A Forwarding ====================

    /**
     * Builds an NXDOMAIN (RCODE=3) answer for a DNS [query] payload, echoing its transaction id and
     * question section, so a blocked app fails fast instead of waiting for a DNS timeout.
     */
    fun buildDnsNxdomainResponse(query: ByteArray): ByteArray? {
        if (query.size < 12) return null
        val qdCount = ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF)
        if (qdCount == 0) return null

        // Locate the end of the (first) question: name + QTYPE(2) + QCLASS(2)
        var offset = 12
        while (offset < query.size) {
            val len = query[offset].toInt() and 0xFF
            if (len == 0) { offset += 1; break }
            if ((len and 0xC0) == 0xC0) { offset += 2; break }
            offset += 1 + len
        }
        val questionEnd = offset + 4
        if (questionEnd > query.size) return null

        val resp = query.copyOf(questionEnd)
        val rd = query[2].toInt() and 0x01
        resp[2] = (0x80 or rd).toByte()          // QR=1, opcode=0, RD echoed
        resp[3] = 0x83.toByte()                  // RA=1, RCODE=3 (NXDOMAIN)
        resp[4] = 0; resp[5] = 1                 // QDCOUNT = 1
        resp[6] = 0; resp[7] = 0                 // ANCOUNT
        resp[8] = 0; resp[9] = 0                 // NSCOUNT
        resp[10] = 0; resp[11] = 0               // ARCOUNT
        return resp
    }

    fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val ipHeaderLen = 20
        val udpLen = 8 + payload.size
        val totalLen = ipHeaderLen + udpLen
        val packet = ByteArray(totalLen)
        val buf = ByteBuffer.wrap(packet)

        // IPv4 Header
        buf.put(0x45.toByte())                  // Version=4, IHL=5
        buf.put(0x00.toByte())                  // DSCP/ECN
        buf.putShort(totalLen.toShort())        // Total Length
        buf.putShort(0.toShort())               // Identification
        buf.putShort(0x4000.toShort())          // Don't Fragment
        buf.put(64.toByte())                    // TTL
        buf.put(PROTO_UDP.toByte())             // Protocol = UDP
        buf.putShort(0.toShort())               // Checksum placeholder
        buf.put(srcIp, 0, 4)
        buf.put(dstIp, 0, 4)

        val ipChecksum = computeChecksum(packet, 0, ipHeaderLen)
        packet[10] = ((ipChecksum shr 8) and 0xFF).toByte()
        packet[11] = (ipChecksum and 0xFF).toByte()

        // UDP Header
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0.toShort())               // UDP checksum placeholder
        buf.put(payload)

        val udpChecksum = computeTransportChecksum(srcIp, dstIp, PROTO_UDP, packet, ipHeaderLen, udpLen)
        val finalUdpChecksum = if (udpChecksum == 0) 0xFFFF else udpChecksum
        packet[ipHeaderLen + 6] = ((finalUdpChecksum shr 8) and 0xFF).toByte()
        packet[ipHeaderLen + 7] = (finalUdpChecksum and 0xFF).toByte()

        return packet
    }

    fun buildIpv4TcpPacket(
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        windowSize: Int = 65535,
        payload: ByteArray = ByteArray(0)
    ): ByteArray {
        val ipHeaderLen = 20
        val tcpHeaderLen = 20
        val tcpLen = tcpHeaderLen + payload.size
        val totalLen = ipHeaderLen + tcpLen
        val packet = ByteArray(totalLen)
        val buf = ByteBuffer.wrap(packet)

        // IPv4 Header
        buf.put(0x45.toByte())
        buf.put(0x00.toByte())
        buf.putShort(totalLen.toShort())
        buf.putShort(0.toShort())
        buf.putShort(0x4000.toShort())
        buf.put(64.toByte())
        buf.put(PROTO_TCP.toByte())
        buf.putShort(0.toShort())
        buf.put(srcIp, 0, 4)
        buf.put(dstIp, 0, 4)

        val ipChecksum = computeChecksum(packet, 0, ipHeaderLen)
        packet[10] = ((ipChecksum shr 8) and 0xFF).toByte()
        packet[11] = (ipChecksum and 0xFF).toByte()

        // TCP Header
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putInt(seqNum.toInt())
        buf.putInt(ackNum.toInt())
        val dataOffsetAndFlags = (5 shl 12) or (flags and 0x3F)
        buf.putShort(dataOffsetAndFlags.toShort())
        buf.putShort(windowSize.coerceIn(0, 65535).toShort())
        buf.putShort(0.toShort())               // TCP checksum placeholder
        buf.putShort(0.toShort())               // Urgent pointer
        if (payload.isNotEmpty()) {
            buf.put(payload)
        }

        val tcpChecksum = computeTransportChecksum(srcIp, dstIp, PROTO_TCP, packet, ipHeaderLen, tcpLen)
        packet[ipHeaderLen + 16] = ((tcpChecksum shr 8) and 0xFF).toByte()
        packet[ipHeaderLen + 17] = (tcpChecksum and 0xFF).toByte()

        return packet
    }

    internal fun computeChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8)
        }
        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    internal fun computeTransportChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        packet: ByteArray,
        transportOffset: Int,
        transportLen: Int
    ): Int {
        var sum = 0L
        // IPv4 pseudo-header
        sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        sum += protocol.toLong()
        sum += transportLen.toLong()

        var i = transportOffset
        val end = transportOffset + transportLen
        while (i + 1 < end) {
            val word = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += ((packet[i].toInt() and 0xFF) shl 8)
        }
        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun formatIpv4(bytes: ByteArray): String =
        "${bytes[0].toInt() and 0xFF}.${bytes[1].toInt() and 0xFF}." +
            "${bytes[2].toInt() and 0xFF}.${bytes[3].toInt() and 0xFF}"

    fun ipToBytes(ip: String): ByteArray = InetAddress.getByName(ip).address
}
