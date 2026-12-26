package org.windsandroidapp.project.ui.monitor

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import org.windsandroidapp.project.data.db.AppTrafficStat
import org.windsandroidapp.project.data.db.DomainStat
import org.windsandroidapp.project.data.db.NetworkLogEntity
import org.windsandroidapp.project.data.db.TrafficTotals
import org.windsandroidapp.project.vpn.BlockReason
import org.windsandroidapp.project.vpn.TrackerList
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(
    navController: NavHostController,
    viewModel: MonitorViewModel = viewModel()
) {
    val selectedTab by viewModel.selectedTab.collectAsState()
    val isActive by viewModel.isCaptureActive.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val selectedApp by viewModel.selectedApp.collectAsState()
    val apps by viewModel.distinctApps.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val timeRange by viewModel.timeRange.collectAsState()
    val todayCount by viewModel.todayCount.collectAsState()
    val liveCount by viewModel.captureCount.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()

    val blockedApps by viewModel.blockedApps.collectAsState()
    val blockedDomains by viewModel.blockedDomains.collectAsState()
    val blockTrackers by viewModel.blockTrackers.collectAsState()
    val manageableApps by viewModel.manageableApps.collectAsState()

    val statsRange by viewModel.statsRange.collectAsState()
    val totals by viewModel.totals.collectAsState()
    val appStats by viewModel.appStats.collectAsState()
    val domainStats by viewModel.domainStats.collectAsState()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var selectedLogId by remember { mutableStateOf<Long?>(null) }
    val selectedLog = remember(selectedLogId, logs) {
        selectedLogId?.let { id -> logs.firstOrNull { it.id == id } }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startCapture()
            scope.launch { snackbarHostState.showSnackbar("本地 VPN 网络监控已启动") }
        } else {
            scope.launch { snackbarHostState.showSnackbar("未授予 VPN 权限，无法启动监控") }
        }
    }

    LaunchedEffect(liveCount) {
        if (liveCount > 0) viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("网络监控与防火墙") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.refresh()
                        if (selectedTab == MonitorTab.STATS) viewModel.refreshStats()
                        if (selectedTab == MonitorTab.RULES) viewModel.loadManageableApps()
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = selectedTab.ordinal) {
                MonitorTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label) }
                    )
                }
            }

            when (selectedTab) {
                MonitorTab.LOGS -> MonitorLogsTab(
                    isActive = isActive,
                    todayCount = todayCount,
                    liveCount = liveCount,
                    logs = logs,
                    selectedApp = selectedApp,
                    apps = apps,
                    searchQuery = searchQuery,
                    timeRange = timeRange,
                    isRefreshing = isRefreshing,
                    onToggleCapture = {
                        if (isActive) {
                            viewModel.stopCapture()
                            scope.launch { snackbarHostState.showSnackbar("网络监控已停止") }
                        } else {
                            val prepareIntent = VpnService.prepare(context)
                            if (prepareIntent == null) {
                                viewModel.startCapture()
                                scope.launch { snackbarHostState.showSnackbar("本地 VPN 网络监控已启动") }
                            } else {
                                vpnPermissionLauncher.launch(prepareIntent)
                            }
                        }
                    },
                    onSearchChange = { viewModel.setSearchQuery(it) },
                    onSelectApp = { viewModel.setSelectedApp(it) },
                    onSelectTimeRange = { viewModel.setTimeRange(it) },
                    onRefresh = { viewModel.refresh() },
                    onClickLog = { selectedLogId = it.id }
                )

                MonitorTab.RULES -> MonitorRulesTab(
                    isVpnActive = isActive,
                    blockTrackers = blockTrackers,
                    blockedDomains = blockedDomains,
                    manageableApps = manageableApps,
                    onToggleTrackers = {
                        viewModel.setBlockTrackers(it)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (it) "已开启广告与追踪域名拦截（${TrackerList.size} 条内置规则）"
                                else "已关闭广告与追踪域名拦截"
                            )
                        }
                    },
                    onAddDomain = { raw ->
                        if (viewModel.addBlockedDomain(raw)) {
                            scope.launch { snackbarHostState.showSnackbar("已加入域名黑名单：$raw") }
                            true
                        } else {
                            scope.launch { snackbarHostState.showSnackbar("请输入有效域名，例如 ads.example.com") }
                            false
                        }
                    },
                    onRemoveDomain = { domain ->
                        viewModel.removeBlockedDomain(domain)
                        scope.launch { snackbarHostState.showSnackbar("已移出黑名单：$domain") }
                    },
                    onToggleAppBlocked = { appItem ->
                        viewModel.toggleAppBlocked(appItem.packageName)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (!appItem.isBlocked) "已禁止「${appItem.appName}」联网"
                                else "已恢复「${appItem.appName}」联网"
                            )
                        }
                    }
                )

                MonitorTab.STATS -> MonitorStatsTab(
                    statsRange = statsRange,
                    totals = totals,
                    appStats = appStats,
                    domainStats = domainStats,
                    blockedApps = blockedApps,
                    blockedDomains = blockedDomains,
                    onSelectRange = { viewModel.setStatsRange(it) },
                    onInspectAppLogs = { pkg ->
                        viewModel.setSelectedApp(pkg)
                        viewModel.selectTab(MonitorTab.LOGS)
                    },
                    onToggleDomainBlock = { domain ->
                        val wasBlocked = TrackerList.normalize(domain) in blockedDomains
                        viewModel.toggleDomainBlocked(domain)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (wasBlocked) "已解除拦截：$domain" else "已拉黑域名：$domain"
                            )
                        }
                    }
                )
            }
        }
    }

    if (selectedLog != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val isAppBlocked = selectedLog.packageName in blockedApps
        val normalizedDomain = TrackerList.normalize(selectedLog.domain)
        val isDomainBlocked = normalizedDomain != null && normalizedDomain in blockedDomains

        ModalBottomSheet(
            onDismissRequest = { selectedLogId = null },
            sheetState = sheetState
        ) {
            NetworkLogDetailSheetContent(
                log = selectedLog,
                isAppBlocked = isAppBlocked,
                isDomainBlocked = isDomainBlocked,
                onCopySummary = {
                    viewModel.copyLogSummary(selectedLog)
                    scope.launch { snackbarHostState.showSnackbar("已复制请求详情到剪贴板") }
                },
                onFilterByApp = {
                    if (selectedLog.packageName.isNotBlank()) {
                        viewModel.setSelectedApp(selectedLog.packageName)
                    }
                    selectedLogId = null
                },
                onFilterByHost = {
                    val target = selectedLog.domain ?: selectedLog.ipAddress
                    if (!target.isNullOrBlank()) {
                        viewModel.setSearchQuery(target)
                    }
                    selectedLogId = null
                },
                onToggleBlockApp = {
                    if (selectedLog.packageName.isNotBlank()) {
                        viewModel.toggleAppBlocked(selectedLog.packageName)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (!isAppBlocked) "已禁止「${selectedLog.appName}」联网"
                                else "已恢复「${selectedLog.appName}」联网"
                            )
                        }
                    }
                },
                onToggleBlockDomain = {
                    selectedLog.domain?.let { domain ->
                        viewModel.toggleDomainBlocked(domain)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (!isDomainBlocked) "已拉黑域名：$domain" else "已移出黑名单：$domain"
                            )
                        }
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MonitorLogsTab(
    isActive: Boolean,
    todayCount: Int,
    liveCount: Int,
    logs: List<NetworkLogEntity>,
    selectedApp: String?,
    apps: List<Pair<String, String>>,
    searchQuery: String,
    timeRange: LogTimeRange,
    isRefreshing: Boolean,
    onToggleCapture: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectApp: (String?) -> Unit,
    onSelectTimeRange: (LogTimeRange) -> Unit,
    onRefresh: () -> Unit,
    onClickLog: (NetworkLogEntity) -> Unit
) {
    var showAppFilter by remember { mutableStateOf(false) }
    val selectedAppLabel = remember(selectedApp, apps) {
        if (selectedApp == null) "全部应用"
        else apps.firstOrNull { it.first == selectedApp }?.second ?: selectedApp!!
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isActive) "\uD83D\uDD14" else "\uD83D\uDD15",
                    style = MaterialTheme.typography.headlineMedium
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (isActive) "本地监控运行中" else "监控已停止",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    val displayCount = maxOf(todayCount, if (isActive) liveCount else 0)
                    Text(
                        text = "今日已记录 $displayCount 个请求 · 点击条目查看详情与拦截",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onToggleCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isActive) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text(if (isActive) "停止" else "开始")
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜索域名、IP 或应用名...") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "清除搜索")
                    }
                }
            }
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                FilterChip(
                    selected = selectedApp != null,
                    onClick = { showAppFilter = true },
                    label = { Text("应用: $selectedAppLabel") }
                )
                DropdownMenu(
                    expanded = showAppFilter,
                    onDismissRequest = { showAppFilter = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("全部应用") },
                        onClick = {
                            onSelectApp(null)
                            showAppFilter = false
                        }
                    )
                    apps.forEach { (pkg, name) ->
                        DropdownMenuItem(
                            text = { Text("$name ($pkg)") },
                            onClick = {
                                onSelectApp(pkg)
                                showAppFilter = false
                            }
                        )
                    }
                }
            }

            LogTimeRange.entries.forEach { range ->
                FilterChip(
                    selected = timeRange == range,
                    onClick = { onSelectTimeRange(range) },
                    label = { Text(range.label) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (logs.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "暂无匹配的网络请求记录",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "点击「开始」按钮启动本地 VPN 监控，或下拉刷新",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(logs, key = { it.id }) { log ->
                        NetworkLogCard(log = log, onClick = { onClickLog(log) })
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitorRulesTab(
    isVpnActive: Boolean,
    blockTrackers: Boolean,
    blockedDomains: Set<String>,
    manageableApps: List<ManageableApp>,
    onToggleTrackers: (Boolean) -> Unit,
    onAddDomain: (String) -> Boolean,
    onRemoveDomain: (String) -> Unit,
    onToggleAppBlocked: (ManageableApp) -> Unit
) {
    var domainInput by remember { mutableStateOf("") }
    var appFilterQuery by remember { mutableStateOf("") }

    val filteredApps = remember(manageableApps, appFilterQuery) {
        if (appFilterQuery.isBlank()) manageableApps
        else manageableApps.filter {
            it.appName.contains(appFilterQuery, ignoreCase = true) ||
                it.packageName.contains(appFilterQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!isVpnActive) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "提示：防火墙规则会在「实时日志」页开启本地 VPN 监控后实时生效。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Tracker blocker toggle
        item {
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "拦截广告与追踪域名",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "内置 ${TrackerList.size} 条常见广告、统计分析、归因追踪与上报域名，命中后直接返回 NXDOMAIN / RST",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = blockTrackers, onCheckedChange = onToggleTrackers)
                }
            }
        }

        // Custom domain blacklist
        item {
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "自定义域名黑名单（${blockedDomains.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = domainInput,
                            onValueChange = { domainInput = it },
                            placeholder = { Text("输入域名，如 ads.example.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (onAddDomain(domainInput)) domainInput = ""
                            },
                            enabled = domainInput.isNotBlank()
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "添加域名")
                        }
                    }
                    if (blockedDomains.isEmpty()) {
                        Text(
                            "暂无自定义黑名单域名（填入主域名将自动拦截其子域名）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        blockedDomains.sorted().forEach { domain ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = domain,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { onRemoveDomain(domain) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "移出黑名单")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Per-app internet block header + filter
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val blockedCount = manageableApps.count { it.isBlocked }
                Text(
                    "按应用禁止联网（已禁止 $blockedCount 个）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = appFilterQuery,
                    onValueChange = { appFilterQuery = it },
                    placeholder = { Text("搜索应用名或包名...") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        items(filteredApps, key = { it.packageName }) { appItem ->
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = appItem.appName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = appItem.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (appItem.isBlocked) "已禁网" else "允许",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (appItem.isBlocked) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = appItem.isBlocked,
                        onCheckedChange = { onToggleAppBlocked(appItem) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MonitorStatsTab(
    statsRange: LogTimeRange,
    totals: TrafficTotals,
    appStats: List<AppTrafficStat>,
    domainStats: List<DomainStat>,
    blockedApps: Set<String>,
    blockedDomains: Set<String>,
    onSelectRange: (LogTimeRange) -> Unit,
    onInspectAppLogs: (String) -> Unit,
    onToggleDomainBlock: (String) -> Unit
) {
    val ranges = listOf(LogTimeRange.TODAY, LogTimeRange.LAST_7_DAYS, LogTimeRange.ALL)
    val maxAppBytes = remember(appStats) { appStats.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ranges.forEach { r ->
                    FilterChip(
                        selected = statsRange == r,
                        onClick = { onSelectRange(r) },
                        label = { Text(r.label) }
                    )
                }
            }
        }

        // 2x2 Summary KPI grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatKpiCard(
                        title = "总请求数",
                        value = totals.requests.toString(),
                        subtitle = "活跃应用 ${totals.activeApps} 个",
                        modifier = Modifier.weight(1f)
                    )
                    StatKpiCard(
                        title = "已拦截请求",
                        value = totals.blocked.toString(),
                        subtitle = if (totals.requests > 0) {
                            "占比 ${totals.blocked * 100 / totals.requests}%"
                        } else "暂无拦截",
                        highlightError = totals.blocked > 0,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatKpiCard(
                        title = "累计上行",
                        value = formatBytes(totals.bytesSent),
                        subtitle = "出站发送总量",
                        modifier = Modifier.weight(1f)
                    )
                    StatKpiCard(
                        title = "累计下行",
                        value = formatBytes(totals.bytesReceived),
                        subtitle = "入站接收总量",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Top apps by traffic
        item {
            Text(
                "应用流量与请求排行（前 ${appStats.take(15).size}）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (appStats.isEmpty()) {
            item {
                Text(
                    "该时间段暂无流量统计数据",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(appStats.take(15), key = { "app_${it.packageName}" }) { stat ->
                val ratio = (stat.totalBytes.toFloat() / maxAppBytes.toFloat()).coerceIn(0.03f, 1f)
                val isBlocked = stat.packageName in blockedApps
                Card(
                    onClick = { onInspectAppLogs(stat.packageName) },
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stat.appName.ifEmpty { stat.packageName },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isBlocked) {
                                ProtocolBadge(label = "已禁网")
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = formatBytes(stat.totalBytes),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${stat.requests} 次请求 · 拦截 ${stat.blocked} 次",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "↑${formatBytes(stat.bytesSent)} ↓${formatBytes(stat.bytesReceived)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Top domains + tracker highlights
        item {
            Spacer(Modifier.height(4.dp))
            Text(
                "高频访问域名（前 ${domainStats.take(20).size}）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }

        items(domainStats.take(20), key = { "dom_${it.domain}" }) { d ->
            val trackerCat = TrackerList.categoryOf(d.domain)
            val isBlacklisted = TrackerList.normalize(d.domain) in blockedDomains
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = d.domain,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (trackerCat != null) {
                                Spacer(Modifier.width(6.dp))
                                TrackerBadge(category = trackerCat)
                            }
                        }
                        Text(
                            text = "${d.requests} 次 · 拦截 ${d.blocked} 次 · ${formatBytes(d.bytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { onToggleDomainBlock(d.domain) }) {
                        Text(
                            text = if (isBlacklisted) "解除" else "拉黑",
                            color = if (isBlacklisted) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatKpiCard(
    title: String,
    value: String,
    subtitle: String,
    highlightError: Boolean = false,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier, elevation = CardDefaults.cardElevation(1.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = if (highlightError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NetworkLogCard(
    log: NetworkLogEntity,
    onClick: () -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val primaryHost = log.domain ?: log.ipAddress ?: "未知目标"
    val protocolBadge = log.appLayerProtocol.ifEmpty { log.protocol }
    val trackerCat = remember(log.domain) { TrackerList.categoryOf(log.domain) }

    val addressLine = buildString {
        if (!log.ipAddress.isNullOrBlank()) {
            append(log.ipAddress)
            if (log.port > 0) append(":${log.port}")
        } else if (log.port > 0) {
            append("端口 ${log.port}")
        }
        if (!log.dnsResolvedIps.isNullOrBlank()) {
            append(" → ${log.dnsResolvedIps}")
        }
    }

    val trafficLine = buildString {
        if (log.bytesSent > 0L || log.bytesReceived > 0L) {
            append("↑${formatBytes(log.bytesSent)} ↓${formatBytes(log.bytesReceived)}")
        }
        if (log.durationMs > 0L) {
            if (isNotEmpty()) append(" · ")
            append(formatDuration(log.durationMs))
        }
    }

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = primaryHost,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (trackerCat != null) {
                    Spacer(Modifier.width(4.dp))
                    TrackerBadge(category = trackerCat)
                }
                Spacer(Modifier.width(6.dp))
                ProtocolBadge(label = protocolBadge)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timeFormat.format(Date(log.timestamp)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (addressLine.isNotEmpty() || log.domainSource.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (addressLine.isNotEmpty()) {
                        Text(
                            text = addressLine,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val sourceShort = domainSourceShortTag(log.domainSource)
                    if (sourceShort != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = sourceShort,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = log.appName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (trafficLine.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = trafficLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusTag(status = log.status)
            }
        }
    }
}

@Composable
private fun NetworkLogDetailSheetContent(
    log: NetworkLogEntity,
    isAppBlocked: Boolean,
    isDomainBlocked: Boolean,
    onCopySummary: () -> Unit,
    onFilterByApp: () -> Unit,
    onFilterByHost: () -> Unit,
    onToggleBlockApp: () -> Unit,
    onToggleBlockDomain: () -> Unit
) {
    val fullDateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
    val primaryTitle = log.domain ?: log.ipAddress ?: "未知目标"
    val appProto = log.appLayerProtocol.ifEmpty { log.protocol }
    val trackerCat = remember(log.domain) { TrackerList.categoryOf(log.domain) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primaryTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = fullDateFormat.format(Date(log.timestamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusTag(status = log.status)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProtocolBadge(label = appProto)
            if (log.protocol.isNotEmpty() && log.protocol != appProto) {
                ProtocolBadge(label = log.protocol)
            }
            ProtocolBadge(label = if (log.direction == "INBOUND") "入站 INBOUND" else "出站 OUTBOUND")
            if (trackerCat != null) {
                TrackerBadge(category = trackerCat)
            }
        }

        HorizontalDivider()

        DetailSectionTitle("连接与协议详情")
        DetailRow("目标域名", log.domain ?: "未解析（纯 IP 直连）")
        DetailRow("域名识别来源", domainSourceLabel(log.domainSource))
        DetailRow(
            "目标地址",
            if (!log.ipAddress.isNullOrBlank()) "${log.ipAddress}:${log.port}" else "端口 ${log.port}",
            monospace = true
        )
        DetailRow(
            "本机源地址",
            if (log.sourceIp.isNotEmpty()) "${log.sourceIp}:${log.sourcePort}" else "未记录",
            monospace = true
        )
        DetailRow("传输层 / 应用层", "${log.protocol} / $appProto")
        if (!log.dnsResolvedIps.isNullOrBlank()) {
            DetailRow("DNS 解析结果", log.dnsResolvedIps, monospace = true)
        }
        if (log.blockReason.isNotEmpty()) {
            DetailRow("拦截原因", BlockReason.fromCode(log.blockReason)?.label ?: log.blockReason)
        }

        HorizontalDivider()

        DetailSectionTitle("来源应用")
        DetailRow("应用名称", log.appName.ifEmpty { "未知应用" })
        DetailRow("包名 / 标识", log.packageName.ifEmpty { "未知" }, monospace = true)
        DetailRow("Linux UID", if (log.uid >= 0) log.uid.toString() else "未知", monospace = true)

        HorizontalDivider()

        DetailSectionTitle("流量与耗时统计")
        DetailRow("出站发送", "${formatBytes(log.bytesSent)} (${log.bytesSent} B)", monospace = true)
        DetailRow("入站接收", "${formatBytes(log.bytesReceived)} (${log.bytesReceived} B)", monospace = true)
        DetailRow("连接时长", formatDuration(log.durationMs))
        DetailRow("连接状态", statusLabel(log.status))

        // Firewall quick controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (log.packageName.isNotBlank()) {
                Button(
                    onClick = onToggleBlockApp,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAppBlocked) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isAppBlocked) "恢复应用联网" else "禁止应用联网")
                }
            }
            if (!log.domain.isNullOrBlank()) {
                OutlinedButton(
                    onClick = onToggleBlockDomain,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isDomainBlocked) "移出黑名单" else "拉黑此域名")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onCopySummary, modifier = Modifier.weight(1f)) {
                Text("复制详情")
            }
            OutlinedButton(onClick = onFilterByApp, modifier = Modifier.weight(1f)) {
                Text("看此应用")
            }
            OutlinedButton(onClick = onFilterByHost, modifier = Modifier.weight(1f)) {
                Text("搜此目标")
            }
        }
    }
}

@Composable
private fun DetailSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ProtocolBadge(label: String) {
    val containerColor = when {
        label.contains("HTTPS", ignoreCase = true) || label.contains("TLS", ignoreCase = true) ->
            MaterialTheme.colorScheme.primaryContainer
        label.contains("DNS", ignoreCase = true) ->
            MaterialTheme.colorScheme.secondaryContainer
        label.contains("QUIC", ignoreCase = true) ->
            MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun TrackerBadge(category: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = category,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun StatusTag(status: String) {
    val (text, color) = when (status) {
        "BLOCKED" -> "已拦截" to MaterialTheme.colorScheme.error
        "ACTIVE" -> "进行中" to MaterialTheme.colorScheme.primary
        "COMPLETED" -> "已完成" to MaterialTheme.colorScheme.onSurfaceVariant
        "FAILED" -> "失败" to MaterialTheme.colorScheme.error
        "RESET" -> "已重置" to MaterialTheme.colorScheme.error
        "TIMEOUT" -> "超时" to MaterialTheme.colorScheme.tertiary
        else -> status.ifEmpty { "已记录" } to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (status == "BLOCKED") FontWeight.SemiBold else FontWeight.Normal,
        color = color
    )
}

private fun domainSourceShortTag(source: String): String? = when (source) {
    "TLS_SNI" -> "SNI"
    "DNS_QUERY" -> "DNS查询"
    "DNS_CACHE" -> "DNS缓存"
    "HTTP_HOST" -> "HTTP Host"
    else -> null
}

private fun domainSourceLabel(source: String): String = when (source) {
    "TLS_SNI" -> "TLS ClientHello SNI 扩展"
    "DNS_QUERY" -> "DNS 查询报文"
    "DNS_CACHE" -> "历史 DNS A 记录响应缓存"
    "HTTP_HOST" -> "HTTP Host 请求头"
    else -> "无（目标直接通过 IP 通信）"
}

private fun statusLabel(status: String): String = when (status) {
    "BLOCKED" -> "已被本地防火墙拦截"
    "ACTIVE" -> "连接活跃 / 进行中"
    "COMPLETED" -> "正常完成"
    "FAILED" -> "连接失败"
    "RESET" -> "连接被重置 (RST)"
    "TIMEOUT" -> "空闲超时关闭"
    else -> status.ifEmpty { "已记录" }
}
