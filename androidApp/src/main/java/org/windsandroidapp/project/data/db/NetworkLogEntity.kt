package org.windsandroidapp.project.data.db

data class NetworkLogEntity(
    val id: Long = 0,
    val timestamp: Long,
    val domain: String? = null,
    val ipAddress: String? = null,
    val port: Int = 0,
    val protocol: String = "",
    val appName: String = "",
    val packageName: String = "",
    val direction: String = "OUTBOUND",
    val sourceIp: String = "",
    val sourcePort: Int = 0,
    val uid: Int = -1,
    val domainSource: String = "",
    val appLayerProtocol: String = "",
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val durationMs: Long = 0L,
    val status: String = "ACTIVE",
    val dnsResolvedIps: String? = null,
    val blockReason: String = ""
)
