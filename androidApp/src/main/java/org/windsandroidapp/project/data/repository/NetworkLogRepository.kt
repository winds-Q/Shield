package org.windsandroidapp.project.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.NetworkLogEntity
import org.windsandroidapp.project.data.db.ShieldDatabase
import java.util.Calendar

class NetworkLogRepository(
    private val db: ShieldDatabase
) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getRecentLogs(limit: Int = 300): List<NetworkLogEntity> = db.getRecentLogs(limit)

    fun getLogsFiltered(
        packageName: String? = null,
        query: String? = null,
        sinceTimestamp: Long? = null,
        limit: Int = 300
    ): List<NetworkLogEntity> = db.getLogsFiltered(packageName, query, sinceTimestamp, limit)

    fun getLogsByPackage(packageName: String, limit: Int = 300): List<NetworkLogEntity> =
        db.getLogsByPackage(packageName, limit)

    fun searchLogs(query: String, limit: Int = 300): List<NetworkLogEntity> =
        db.searchLogs(query, limit)

    fun insertLog(log: NetworkLogEntity): Long {
        val id = db.insertLog(log)
        notifyChanged()
        return id
    }

    fun updateLogDetails(
        id: Long,
        domain: String? = null,
        domainSource: String? = null,
        appLayerProtocol: String? = null,
        bytesSent: Long? = null,
        bytesReceived: Long? = null,
        durationMs: Long? = null,
        status: String? = null,
        dnsResolvedIps: String? = null,
        blockReason: String? = null
    ) {
        db.updateLogDetails(
            id = id,
            domain = domain,
            domainSource = domainSource,
            appLayerProtocol = appLayerProtocol,
            bytesSent = bytesSent,
            bytesReceived = bytesReceived,
            durationMs = durationMs,
            status = status,
            dnsResolvedIps = dnsResolvedIps,
            blockReason = blockReason
        )
        notifyChanged()
    }

    fun getLogById(id: Long): NetworkLogEntity? = db.getLogById(id)

    fun insertLogs(logs: List<NetworkLogEntity>) {
        if (logs.isEmpty()) return
        db.insertLogs(logs)
        notifyChanged()
    }

    fun deleteOldLogs(beforeTimestamp: Long): Int {
        val count = db.deleteOldLogs(beforeTimestamp)
        if (count > 0) notifyChanged()
        return count
    }

    fun deleteAllLogs(): Int {
        val count = db.deleteAllLogs()
        if (count > 0) notifyChanged()
        return count
    }

    fun getLogCountSince(sinceTimestamp: Long): Int = db.getLogCountSince(sinceTimestamp)

    fun getTodayLogCount(): Int {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return db.getLogCountSince(cal.timeInMillis)
    }

    fun getDistinctApps(): List<Pair<String, String>> = db.getDistinctApps()

    fun getTotals(since: Long) = db.getTotals(since)
    fun getAppStats(since: Long) = db.getAppStats(since)
    fun getDomainStats(since: Long) = db.getDomainStats(since)
}
