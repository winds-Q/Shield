package org.windsandroidapp.project.ui.monitor

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.db.AppTrafficStat
import org.windsandroidapp.project.data.db.DomainStat
import org.windsandroidapp.project.data.db.NetworkLogEntity
import org.windsandroidapp.project.data.db.TrafficTotals
import org.windsandroidapp.project.vpn.BlockReason
import org.windsandroidapp.project.vpn.NetworkRules
import org.windsandroidapp.project.vpn.PacketCaptureService
import org.windsandroidapp.project.vpn.TrackerList
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class LogTimeRange(val label: String) {
    ALL("全部"),
    LAST_HOUR("近 1 小时"),
    TODAY("今天"),
    LAST_7_DAYS("近 7 天")
}

enum class MonitorTab(val label: String) {
    LOGS("实时日志"),
    RULES("防火墙规则"),
    STATS("流量统计")
}

data class ManageableApp(
    val packageName: String,
    val appName: String,
    val isBlocked: Boolean
)

class MonitorViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ShieldApp.from(application)
    private val repository = container.networkLogRepository
    private val configRepository = container.configRepository

    val isCaptureActive = PacketCaptureService.isActive
    val captureCount = PacketCaptureService.captureCount

    private val _selectedTab = MutableStateFlow(MonitorTab.LOGS)
    val selectedTab: StateFlow<MonitorTab> = _selectedTab.asStateFlow()

    private val _selectedApp = MutableStateFlow<String?>(null)
    val selectedApp: StateFlow<String?> = _selectedApp.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _timeRange = MutableStateFlow(LogTimeRange.ALL)
    val timeRange: StateFlow<LogTimeRange> = _timeRange.asStateFlow()

    private val _logs = MutableStateFlow<List<NetworkLogEntity>>(emptyList())
    val logs: StateFlow<List<NetworkLogEntity>> = _logs.asStateFlow()

    private val _distinctApps = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val distinctApps: StateFlow<List<Pair<String, String>>> = _distinctApps.asStateFlow()

    private val _todayCount = MutableStateFlow(0)
    val todayCount: StateFlow<Int> = _todayCount.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    // Firewall rules state
    private val _blockedApps = MutableStateFlow<Set<String>>(emptySet())
    val blockedApps: StateFlow<Set<String>> = _blockedApps.asStateFlow()

    private val _blockedDomains = MutableStateFlow<Set<String>>(emptySet())
    val blockedDomains: StateFlow<Set<String>> = _blockedDomains.asStateFlow()

    private val _blockTrackers = MutableStateFlow(false)
    val blockTrackers: StateFlow<Boolean> = _blockTrackers.asStateFlow()

    private val _manageableApps = MutableStateFlow<List<ManageableApp>>(emptyList())
    val manageableApps: StateFlow<List<ManageableApp>> = _manageableApps.asStateFlow()

    // Statistics state
    private val _statsRange = MutableStateFlow(LogTimeRange.TODAY)
    val statsRange: StateFlow<LogTimeRange> = _statsRange.asStateFlow()

    private val _totals = MutableStateFlow(TrafficTotals(0, 0, 0L, 0L, 0))
    val totals: StateFlow<TrafficTotals> = _totals.asStateFlow()

    private val _appStats = MutableStateFlow<List<AppTrafficStat>>(emptyList())
    val appStats: StateFlow<List<AppTrafficStat>> = _appStats.asStateFlow()

    private val _domainStats = MutableStateFlow<List<DomainStat>>(emptyList())
    val domainStats: StateFlow<List<DomainStat>> = _domainStats.asStateFlow()

    init {
        loadRules()
        viewModelScope.launch {
            repository.version.collect {
                refresh()
            }
        }
    }

    fun selectTab(tab: MonitorTab) {
        _selectedTab.value = tab
        if (tab == MonitorTab.RULES) loadManageableApps()
        if (tab == MonitorTab.STATS) refreshStats()
    }

    private fun loadRules() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = configRepository.getBlockedApps()
            val domains = configRepository.getBlockedDomains()
            val trackers = configRepository.isBlockTrackers()
            _blockedApps.value = apps
            _blockedDomains.value = domains
            _blockTrackers.value = trackers
            NetworkRules.blockedPackages = apps
            NetworkRules.blockedDomains = domains
            NetworkRules.blockTrackers = trackers
            loadManageableAppsInternal(apps)
        }
    }

    fun loadManageableApps() {
        viewModelScope.launch(Dispatchers.IO) {
            loadManageableAppsInternal(_blockedApps.value)
        }
    }

    private fun loadManageableAppsInternal(blocked: Set<String>) {
        val app = getApplication<Application>()
        val pm = app.packageManager
        val selfPkg = app.packageName
        val map = LinkedHashMap<String, String>()

        // Include apps already seen in network logs
        repository.getDistinctApps().forEach { (pkg, name) ->
            if (pkg.isNotBlank() && pkg != selfPkg) map[pkg] = name
        }
        // Include installed user apps (non-system or updated system apps)
        runCatching {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0).forEach { info ->
                val isUserApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                if (isUserApp && info.packageName != selfPkg && info.packageName !in map) {
                    val label = runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName)
                    map[info.packageName] = label
                }
            }
        }

        _manageableApps.value = map.entries
            .map { (pkg, name) -> ManageableApp(pkg, name, pkg in blocked) }
            .sortedWith(compareByDescending<ManageableApp> { it.isBlocked }.thenBy { it.appName.lowercase() })
    }

    fun toggleAppBlocked(packageName: String) {
        if (packageName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _blockedApps.value.toMutableSet()
            if (packageName in updated) updated.remove(packageName) else updated.add(packageName)
            configRepository.setBlockedApps(updated)
            NetworkRules.blockedPackages = updated
            _blockedApps.value = updated
            loadManageableAppsInternal(updated)
        }
    }

    fun addBlockedDomain(rawDomain: String): Boolean {
        val normalized = TrackerList.normalize(rawDomain) ?: return false
        if (!normalized.contains('.')) return false
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _blockedDomains.value + normalized
            configRepository.setBlockedDomains(updated)
            NetworkRules.blockedDomains = updated
            _blockedDomains.value = updated
        }
        return true
    }

    fun removeBlockedDomain(domain: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _blockedDomains.value - domain
            configRepository.setBlockedDomains(updated)
            NetworkRules.blockedDomains = updated
            _blockedDomains.value = updated
        }
    }

    fun toggleDomainBlocked(rawDomain: String) {
        val normalized = TrackerList.normalize(rawDomain) ?: return
        if (normalized in _blockedDomains.value) removeBlockedDomain(normalized)
        else addBlockedDomain(normalized)
    }

    fun setBlockTrackers(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            configRepository.setBlockTrackers(enabled)
            NetworkRules.blockTrackers = enabled
            _blockTrackers.value = enabled
        }
    }

    fun setStatsRange(range: LogTimeRange) {
        _statsRange.value = range
        refreshStats()
    }

    fun refreshStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val since = computeSinceTimestamp(_statsRange.value) ?: 0L
            _totals.value = repository.getTotals(since)
            _appStats.value = repository.getAppStats(since)
            _domainStats.value = repository.getDomainStats(since)
        }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshing.value = true
            try {
                val since = computeSinceTimestamp(_timeRange.value)
                _logs.value = repository.getLogsFiltered(
                    packageName = _selectedApp.value,
                    query = _searchQuery.value.takeIf { it.isNotBlank() },
                    sinceTimestamp = since,
                    limit = 300
                )
                _distinctApps.value = repository.getDistinctApps()
                _todayCount.value = repository.getTodayLogCount()
                if (_selectedTab.value == MonitorTab.STATS) {
                    val statsSince = computeSinceTimestamp(_statsRange.value) ?: 0L
                    _totals.value = repository.getTotals(statsSince)
                    _appStats.value = repository.getAppStats(statsSince)
                    _domainStats.value = repository.getDomainStats(statsSince)
                }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun setSelectedApp(packageName: String?) {
        _selectedApp.value = packageName
        refresh()
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        refresh()
    }

    fun setTimeRange(range: LogTimeRange) {
        _timeRange.value = range
        refresh()
    }

    fun cleanupOldLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            val days = configRepository.getLogRetentionDays()
            repository.deleteOldLogs(System.currentTimeMillis() - days.toLong() * 24L * 60L * 60L * 1000L)
            refresh()
        }
    }

    fun startCapture() {
        val context = getApplication<Application>()
        val intent = Intent(context, PacketCaptureService::class.java).apply {
            action = PacketCaptureService.ACTION_START
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun stopCapture() {
        val context = getApplication<Application>()
        val intent = Intent(context, PacketCaptureService::class.java).apply {
            action = PacketCaptureService.ACTION_STOP
        }
        context.startService(intent)
    }

    fun copyLogSummary(log: NetworkLogEntity) {
        val context = getApplication<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val summary = buildString {
            appendLine("时间: ${df.format(Date(log.timestamp))}")
            appendLine("应用: ${log.appName} (${log.packageName}, UID=${log.uid})")
            appendLine("目标域名: ${log.domain ?: "无"}${log.domainSource.takeIf { it.isNotEmpty() && it != "NONE" }?.let { " [$it]" } ?: ""}")
            appendLine("目标地址: ${log.ipAddress ?: "未知"}:${log.port}")
            if (log.sourceIp.isNotEmpty()) {
                appendLine("源地址: ${log.sourceIp}:${log.sourcePort}")
            }
            appendLine("协议: ${log.protocol} / ${log.appLayerProtocol.ifEmpty { log.protocol }} (${log.direction})")
            if (!log.dnsResolvedIps.isNullOrBlank()) {
                appendLine("DNS 解析结果: ${log.dnsResolvedIps}")
            }
            if (log.blockReason.isNotEmpty()) {
                appendLine("拦截原因: ${BlockReason.fromCode(log.blockReason)?.label ?: log.blockReason}")
            }
            appendLine("流量: 发送 ${formatBytes(log.bytesSent)} / 接收 ${formatBytes(log.bytesReceived)}")
            appendLine("耗时: ${formatDuration(log.durationMs)}  状态: ${log.status}")
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("Shield Network Log", summary.trim()))
    }

    private fun computeSinceTimestamp(range: LogTimeRange): Long? = when (range) {
        LogTimeRange.ALL -> null
        LogTimeRange.LAST_HOUR -> System.currentTimeMillis() - 60L * 60L * 1000L
        LogTimeRange.TODAY -> Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        LogTimeRange.LAST_7_DAYS -> System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.getDefault(), "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

internal fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "< 1 ms"
    return when {
        durationMs < 1000L -> "$durationMs ms"
        durationMs < 60_000L -> String.format(Locale.getDefault(), "%.2f s", durationMs / 1000.0)
        else -> {
            val minutes = durationMs / 60_000L
            val seconds = (durationMs % 60_000L) / 1000L
            "${minutes}m ${seconds}s"
        }
    }
}
