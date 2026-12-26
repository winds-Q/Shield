package org.windsandroidapp.project.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.windsandroidapp.project.MainActivity
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.db.NetworkLogEntity
import org.windsandroidapp.project.data.repository.ConfigRepository
import org.windsandroidapp.project.data.repository.NetworkLogRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Route A Local VPN Service:
 *
 * - Creates an on-device TUN interface (no external VPN server).
 * - Excludes this app via addDisallowedApplication() to prevent routing loops.
 * - Forwards intercepted UDP and TCP traffic directly to its original destination using
 *   VpnService.protect() sockets so normal device internet connectivity is preserved.
 * - Captures detailed connection metadata (source/dest IP & port, UID, domain + source,
 *   application-layer protocol, DNS resolved IPs, bytes sent/received, duration, status)
 *   without ever recording request/response bodies or URL paths.
 */
class PacketCaptureService : VpnService() {

    private data class SessionKey(
        val srcIp: String,
        val srcPort: Int,
        val dstIp: String,
        val dstPort: Int,
        val protocol: Int
    )

    private class UdpSession(
        val key: SessionKey,
        val srcIpBytes: ByteArray,
        val dstIpBytes: ByteArray,
        val socket: DatagramSocket,
        val remoteAddr: InetAddress,
        val startedAtMs: Long = System.currentTimeMillis(),
        @Volatile var logId: Long = -1L,
        val bytesSent: AtomicLong = AtomicLong(0L),
        val bytesReceived: AtomicLong = AtomicLong(0L),
        @Volatile var resolvedIps: String? = null,
        @Volatile var lastActivityMs: Long = startedAtMs
    ) {
        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    private class TcpSession(
        val key: SessionKey,
        val srcIpBytes: ByteArray,
        val dstIpBytes: ByteArray,
        @Volatile var clientAck: Long,
        @Volatile var serverSeq: Long,
        val uid: Int,
        val appName: String,
        val packageName: String,
        val startedAtMs: Long = System.currentTimeMillis(),
        @Volatile var logId: Long = -1L,
        @Volatile var socket: Socket? = null,
        @Volatile var connected: Boolean = false,
        @Volatile var closed: Boolean = false,
        @Volatile var payloadInspected: Boolean = false,
        val bytesSent: AtomicLong = AtomicLong(0L),
        val bytesReceived: AtomicLong = AtomicLong(0L),
        @Volatile var lastActivityMs: Long = startedAtMs
    ) {
        val sendLock = Any()

        fun closeQuietly() {
            closed = true
            runCatching { socket?.close() }
            socket = null
        }
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var tunOut: FileOutputStream? = null
    private val tunWriteLock = Any()

    private var captureJob: Job? = null
    private var reaperJob: Job? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isRunning = AtomicBoolean(false)
    private val todayRequestCount = AtomicInteger(0)

    private lateinit var appResolver: AppResolver
    private var logRepository: NetworkLogRepository? = null
    private var configRepository: ConfigRepository? = null

    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val tcpSessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val random = SecureRandom()

    // Bounded LRU cache mapping resolved IPv4 -> domain name (max 2000 entries)
    private val dnsCache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
                return size > MAX_DNS_CACHE_SIZE
            }
        }
    )

    companion object {
        private const val TAG = "PacketCaptureService"
        const val ACTION_START = "org.windsandroidapp.project.START_CAPTURE"
        const val ACTION_STOP = "org.windsandroidapp.project.STOP_CAPTURE"
        const val CHANNEL_ID = "vpn_capture_channel"
        const val NOTIFICATION_ID = 1001
        const val VPN_ADDRESS = "10.0.0.2"
        const val VPN_NETMASK = 24
        private const val VPN_MTU = 1500
        private const val TCP_MSS = 1360
        private const val MAX_DNS_CACHE_SIZE = 2000
        private const val UDP_IDLE_TIMEOUT_MS = 30_000L
        private const val TCP_IDLE_TIMEOUT_MS = 120_000L

        private val _isActive = MutableStateFlow(false)
        val isActive: StateFlow<Boolean> = _isActive

        private val _captureCount = MutableStateFlow(0)
        val captureCount: StateFlow<Int> = _captureCount

        internal fun inferAppLayerProtocol(
            transportProtocol: Int,
            destPort: Int,
            hasTlsSni: Boolean = false,
            hasHttpHost: Boolean = false
        ): String {
            if (hasTlsSni) return "HTTPS (TLS)"
            if (hasHttpHost) return "HTTP"
            return when (transportProtocol) {
                PacketParser.PROTO_UDP -> when (destPort) {
                    53 -> "DNS"
                    443 -> "QUIC / HTTP3"
                    123 -> "NTP"
                    853 -> "DoQ (DNS/QUIC)"
                    else -> "UDP"
                }
                PacketParser.PROTO_TCP -> when (destPort) {
                    443 -> "HTTPS (TLS)"
                    80 -> "HTTP"
                    53 -> "DNS (TCP)"
                    853 -> "DoT (DNS/TLS)"
                    5228 -> "FCM Push"
                    22 -> "SSH"
                    else -> "TCP"
                }
                else -> "OTHER"
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        appResolver = AppResolver(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startCapture()
            ACTION_STOP -> stopCapture()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopCapture()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopCapture()
        super.onRevoke()
    }

    private fun startCapture() {
        if (!isRunning.compareAndSet(false, true)) return

        try {
            // Enter foreground immediately to guarantee compliance with Android's 5s FGS rule
            val initialNotification = buildNotification(todayRequestCount.get())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }

            val container = ShieldApp.from(this)
            logRepository = container.networkLogRepository
            configRepository = container.configRepository

            // Sync firewall rules from encrypted config into runtime matcher
            configRepository?.let { cfg ->
                NetworkRules.blockedPackages = cfg.getBlockedApps()
                NetworkRules.blockedDomains = cfg.getBlockedDomains()
                NetworkRules.blockTrackers = cfg.isBlockTrackers()
            }

            val retentionDays = configRepository?.getLogRetentionDays()
                ?: ConfigRepository.DEFAULT_LOG_RETENTION_DAYS
            logRepository?.deleteOldLogs(
                System.currentTimeMillis() - retentionDays.toLong() * 24L * 60L * 60L * 1000L
            )

            val initialTodayCount = logRepository?.getTodayLogCount() ?: 0
            todayRequestCount.set(initialTodayCount)
            _captureCount.value = initialTodayCount
            updateNotification(initialTodayCount)

            val builder = Builder()
                .setSession("Shield 网络监控")
                .setMtu(VPN_MTU)
                .setConfigureIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
                .addAddress(VPN_ADDRESS, VPN_NETMASK)
                .addRoute("0.0.0.0", 0)
                .setBlocking(true)

            // Prefer the active network's real IPv4 DNS servers so DNS works reliably on any network
            val systemIpv4Dns = getActiveIpv4DnsServers()
            if (systemIpv4Dns.isNotEmpty()) {
                systemIpv4Dns.forEach { dns -> runCatching { builder.addDnsServer(dns) } }
            } else {
                builder.addDnsServer("223.5.5.5")
                builder.addDnsServer("8.8.8.8")
            }

            runCatching { builder.addDisallowedApplication(packageName) }

            val pfd = builder.establish()
            if (pfd == null) {
                stopCapture()
                return
            }

            vpnInterface = pfd
            tunOut = FileOutputStream(pfd.fileDescriptor)
            _isActive.value = true

            captureJob = serviceScope.launch {
                captureLoop(pfd)
            }
            reaperJob = serviceScope.launch {
                reaperLoop()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            stopCapture()
        }
    }

    private fun stopCapture() {
        val wasRunning = isRunning.getAndSet(false)
        _isActive.value = false

        captureJob?.cancel()
        captureJob = null
        reaperJob?.cancel()
        reaperJob = null

        udpSessions.values.forEach { session ->
            persistUdpFinalStats(session, "COMPLETED")
            session.closeQuietly()
        }
        udpSessions.clear()

        tcpSessions.values.forEach { session ->
            persistTcpFinalStats(session, "COMPLETED")
            session.closeQuietly()
        }
        tcpSessions.clear()

        runCatching { vpnInterface?.close() }
        vpnInterface = null
        tunOut = null

        if (wasRunning) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun captureLoop(pfd: ParcelFileDescriptor) {
        val inputStream = FileInputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)

        try {
            while (isRunning.get()) {
                val length = inputStream.read(buffer)
                if (length < 0) break
                if (length == 0) continue

                val packet = PacketParser.parsePacket(buffer, length) ?: continue
                when (packet.protocol) {
                    PacketParser.PROTO_UDP -> handleOutboundUdp(packet)
                    PacketParser.PROTO_TCP -> handleOutboundTcp(packet)
                }
            }
        } catch (_: Exception) {
            // Expected when vpnInterface is closed on stopCapture()
        }
    }

    private suspend fun reaperLoop() {
        while (serviceScope.isActive && isRunning.get()) {
            delay(5_000L)
            val now = System.currentTimeMillis()
            udpSessions.entries.removeIf { (_, session) ->
                val expired = now - session.lastActivityMs > UDP_IDLE_TIMEOUT_MS
                if (expired) {
                    persistUdpFinalStats(session, if (session.bytesReceived.get() > 0) "COMPLETED" else "TIMEOUT")
                    session.closeQuietly()
                }
                expired
            }
            tcpSessions.entries.removeIf { (_, session) ->
                val expired = session.closed || (now - session.lastActivityMs > TCP_IDLE_TIMEOUT_MS)
                if (expired) {
                    persistTcpFinalStats(session, if (session.connected) "TIMEOUT" else "FAILED")
                    session.closeQuietly()
                }
                expired
            }
        }
    }

    // ==================== UDP Forwarding ====================

    private fun handleOutboundUdp(packet: PacketParser.ParsedPacket) {
        val key = SessionKey(
            packet.sourceIp, packet.sourcePort, packet.destIp, packet.destPort, PacketParser.PROTO_UDP
        )

        var session = udpSessions[key]
        if (session == null) {
            val uid = resolveUidForPacket(packet)
            val (packageName, appName) = appResolver.resolve(uid)
            val dnsQueryDomain = if (packet.destPort == 53) {
                PacketParser.parseDnsQuery(packet.data)?.queryDomain
            } else null
            val cachedDomain = dnsCache[packet.destIp]
            val domain = dnsQueryDomain ?: cachedDomain
            val domainSource = when {
                dnsQueryDomain != null -> "DNS_QUERY"
                cachedDomain != null -> "DNS_CACHE"
                else -> "NONE"
            }
            val protocolLabel = if (packet.destPort == 53) "DNS" else "UDP"
            val appProto = inferAppLayerProtocol(PacketParser.PROTO_UDP, packet.destPort)

            // Enforce firewall rules before opening an outbound socket
            val blockReason = NetworkRules.blockReason(packageName, domain)
            if (blockReason != null) {
                recordNewLog(
                    NetworkLogEntity(
                        timestamp = System.currentTimeMillis(),
                        domain = domain,
                        ipAddress = packet.destIp,
                        port = packet.destPort,
                        protocol = protocolLabel,
                        appName = appName,
                        packageName = packageName,
                        direction = "OUTBOUND",
                        sourceIp = packet.sourceIp,
                        sourcePort = packet.sourcePort,
                        uid = uid,
                        domainSource = domainSource,
                        appLayerProtocol = appProto,
                        bytesSent = packet.data.size.toLong(),
                        status = "BLOCKED",
                        blockReason = blockReason.code
                    )
                )
                if (packet.destPort == 53) {
                    PacketParser.buildDnsNxdomainResponse(packet.data)?.let { nx ->
                        writeToTun(
                            PacketParser.buildIpv4UdpPacket(
                                srcIp = packet.destIpBytes,
                                srcPort = packet.destPort,
                                dstIp = packet.sourceIpBytes,
                                dstPort = packet.sourcePort,
                                payload = nx
                            )
                        )
                    }
                }
                return
            }

            val socket = try {
                DatagramSocket().also {
                    if (!protect(it)) {
                        it.close()
                        return
                    }
                    it.soTimeout = UDP_IDLE_TIMEOUT_MS.toInt()
                }
            } catch (_: Exception) {
                return
            }

            val remoteAddr = try {
                InetAddress.getByAddress(packet.destIpBytes)
            } catch (_: Exception) {
                socket.close()
                return
            }

            session = UdpSession(
                key = key,
                srcIpBytes = packet.sourceIpBytes,
                dstIpBytes = packet.destIpBytes,
                socket = socket,
                remoteAddr = remoteAddr
            )
            val existing = udpSessions.putIfAbsent(key, session)
            if (existing != null) {
                session.closeQuietly()
                session = existing
            } else {
                val entity = NetworkLogEntity(
                    timestamp = session.startedAtMs,
                    domain = domain,
                    ipAddress = packet.destIp,
                    port = packet.destPort,
                    protocol = protocolLabel,
                    appName = appName,
                    packageName = packageName,
                    direction = "OUTBOUND",
                    sourceIp = packet.sourceIp,
                    sourcePort = packet.sourcePort,
                    uid = uid,
                    domainSource = domainSource,
                    appLayerProtocol = appProto,
                    bytesSent = packet.data.size.toLong(),
                    bytesReceived = 0L,
                    durationMs = 0L,
                    status = "ACTIVE"
                )
                session.bytesSent.addAndGet(packet.data.size.toLong())
                val insertedId = recordNewLog(entity)
                session.logId = insertedId

                startUdpReader(session)
                if (packet.data.isNotEmpty()) {
                    val datagram = DatagramPacket(packet.data, packet.data.size, session.remoteAddr, packet.destPort)
                    runCatching { session.socket.send(datagram) }
                }
                return
            }
        }

        session.lastActivityMs = System.currentTimeMillis()
        if (packet.data.isNotEmpty()) {
            session.bytesSent.addAndGet(packet.data.size.toLong())
            val datagram = DatagramPacket(packet.data, packet.data.size, session.remoteAddr, packet.destPort)
            runCatching { session.socket.send(datagram) }
        }
    }

    private fun startUdpReader(session: UdpSession) {
        serviceScope.launch {
            val recvBuf = ByteArray(4096)
            val dp = DatagramPacket(recvBuf, recvBuf.size)
            var finalStatus = "COMPLETED"
            try {
                while (isRunning.get() && !session.socket.isClosed) {
                    session.socket.receive(dp)
                    val now = System.currentTimeMillis()
                    session.lastActivityMs = now
                    val payload = dp.data.copyOf(dp.length)
                    session.bytesReceived.addAndGet(payload.size.toLong())

                    // Parse DNS response A records & attach resolved IPs to the log entry
                    if (session.key.dstPort == 53) {
                        val dnsResp = PacketParser.parseDnsResponse(payload)
                        val queryDomain = dnsResp?.queryDomain
                        if (queryDomain != null && dnsResp.resolvedIpv4s.isNotEmpty()) {
                            dnsResp.resolvedIpv4s.forEach { resolvedIp ->
                                dnsCache[resolvedIp] = queryDomain
                            }
                            session.resolvedIps = dnsResp.resolvedIpv4s.joinToString(", ")
                            runCatching {
                                logRepository?.updateLogDetails(
                                    id = session.logId,
                                    bytesSent = session.bytesSent.get(),
                                    bytesReceived = session.bytesReceived.get(),
                                    durationMs = (now - session.startedAtMs).coerceAtLeast(1L),
                                    status = "COMPLETED",
                                    dnsResolvedIps = session.resolvedIps
                                )
                            }
                        }
                    }

                    val responsePacket = PacketParser.buildIpv4UdpPacket(
                        srcIp = session.dstIpBytes,
                        srcPort = session.key.dstPort,
                        dstIp = session.srcIpBytes,
                        dstPort = session.key.srcPort,
                        payload = payload
                    )
                    writeToTun(responsePacket)
                }
            } catch (_: SocketTimeoutException) {
                finalStatus = if (session.bytesReceived.get() > 0) "COMPLETED" else "TIMEOUT"
            } catch (_: Exception) {
                finalStatus = if (session.bytesReceived.get() > 0) "COMPLETED" else "FAILED"
            } finally {
                persistUdpFinalStats(session, finalStatus)
                udpSessions.remove(session.key, session)
                session.closeQuietly()
            }
        }
    }

    private fun persistUdpFinalStats(session: UdpSession, status: String) {
        if (session.logId <= 0L) return
        val duration = (session.lastActivityMs - session.startedAtMs).coerceAtLeast(0L)
        runCatching {
            logRepository?.updateLogDetails(
                id = session.logId,
                bytesSent = session.bytesSent.get(),
                bytesReceived = session.bytesReceived.get(),
                durationMs = duration,
                status = status,
                dnsResolvedIps = session.resolvedIps
            )
        }
    }

    // ==================== TCP Forwarding ====================

    private fun handleOutboundTcp(packet: PacketParser.ParsedPacket) {
        val key = SessionKey(
            packet.sourceIp, packet.sourcePort, packet.destIp, packet.destPort, PacketParser.PROTO_TCP
        )

        if (packet.isRst) {
            tcpSessions.remove(key)?.let {
                persistTcpFinalStats(it, "RESET")
                it.closeQuietly()
            }
            return
        }

        // New TCP connection (SYN without ACK)
        if (packet.isSyn && !packet.isAck) {
            tcpSessions.remove(key)?.let {
                persistTcpFinalStats(it, "RESET")
                it.closeQuietly()
            }

            val uid = resolveUidForPacket(packet)
            val (packageName, appName) = appResolver.resolve(uid)
            val cachedDomain = dnsCache[packet.destIp]

            // Enforce firewall rules at TCP SYN (fast RST+ACK rejection)
            val blockReason = NetworkRules.blockReason(packageName, cachedDomain)
            if (blockReason != null) {
                recordNewLog(
                    NetworkLogEntity(
                        timestamp = System.currentTimeMillis(),
                        domain = cachedDomain,
                        ipAddress = packet.destIp,
                        port = packet.destPort,
                        protocol = "TCP",
                        appName = appName,
                        packageName = packageName,
                        direction = "OUTBOUND",
                        sourceIp = packet.sourceIp,
                        sourcePort = packet.sourcePort,
                        uid = uid,
                        domainSource = if (cachedDomain != null) "DNS_CACHE" else "NONE",
                        appLayerProtocol = inferAppLayerProtocol(PacketParser.PROTO_TCP, packet.destPort),
                        status = "BLOCKED",
                        blockReason = blockReason.code
                    )
                )
                val rst = PacketParser.buildIpv4TcpPacket(
                    srcIp = packet.destIpBytes,
                    srcPort = packet.destPort,
                    dstIp = packet.sourceIpBytes,
                    dstPort = packet.sourcePort,
                    seqNum = 0L,
                    ackNum = (packet.seqNum + 1L) and 0xFFFFFFFFL,
                    flags = PacketParser.TCP_RST or PacketParser.TCP_ACK
                )
                writeToTun(rst)
                return
            }

            val initialServerSeq = (random.nextInt() and 0x7FFFFFFF).toLong()
            val session = TcpSession(
                key = key,
                srcIpBytes = packet.sourceIpBytes,
                dstIpBytes = packet.destIpBytes,
                clientAck = (packet.seqNum + 1L) and 0xFFFFFFFFL,
                serverSeq = initialServerSeq,
                uid = uid,
                appName = appName,
                packageName = packageName
            )
            tcpSessions[key] = session

            val initialLog = NetworkLogEntity(
                timestamp = session.startedAtMs,
                domain = cachedDomain,
                ipAddress = packet.destIp,
                port = packet.destPort,
                protocol = "TCP",
                appName = appName,
                packageName = packageName,
                direction = "OUTBOUND",
                sourceIp = packet.sourceIp,
                sourcePort = packet.sourcePort,
                uid = uid,
                domainSource = if (cachedDomain != null) "DNS_CACHE" else "NONE",
                appLayerProtocol = inferAppLayerProtocol(PacketParser.PROTO_TCP, packet.destPort),
                bytesSent = 0L,
                bytesReceived = 0L,
                durationMs = 0L,
                status = "ACTIVE"
            )
            session.logId = recordNewLog(initialLog)

            serviceScope.launch {
                connectTcpSession(session)
            }
            return
        }

        val session = tcpSessions[key] ?: run {
            if (!packet.isRst) {
                val rst = PacketParser.buildIpv4TcpPacket(
                    srcIp = packet.destIpBytes,
                    srcPort = packet.destPort,
                    dstIp = packet.sourceIpBytes,
                    dstPort = packet.sourcePort,
                    seqNum = packet.ackNum,
                    ackNum = (packet.seqNum + packet.data.size.coerceAtLeast(1)) and 0xFFFFFFFFL,
                    flags = PacketParser.TCP_RST or PacketParser.TCP_ACK
                )
                writeToTun(rst)
            }
            return
        }

        session.lastActivityMs = System.currentTimeMillis()

        if (packet.data.isNotEmpty()) {
            val expectedSeq = session.clientAck
            val payload = packet.data
            if (packet.seqNum == expectedSeq) {
                session.bytesSent.addAndGet(payload.size.toLong())

                if (!session.payloadInspected) {
                    session.payloadInspected = true
                    val tlsSni = PacketParser.extractTlsSni(payload)
                    val httpHost = if (tlsSni == null) PacketParser.extractHttpHost(payload) else null
                    val extractedDomain = tlsSni ?: httpHost
                    if (extractedDomain != null) {
                        dnsCache[packet.destIp] = extractedDomain
                        val domainSrc = if (tlsSni != null) "TLS_SNI" else "HTTP_HOST"
                        val appProto = inferAppLayerProtocol(
                            PacketParser.PROTO_TCP,
                            packet.destPort,
                            hasTlsSni = tlsSni != null,
                            hasHttpHost = httpHost != null
                        )
                        val logId = session.logId
                        val sniBlockReason = NetworkRules.domainBlockReason(extractedDomain)
                        if (sniBlockReason != null) {
                            serviceScope.launch {
                                runCatching {
                                    logRepository?.updateLogDetails(
                                        id = logId,
                                        domain = extractedDomain,
                                        domainSource = domainSrc,
                                        appLayerProtocol = appProto,
                                        status = "BLOCKED",
                                        blockReason = sniBlockReason.code
                                    )
                                }
                            }
                            abortTcpSession(session, "BLOCKED")
                            return
                        }
                        serviceScope.launch {
                            runCatching {
                                logRepository?.updateLogDetails(
                                    id = logId,
                                    domain = extractedDomain,
                                    domainSource = domainSrc,
                                    appLayerProtocol = appProto,
                                    bytesSent = session.bytesSent.get()
                                )
                            }
                        }
                    }
                }

                session.clientAck = (expectedSeq + payload.size) and 0xFFFFFFFFL
                sendTcpControl(session, PacketParser.TCP_ACK)

                val remoteSocket = session.socket
                if (remoteSocket != null && !remoteSocket.isClosed) {
                    try {
                        remoteSocket.getOutputStream().write(payload)
                        remoteSocket.getOutputStream().flush()
                    } catch (_: Exception) {
                        abortTcpSession(session, "FAILED")
                        return
                    }
                }
            } else {
                sendTcpControl(session, PacketParser.TCP_ACK)
            }
        }

        if (packet.isFin) {
            session.clientAck = (session.clientAck + 1L) and 0xFFFFFFFFL
            sendTcpControl(session, PacketParser.TCP_ACK)
            runCatching { session.socket?.shutdownOutput() }
            if (session.closed) {
                persistTcpFinalStats(session, "COMPLETED")
                tcpSessions.remove(key, session)
                session.closeQuietly()
            }
        }
    }

    private fun connectTcpSession(session: TcpSession) {
        val socket = Socket()
        var finalStatus = "COMPLETED"
        try {
            // bind(null) allocates the native OS fd immediately so VpnService.protect(socket)
            // succeeds, while keeping PlainSocketImpl full-duplex (zero read/write blockingLock contention).
            socket.bind(null)
            if (!protect(socket)) {
                Log.w(TAG, "protect(tcp) returned false for ${session.key.dstIp}:${session.key.dstPort}")
                runCatching { socket.close() }
                finalStatus = "FAILED"
                abortTcpSession(session, finalStatus)
                return
            }
            val remoteAddr = InetAddress.getByAddress(session.dstIpBytes)
            socket.connect(InetSocketAddress(remoteAddr, session.key.dstPort), 10_000)
            socket.soTimeout = TCP_IDLE_TIMEOUT_MS.toInt()
            socket.tcpNoDelay = true

            if (session.closed || !isRunning.get()) {
                runCatching { socket.close() }
                return
            }

            session.socket = socket
            session.connected = true

            synchronized(session.sendLock) {
                val synAck = PacketParser.buildIpv4TcpPacket(
                    srcIp = session.dstIpBytes,
                    srcPort = session.key.dstPort,
                    dstIp = session.srcIpBytes,
                    dstPort = session.key.srcPort,
                    seqNum = session.serverSeq,
                    ackNum = session.clientAck,
                    flags = PacketParser.TCP_SYN or PacketParser.TCP_ACK
                )
                session.serverSeq = (session.serverSeq + 1L) and 0xFFFFFFFFL
                writeToTun(synAck)
            }

            val input = socket.getInputStream()
            val buf = ByteArray(TCP_MSS)
            while (isRunning.get() && !session.closed && !socket.isClosed) {
                val read = input.read(buf)
                if (read < 0) break
                if (read == 0) continue

                session.lastActivityMs = System.currentTimeMillis()
                session.bytesReceived.addAndGet(read.toLong())
                val chunk = buf.copyOf(read)
                synchronized(session.sendLock) {
                    val dataPkt = PacketParser.buildIpv4TcpPacket(
                        srcIp = session.dstIpBytes,
                        srcPort = session.key.dstPort,
                        dstIp = session.srcIpBytes,
                        dstPort = session.key.srcPort,
                        seqNum = session.serverSeq,
                        ackNum = session.clientAck,
                        flags = PacketParser.TCP_PSH or PacketParser.TCP_ACK,
                        payload = chunk
                    )
                    session.serverSeq = (session.serverSeq + read) and 0xFFFFFFFFL
                    writeToTun(dataPkt)
                }
            }

            if (!session.closed && isRunning.get()) {
                synchronized(session.sendLock) {
                    val finAck = PacketParser.buildIpv4TcpPacket(
                        srcIp = session.dstIpBytes,
                        srcPort = session.key.dstPort,
                        dstIp = session.srcIpBytes,
                        dstPort = session.key.srcPort,
                        seqNum = session.serverSeq,
                        ackNum = session.clientAck,
                        flags = PacketParser.TCP_FIN or PacketParser.TCP_ACK
                    )
                    session.serverSeq = (session.serverSeq + 1L) and 0xFFFFFFFFL
                    writeToTun(finAck)
                }
            }
        } catch (_: SocketTimeoutException) {
            finalStatus = if (session.bytesReceived.get() > 0L) "COMPLETED" else "TIMEOUT"
            abortTcpSession(session, finalStatus)
        } catch (e: Exception) {
            Log.w(TAG, "TCP session error ${session.key.dstIp}:${session.key.dstPort}: ${e.javaClass.simpleName}: ${e.message}")
            finalStatus = if (session.connected) "RESET" else "FAILED"
            abortTcpSession(session, finalStatus)
        } finally {
            persistTcpFinalStats(session, finalStatus)
            tcpSessions.remove(session.key, session)
            runCatching { socket.close() }
            session.closeQuietly()
        }
    }

    private fun getActiveIpv4DnsServers(): List<Inet4Address> {
        return runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return emptyList()
            val active = cm.activeNetwork ?: return emptyList()
            val linkProps = cm.getLinkProperties(active) ?: return emptyList()
            linkProps.dnsServers.filterIsInstance<Inet4Address>()
        }.getOrDefault(emptyList())
    }

    private fun persistTcpFinalStats(session: TcpSession, status: String) {
        if (session.logId <= 0L) return
        val duration = (System.currentTimeMillis() - session.startedAtMs).coerceAtLeast(0L)
        runCatching {
            logRepository?.updateLogDetails(
                id = session.logId,
                bytesSent = session.bytesSent.get(),
                bytesReceived = session.bytesReceived.get(),
                durationMs = duration,
                status = status
            )
        }
    }

    private fun sendTcpControl(session: TcpSession, flags: Int) {
        synchronized(session.sendLock) {
            val pkt = PacketParser.buildIpv4TcpPacket(
                srcIp = session.dstIpBytes,
                srcPort = session.key.dstPort,
                dstIp = session.srcIpBytes,
                dstPort = session.key.srcPort,
                seqNum = session.serverSeq,
                ackNum = session.clientAck,
                flags = flags
            )
            writeToTun(pkt)
        }
    }

    private fun abortTcpSession(session: TcpSession, status: String) {
        if (!session.closed) {
            sendTcpControl(session, PacketParser.TCP_RST or PacketParser.TCP_ACK)
        }
        persistTcpFinalStats(session, status)
        tcpSessions.remove(session.key, session)
        session.closeQuietly()
    }

    private fun writeToTun(packet: ByteArray) {
        val out = tunOut ?: return
        synchronized(tunWriteLock) {
            runCatching { out.write(packet) }
        }
    }

    // ==================== UID Resolution ====================

    private fun resolveUidForPacket(packet: PacketParser.ParsedPacket): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val proto = if (packet.protocol == PacketParser.PROTO_TCP) {
                    OsConstants.IPPROTO_TCP
                } else {
                    OsConstants.IPPROTO_UDP
                }
                val uid = runCatching {
                    val local = InetSocketAddress(InetAddress.getByAddress(packet.sourceIpBytes), packet.sourcePort)
                    val remote = InetSocketAddress(InetAddress.getByAddress(packet.destIpBytes), packet.destPort)
                    cm.getConnectionOwnerUid(proto, local, remote)
                }.getOrDefault(android.os.Process.INVALID_UID)
                return if (uid != android.os.Process.INVALID_UID && uid >= 0) uid else -1
            }
            return -1
        }
        return resolveUidFromProcNet(packet)
    }

    private fun resolveUidFromProcNet(packet: PacketParser.ParsedPacket): Int {
        val table = if (packet.protocol == PacketParser.PROTO_TCP) "/proc/net/tcp" else "/proc/net/udp"
        val localAddress = packet.sourceIpBytes.reversed().joinToString("") { "%02X".format(it) }
        val localPort = packet.sourcePort.toString(16).uppercase().padStart(4, '0')
        return runCatching {
            File(table).useLines { lines ->
                lines.drop(1).mapNotNull { line ->
                    val fields = line.trim().split(Regex("\\s+"))
                    if (fields.size < 8) return@mapNotNull null
                    val local = fields[1]
                    if (local.substringBefore(':').equals(localAddress, true) &&
                        local.substringAfter(':').equals(localPort, true)
                    ) fields[7].toIntOrNull() else null
                }.firstOrNull()
            } ?: -1
        }.getOrDefault(-1)
    }

    // ==================== Logging & Notifications ====================

    private fun recordNewLog(log: NetworkLogEntity): Long {
        val id = runCatching { logRepository?.insertLog(log) ?: -1L }.getOrDefault(-1L)
        val count = todayRequestCount.incrementAndGet()
        _captureCount.value = count
        if (count == 1 || count % 5 == 0) {
            updateNotification(count)
        }
        return id
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "网络监控",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shield 正在本地监控网络请求"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(todayCount: Int): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Shield 网络监控运行中")
            .setContentText("今日已记录 $todayCount 个请求（纯本地转发）")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateNotification(todayCount: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(todayCount))
    }
}
