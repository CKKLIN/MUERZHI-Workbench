package com.muerzhi.workbench

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    private var requestedTab by mutableIntStateOf(-1)

    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedTab = intent?.getIntExtra("open_tab", -1) ?: -1
        NotificationHelper.ensureChannels(this)
        UsageStatsReporter.reportLaunchAsync(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFFD48222),
                    onPrimary = Color.White,
                    primaryContainer = Color(0xFFFCE8C8),
                    onPrimaryContainer = Color(0xFF3E2610),
                    secondary = Color(0xFF604020),
                    onSecondary = Color.White,
                    secondaryContainer = Color(0xFFF4E4CE),
                    onSecondaryContainer = Color(0xFF3E2610),
                    background = Color(0xFFFBF7F1),
                    surface = Color.White,
                    onSurface = Color(0xFF2E1E0F),
                    surfaceVariant = Color(0xFFF5EFE6),
                    onSurfaceVariant = Color(0xFF7A6754),
                    outline = Color(0xFFE6D9C7),
                )
            ) {
                MuerzhiWorkbenchApp(
                    requestedTab = requestedTab,
                    onConsumeRequestedTab = { requestedTab = -1 },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val prefs = getSharedPreferences("muerzhi_workbench", Context.MODE_PRIVATE)
        val url = prefs.getString("base_url", "") ?: ""
        val token = prefs.getString("token", "") ?: ""
        if (url.isNotBlank() && token.isNotBlank()) {
            MobileStreamClient.ensureConnected(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tab = intent.getIntExtra("open_tab", -1)
        if (tab >= 0) {
            requestedTab = tab
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuerzhiWorkbenchApp(
    requestedTab: Int = -1,
    onConsumeRequestedTab: () -> Unit = {},
    vm: WorkbenchViewModel = viewModel(),
) {
    var selectedTab by remember { mutableIntStateOf(if (vm.config.isConfigured) 0 else 3) }
    val snackbarHostState = remember { SnackbarHostState() }

    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(requestedTab) {
        if (requestedTab in 0..3) {
            selectedTab = requestedTab
            if (requestedTab == 2) vm.refreshNotifications()
            onConsumeRequestedTab()
        }
    }

    LaunchedEffect(vm.statusMessage, vm.errorMessage) {
        val msg = vm.errorMessage ?: vm.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearMessage()
        }
    }

    LaunchedEffect(vm.pendingSystemNotifications) {
        val list = vm.pendingSystemNotifications
        if (list.isNotEmpty()) {
            list.forEach { notif ->
                NotificationHelper.showSystemNotification(context, notif)
            }
            vm.consumeSystemNotifications()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFFCE8C8)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.app_logo),
                                    contentDescription = "MUERZHI 工作台",
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    "MUERZHI 工作台",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    color = Color(0xFF2E1E0F),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            ConnectionBadge(connected = vm.isConnected)
                        }
                    },
                    actions = {
                        FilledTonalIconButton(
                            onClick = {
                                when (selectedTab) {
                                    0 -> vm.refreshAgentNow()
                                    1 -> vm.refreshTodos()
                                    2 -> vm.refreshNotifications()
                                    else -> vm.testConnection()
                                }
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color(0xFFF7F0E6),
                                contentColor = Color(0xFF5C4328),
                            ),
                            modifier = Modifier.padding(end = 6.dp).size(36.dp),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新", modifier = Modifier.size(18.dp))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
                )
                HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFEDE4D7))
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFEDE4D7))
                NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF9A5510),
                        selectedTextColor = Color(0xFF9A5510),
                        indicatorColor = Color(0xFFFCE8C8),
                        unselectedIconColor = Color(0xFF8C7A68),
                        unselectedTextColor = Color(0xFF8C7A68),
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        colors = navColors,
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (vm.agentStatus.queueLength > 0) {
                                        Badge { Text("${vm.agentStatus.queueLength}") }
                                    }
                                }
                            ) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = "AI 审批")
                            }
                        },
                        label = { Text("AI 审批", fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal) },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            vm.refreshTodos()
                        },
                        colors = navColors,
                        icon = { Icon(Icons.Default.CheckCircle, contentDescription = "待办同步") },
                        label = { Text("待办同步", fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal) },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = {
                            selectedTab = 2
                            vm.refreshNotifications()
                        },
                        colors = navColors,
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (vm.unreadNotificationCount > 0) {
                                        Badge { Text("${vm.unreadNotificationCount}") }
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = "通知管理")
                            }
                        },
                        label = { Text("通知", fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Normal) },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        colors = navColors,
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (vm.availableUpdate != null) {
                                        Badge()
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = "连接设置")
                            }
                        },
                        label = { Text("连接设置", fontWeight = if (selectedTab == 3) FontWeight.SemiBold else FontWeight.Normal) },
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFFBF7F1))
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> AgentApprovalScreen(vm = vm, onGoSettings = { selectedTab = 3 })
                1 -> TodoSyncScreen(vm = vm, onGoSettings = { selectedTab = 3 })
                2 -> NotificationsScreen(vm = vm, onGoSettings = { selectedTab = 3 })
                3 -> SettingsScreen(vm = vm)
            }
        }
    }

    val pendingUpdate = vm.availableUpdate
    if (vm.showUpdateDialog && pendingUpdate != null) {
        AppUpdateDialog(
            release = pendingUpdate,
            isDownloading = vm.isDownloadingUpdate,
            progress = vm.downloadProgress,
            statusText = vm.downloadStatusText,
            isDownloaded = vm.downloadedApkFile?.exists() == true && vm.downloadedVersionName == pendingUpdate.versionName,
            signatureMismatchWarning = vm.signatureMismatchWarning,
            onUpdate = { vm.startUpdateDownload() },
            onForceInstall = { vm.installDownloadedApk(force = true) },
            onCancelDownload = { vm.cancelUpdateDownload() },
            onOpenBrowser = {
                val url = pendingUpdate.apkUrl ?: pendingUpdate.htmlUrl
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
            onDismiss = { ignore -> vm.dismissUpdateDialog(ignoreVersion = ignore) },
        )
    }
}

@Composable
fun ConnectionBadge(connected: Boolean) {
    val bg = if (connected) Color(0xFFDCFCE7) else Color(0xFFFEE2E2)
    val fg = if (connected) Color(0xFF15803D) else Color(0xFFB91C1C)
    val text = if (connected) "在线" else "未连接"
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(fg)
        )
        Spacer(Modifier.width(5.dp))
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun NotConfiguredCard(onGoSettings: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFFEDE4D7)),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(modifier = Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFFCE8C8)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.CloudOff, contentDescription = null, tint = Color(0xFFD48222))
                }
                Spacer(Modifier.width(12.dp))
                Text("尚未配置公网服务器", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF2E1E0F))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "请先前往「连接设置」填写通过 Cloudflare Tunnel 或 frp 映射出来的公网地址与 Bearer Token。",
                color = Color(0xFF7A6754),
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onGoSettings,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                Text("前往配置", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun AgentApprovalScreen(vm: WorkbenchViewModel, onGoSettings: () -> Unit) {
    if (!vm.config.isConfigured) {
        NotConfiguredCard(onGoSettings)
        return
    }

    val status = vm.agentStatus
    val card = status.currentCard

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFFEDE4D7)),
                colors = CardDefaults.cardColors(containerColor = Color.White),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("电脑 AI 状态", fontSize = 12.sp, color = Color(0xFF7A6754))
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val stateDotColor = when (status.displayState) {
                                "thinking", "working" -> Color(0xFFD48222)
                                "error" -> Color(0xFFDC2626)
                                "notification" -> Color(0xFFEF4444)
                                "done" -> Color(0xFF10B981)
                                else -> Color(0xFF94A3B8)
                            }
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(stateDotColor)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stateLabel(status.displayState),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF2E1E0F),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFFF7F0E6))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("会话 ${status.sessionCount}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF5C4328))
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (status.queueLength > 0) Color(0xFFFEF3C7) else Color(0xFFF3F4F6))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                "待审 ${status.queueLength}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (status.queueLength > 0) Color(0xFFB45309) else Color(0xFF64748B),
                            )
                        }
                    }
                }
            }
        }

        if (card != null) {
            item {
                ApprovalCardView(
                    card = card,
                    busy = vm.isBusy,
                    onPermission = { vm.respondPermission(it) },
                    onQuestion = { action, sid, ans -> vm.respondQuestion(action, sid, ans) },
                )
            }
        }

        if (status.sessions.isNotEmpty()) {
            item {
                Text(
                    "活跃会话 (${status.sessions.size})",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = Color(0xFF7A6754),
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp),
                )
            }
            items(status.sessions, key = { it.sessionId }) { session ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFFEDE4D7)),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(session.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFF2E1E0F))
                            Spacer(Modifier.height(2.dp))
                            Text(session.sessionId.take(16), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFF7F0E6))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(stateLabel(session.state), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF5C4328))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ApprovalCardView(
    card: AgentCard,
    busy: Boolean,
    onPermission: (String) -> Unit,
    onQuestion: (String, String, String) -> Unit,
) {
    var answerText by remember(card.sessionId, card.toolName) { mutableStateOf("") }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = CardDefaults.outlinedCardBorder().copy(width = 1.5.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (card.kind == "question") Icons.Default.HelpOutline else Icons.Default.Security,
                    contentDescription = null,
                    tint = Color(0xFFD98A2B),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (card.kind == "question") "AI 提问请求" else "AI 权限审批",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("工具：${card.toolName}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("会话：${card.sessionId.take(18)}", fontSize = 12.sp, color = Color(0xFF64748B))
            Spacer(Modifier.height(10.dp))

            if (card.kind == "question" && card.questionsText.isNotBlank()) {
                Text(card.questionsText, fontSize = 13.sp, color = Color(0xFF1E293B))
                Spacer(Modifier.height(8.dp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0F172A))
                    .padding(10.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
            ) {
                Text(
                    text = card.toolInputPretty,
                    color = Color(0xFFE2E8F0),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }

            Spacer(Modifier.height(14.dp))

            if (card.kind == "permission") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onPermission("deny") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626)),
                    ) {
                        Text("拒绝")
                    }
                    Button(
                        onClick = { onPermission("allow") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("允许")
                    }
                    Button(
                        onClick = { onPermission("always") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF604020)),
                    ) {
                        Text("始终")
                    }
                }
            } else {
                if (card.answerable) {
                    OutlinedTextField(
                        value = answerText,
                        onValueChange = { answerText = it },
                        label = { Text("输入回复内容") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onQuestion("dismiss", card.sessionId, "") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("关闭")
                    }
                    if (card.answerable) {
                        Button(
                            onClick = { onQuestion("submit", card.sessionId, answerText) },
                            enabled = !busy && answerText.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("发送回复")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TodoSyncScreen(vm: WorkbenchViewModel, onGoSettings: () -> Unit) {
    if (!vm.config.isConfigured) {
        NotConfiguredCard(onGoSettings)
        return
    }

    var filter by remember { mutableIntStateOf(0) } // 0: 全部, 1: 未完成, 2: 已完成, 3: 备忘录
    var showDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<TodoItem?>(null) }

    val pendingCount = remember(vm.todos) { vm.todos.count { it.type == "todo" && !it.done } }
    val doneCount = remember(vm.todos) { vm.todos.count { it.type == "todo" && it.done } }
    val memoCount = remember(vm.todos) { vm.todos.count { it.type == "memo" } }
    val pinnedCount = remember(vm.todos) { vm.todos.count { it.pinned } }

    val filtered = remember(vm.todos, filter) {
        when (filter) {
            1 -> vm.todos.filter { it.type == "todo" && !it.done }
            2 -> vm.todos.filter { it.type == "todo" && it.done }
            3 -> vm.todos.filter { it.type == "memo" }
            else -> vm.todos
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部统计与筛选胶囊栏
            Surface(color = Color.White, shadowElevation = 1.dp) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SummaryStatPill("待完成", pendingCount, Color(0xFFD98A2B), Modifier.weight(1f))
                        SummaryStatPill("已贴屏", pinnedCount, Color(0xFF604020), Modifier.weight(1f))
                        SummaryStatPill("已完成", doneCount, Color(0xFF2E9E6B), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val tabs = listOf(
                            "全部 (${vm.todos.size})",
                            "未完成 ($pendingCount)",
                            "已完成 ($doneCount)",
                            "备忘录 ($memoCount)",
                        )
                        tabs.forEachIndexed { idx, label ->
                            FilterChip(
                                selected = filter == idx,
                                onClick = { filter = idx },
                                label = { Text(label, fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                Icons.Default.Checklist,
                                contentDescription = null,
                                tint = Color(0xFFD98A2B),
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text("当前分类暂无内容", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Spacer(Modifier.height(4.dp))
                            Text("点击右下角 + 号即可新建并同步到电脑", fontSize = 12.sp, color = Color(0xFF64748B))
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        TodoRowCard(
                            item = item,
                            onToggleDone = { vm.toggleTodoDone(item.id) },
                            onTogglePin = { vm.toggleTodoPin(item.id) },
                            onEdit = {
                                editingItem = item
                                showDialog = true
                            },
                            onDelete = { vm.deleteTodo(item.id) },
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editingItem = null
                showDialog = true
            },
            containerColor = Color(0xFFD98A2B),
            contentColor = Color.White,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = "新建待办")
        }
    }

    if (showDialog) {
        TodoEditDialog(
            initial = editingItem,
            onDismiss = { showDialog = false },
            onSave = { type, title, content, priority ->
                val cur = editingItem
                if (cur == null) {
                    vm.createTodo(type, title, content, priority)
                } else {
                    vm.updateTodo(cur.id, title, content, priority)
                }
                showDialog = false
            },
        )
    }
}

@Composable
fun SummaryStatPill(label: String, count: Int, accent: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.09f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = Color(0xFF4A3018))
        Text("$count", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = accent)
    }
}

@Composable
fun TodoRowCard(
    item: TodoItem,
    onToggleDone: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val accentColor = when (item.priority) {
        "urgent" -> Color(0xFFDC2626)
        "high" -> Color(0xFFEA580C)
        "low" -> Color(0xFF94A3B8)
        else -> Color(0xFFD98A2B)
    }
    val plainContent = remember(item.content) {
        item.content
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (item.done) Color(0xFFEDE7DD) else Color.White,
        ),
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (item.done) 0.dp else 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() },
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            // 左侧优先级色条
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(if (item.done) Color(0xFF2E9E6B) else accentColor)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
            ) {
                // 标题行：勾选框 + 标题 + 优先级胶囊
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.type == "todo") {
                        Checkbox(
                            checked = item.done,
                            onCheckedChange = { onToggleDone() },
                            modifier = Modifier.size(34.dp),
                        )
                    } else {
                        Icon(
                            Icons.Default.StickyNote2,
                            contentDescription = "备忘录",
                            tint = Color(0xFFD98A2B),
                            modifier = Modifier.padding(horizontal = 6.dp).size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = item.title.ifBlank { plainContent.ifBlank { "(无标题)" } },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                        color = if (item.done) Color(0xFF857769) else Color(0xFF3A2816),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    PriorityChip(item.priority)
                }

                // 详情正文（占满卡片宽度，不再被右侧按钮挤压）
                if (plainContent.isNotBlank() && item.title.isNotBlank()) {
                    Text(
                        text = plainContent,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = if (item.done) Color(0xFF9C8E80) else Color(0xFF6B5A48),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 38.dp, top = 4.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = Color(0xFFF1EAE0), thickness = 0.8.dp)

                // 底部状态与操作栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (item.type == "memo") "备忘录" else if (item.done) "已完成" else "待办",
                            fontSize = 11.sp,
                            fontWeight = if (item.done) FontWeight.Medium else FontWeight.Normal,
                            color = if (item.done) Color(0xFF2E9E6B) else Color(0xFF8C7A68),
                        )
                        if (item.pinned) {
                            Text(
                                text = "· 已贴屏",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFFD98A2B),
                            )
                        }
                        if (!item.reminder.isNullOrBlank()) {
                            Text(
                                text = "· 定时提醒",
                                fontSize = 11.sp,
                                color = Color(0xFF604020),
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(onClick = onTogglePin, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = "贴屏",
                                tint = if (item.pinned) Color(0xFFD98A2B) else Color(0xFFCBD5E1),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "编辑",
                                tint = Color(0xFF6B5A48),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "删除",
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PriorityChip(priority: String) {
    val (label, color) = when (priority) {
        "urgent" -> "紧急" to Color(0xFFDC2626)
        "high" -> "高" to Color(0xFFEA580C)
        "low" -> "低" to Color(0xFF64748B)
        else -> "中" to Color(0xFFD98A2B)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = color,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun TodoEditDialog(
    initial: TodoItem?,
    onDismiss: () -> Unit,
    onSave: (type: String, title: String, content: String, priority: String) -> Unit,
) {
    var type by remember { mutableStateOf(initial?.type ?: "todo") }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var content by remember { mutableStateOf(initial?.content ?: "") }
    var priority by remember { mutableStateOf(initial?.priority ?: "medium") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建待办/备忘" else "编辑内容") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (initial == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = type == "todo",
                            onClick = { type = "todo" },
                            label = { Text("待办") },
                        )
                        FilterChip(
                            selected = type == "memo",
                            onClick = { type = "memo" },
                            label = { Text("备忘录") },
                        )
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("详情（可选）") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("low" to "低", "medium" to "中", "high" to "高", "urgent" to "紧急").forEach { (k, v) ->
                        FilterChip(
                            selected = priority == k,
                            onClick = { priority = k },
                            label = { Text(v, fontSize = 12.sp) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(type, title, content, priority) },
                enabled = title.isNotBlank() || content.isNotBlank(),
            ) {
                Text("保存并同步")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
fun SettingsScreen(vm: WorkbenchViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var baseUrl by remember(vm.config.baseUrl) { mutableStateOf(vm.config.baseUrl) }
    var token by remember(vm.config.token) { mutableStateOf(vm.config.token) }
    var showServerConfig by remember { mutableStateOf(false) }
    val isMirroring by ScreenMirrorState.isRunning.collectAsState()
    val mirrorStatusText by ScreenMirrorState.statusText.collectAsState()
    var accessibilityOn by remember { mutableStateOf(RemoteControlAccessibilityService.isRunning()) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityOn = RemoteControlAccessibilityService.isRunning()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val mirrorLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(context, ScreenMirrorService::class.java).apply {
                action = ScreenMirrorService.ACTION_START
                putExtra(ScreenMirrorService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenMirrorService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (vm.isConnected) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFECFDF5)),
                border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF10B981),
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "已连接到电脑端工作台",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = Color(0xFF065F46),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            vm.config.baseUrl,
                            fontSize = 12.sp,
                            color = Color(0xFF047857),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { showServerConfig = !showServerConfig }) {
                        Text(
                            if (showServerConfig) "收起" else "修改",
                            color = Color(0xFF047857),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    TextButton(onClick = { vm.testConnection() }, enabled = !vm.isBusy) {
                        Text("重测", color = Color(0xFF047857), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                if (vm.isAudioStreaming) Color(0xFFD48222) else Color(0xFFEDE4D7),
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (vm.isAudioStreaming) Color(0xFFFFFAF2) else Color.White,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (vm.isAudioStreaming) Color(0xFFFCE8C8) else Color(0xFFF5EFE6)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (vm.isAudioStreaming) Icons.Default.VolumeUp else Icons.Default.Headphones,
                        contentDescription = null,
                        tint = if (vm.isAudioStreaming) Color(0xFFD48222) else Color(0xFF6B5A48),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "共享电脑音频",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = Color(0xFF2E1E0F),
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = vm.isAudioStreaming,
                    onCheckedChange = { vm.toggleAudioStream() },
                )
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                if (isMirroring) Color(0xFFD48222) else Color(0xFFEDE4D7),
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (isMirroring) Color(0xFFFFFAF2) else Color.White,
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isMirroring) Color(0xFFFCE8C8) else Color(0xFFF5EFE6)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.ScreenShare,
                            contentDescription = null,
                            tint = if (isMirroring) Color(0xFFD48222) else Color(0xFF6B5A48),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "手机实时投屏与反控",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = Color(0xFF2E1E0F),
                        )
                        if (isMirroring || mirrorStatusText != "未开启") {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                mirrorStatusText,
                                fontSize = 12.sp,
                                color = if (isMirroring) Color(0xFFD48222) else Color(0xFFB45309),
                            )
                        }
                    }
                    Switch(
                        checked = isMirroring,
                        onCheckedChange = { checked ->
                            if (checked) {
                                if (!vm.config.isConfigured) {
                                    vm.notifyError("请先配置电脑端服务器地址与 Token")
                                } else {
                                    val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    mirrorLauncher.launch(mpm.createScreenCaptureIntent())
                                }
                            } else {
                                ScreenMirrorService.stop(context)
                            }
                        },
                    )
                }
                HorizontalDivider(thickness = 0.8.dp, color = Color(0xFFF2EAE0))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (accessibilityOn) Color(0xFF10B981) else Color(0xFFD97706))
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (accessibilityOn) "无障碍反控：已开启" else "无障碍反控：未开启",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (accessibilityOn) Color(0xFF047857) else Color(0xFF92400E),
                        modifier = Modifier.weight(1f),
                    )
                    if (!accessibilityOn) {
                        Surface(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFFCE8C8),
                        ) {
                            Text(
                                "去开启",
                                fontSize = 11.5.sp,
                                color = Color(0xFF9A5510),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        if (!vm.isConnected || showServerConfig) {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFFEDE4D7)),
                colors = CardDefaults.cardColors(containerColor = Color.White),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("服务器连接配置", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF2E1E0F))
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("服务器地址") },
                        placeholder = { Text("https://xxxx.trycloudflare.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Bearer Token 密钥") },
                        placeholder = { Text("从电脑端设置窗口复制") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            vm.saveConfig(baseUrl, token)
                            showServerConfig = false
                        },
                        enabled = !vm.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Text(if (vm.isConnected) "更新配置并重新连接" else "保存并测试连接", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0xFFEDE4D7)),
            colors = CardDefaults.cardColors(containerColor = Color.White),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("获取连接参数", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFF2E1E0F))
                Text(
                    "打开电脑端「MUERZHI 万能 AI 悬浮球 → 设置 → 远程工作台服务器」，开启服务器后直接复制「公网服务器地址」和「Bearer Token」填入上方即可。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = Color(0xFF7A6754),
                )
            }
        }

        val latest = vm.availableUpdate
        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                if (latest != null) Color(0xFFD48222) else Color(0xFFEDE4D7),
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (latest != null) Color(0xFFFFFAF2) else Color.White,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (latest != null) Color(0xFFFCE8C8) else Color(0xFFF5EFE6)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = if (latest != null) Color(0xFFD48222) else Color(0xFF6B5A48),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用版本与更新", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color(0xFF2E1E0F))
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (latest != null) {
                            "当前 v${BuildConfig.VERSION_NAME} · 发现新版本 v${latest.versionName}"
                        } else {
                            "当前版本 v${BuildConfig.VERSION_NAME}"
                        },
                        fontSize = 12.sp,
                        color = if (latest != null) Color(0xFFB45309) else Color(0xFF7A6754),
                    )
                }
                if (latest != null) {
                    Button(
                        onClick = { vm.openUpdateDialog() },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text("立即更新", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { vm.checkForUpdates(manual = true) },
                        enabled = !vm.isCheckingUpdate,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFFE6D9C7)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        if (vm.isCheckingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("检查中", fontSize = 13.sp)
                        } else {
                            Text("检查更新", fontSize = 13.sp, color = Color(0xFF5C4328))
                        }
                    }
                }
            }
        }
    }
}

private data class FormattedReleaseLine(
    val text: String,
    val isHeading: Boolean = false,
)

private fun formatReleaseNotes(raw: String): List<FormattedReleaseLine> {
    if (raw.isBlank()) return emptyList()
    val result = mutableListOf<FormattedReleaseLine>()
    for (rawLine in raw.lines()) {
        var line = rawLine.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("**Full Changelog**", ignoreCase = true) ||
            line.startsWith("Full Changelog:", ignoreCase = true) ||
            line == "---"
        ) {
            continue
        }
        if (line.startsWith("#")) {
            val heading = line.trimStart('#').trim()
                .replace("**", "")
                .let { if (it.equals("What's Changed", ignoreCase = true)) "更新内容" else it }
            if (heading.isNotBlank()) {
                result.add(FormattedReleaseLine(heading, isHeading = true))
            }
            continue
        }
        line = line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
        line = line
            .replace(Regex("\\s+by\\s+@\\S+\\s+in\\s+https?://\\S+"), "")
            .replace(Regex("\\s+in\\s+https?://\\S+"), "")
            .replace(Regex("\\s*\\(@[^)]+\\)$"), "")
            .replace("**", "")
            .replace("`", "")
            .trim()
        if (line.isNotBlank()) {
            result.add(FormattedReleaseLine(line, isHeading = false))
        }
    }
    return result
}

@Composable
fun AppUpdateDialog(
    release: ReleaseInfo,
    isDownloading: Boolean,
    progress: Float,
    statusText: String?,
    isDownloaded: Boolean,
    signatureMismatchWarning: String?,
    onUpdate: () -> Unit,
    onForceInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: (ignoreVersion: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val formattedNotes = remember(release.releaseNotes) { formatReleaseNotes(release.releaseNotes) }
    val sizeLabel = remember(release.apkSizeBytes) {
        if (release.apkSizeBytes > 0L) {
            android.text.format.Formatter.formatShortFileSize(context, release.apkSizeBytes)
        } else {
            null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss(false) },
        containerColor = Color.White,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFFCE8C8)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = Color(0xFFD48222),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        "发现新版本",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = Color(0xFF2E1E0F),
                    )
                    Text(
                        buildString {
                            append("v${BuildConfig.VERSION_NAME} → v${release.versionName}")
                            if (sizeLabel != null) append(" · $sizeLabel")
                            append(" · ${release.source}")
                        },
                        fontSize = 12.sp,
                        color = Color(0xFF9A5510),
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!signatureMismatchWarning.isNullOrBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF2F2)),
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                "签名不一致，无法覆盖安装",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFB91C1C),
                            )
                            Text(
                                signatureMismatchWarning,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = Color(0xFF991B1B),
                            )
                        }
                    }
                }
                if (formattedNotes.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 190.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFBF7F1))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (!formattedNotes.first().isHeading) {
                            Text(
                                "更新内容",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF7A6754),
                            )
                        }
                        formattedNotes.forEach { item ->
                            if (item.isHeading) {
                                Text(
                                    item.text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF7A6754),
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        "•",
                                        fontSize = 13.sp,
                                        color = Color(0xFFD48222),
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        item.text,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        color = Color(0xFF3E2610),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            )
                        }
                        if (!statusText.isNullOrBlank()) {
                            Text(statusText, fontSize = 12.sp, color = Color(0xFF7A6754))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isDownloading) {
                TextButton(onClick = onCancelDownload) {
                    Text("取消下载", color = Color(0xFFB91C1C))
                }
            } else if (!signatureMismatchWarning.isNullOrBlank()) {
                Button(onClick = onOpenBrowser) {
                    Text("浏览器下载", fontWeight = FontWeight.SemiBold)
                }
            } else if (isDownloaded) {
                Button(onClick = onUpdate) {
                    Text("立即安装", fontWeight = FontWeight.SemiBold)
                }
            } else if (!release.apkUrl.isNullOrBlank()) {
                Button(onClick = onUpdate) {
                    Text("立即更新", fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(onClick = onOpenBrowser) {
                    Text("前往下载", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            if (!isDownloading) {
                Row {
                    if (!signatureMismatchWarning.isNullOrBlank()) {
                        TextButton(onClick = onForceInstall) {
                            Text("仍尝试安装", color = Color(0xFF7A6754))
                        }
                    } else {
                        TextButton(onClick = onOpenBrowser) {
                            Text("浏览器打开", color = Color(0xFF7A6754))
                        }
                    }
                    TextButton(onClick = { onDismiss(true) }) {
                        Text("暂不更新", color = Color(0xFF7A6754))
                    }
                }
            }
        },
    )
}

@Composable
fun NotificationsScreen(vm: WorkbenchViewModel, onGoSettings: () -> Unit) {
    if (!vm.config.isConfigured) {
        NotConfiguredCard(onGoSettings)
        return
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val hasNotifPermission = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    var filter by remember { mutableStateOf("all") } // "all" | "unread" | "error"
    val filtered = remember(vm.notifications, filter) {
        when (filter) {
            "unread" -> vm.notifications.filter { !it.acked }
            "error" -> vm.notifications.filter { it.status == "error" }
            else -> vm.notifications
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        if (!hasNotifPermission) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF7ED)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.NotificationsOff,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "未开启系统通知权限",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF9A3412),
                        )
                        Text(
                            "开启后，新通知将在手机通知栏实时弹窗提醒",
                            fontSize = 12.sp,
                            color = Color(0xFF7C2D12),
                        )
                    }
                    TextButton(onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }) {
                        Text("去开启")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = filter == "all",
                    onClick = { filter = "all" },
                    label = { Text("全部 (${vm.notifications.size})", fontSize = 12.sp) },
                )
                FilterChip(
                    selected = filter == "unread",
                    onClick = { filter = "unread" },
                    label = { Text("未读 (${vm.unreadNotificationCount})", fontSize = 12.sp) },
                )
                FilterChip(
                    selected = filter == "error",
                    onClick = { filter = "error" },
                    label = {
                        val errCount = vm.notifications.count { it.status == "error" }
                        Text("失败 ($errCount)", fontSize = 12.sp)
                    },
                )
            }
        }

        if (vm.notifications.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (vm.unreadNotificationCount > 0) {
                    TextButton(onClick = { vm.markAllNotificationsRead() }) {
                        Text("全部已读", fontSize = 12.sp)
                    }
                }
                TextButton(onClick = { vm.clearNotifications(onlyAcked = false) }) {
                    Text("清空全部", fontSize = 12.sp, color = Color(0xFFDC2626))
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }

        if (filtered.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Default.NotificationsNone,
                        contentDescription = null,
                        tint = Color(0xFFD98A2B),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (filter == "all") "暂无通知" else "当前筛选下暂无通知",
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF6B5A48),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "电脑端工具箱（如 FTP 静态页发布台）的执行结果会实时汇总到这里，并在手机通知栏提醒。",
                        fontSize = 12.sp,
                        color = Color(0xFF8D7B68),
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filtered, key = { it.id }) { notif ->
                    NotificationItemCard(
                        notification = notif,
                        onMarkRead = {
                            if (!notif.acked) vm.markNotificationRead(notif.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun NotificationItemCard(
    notification: ToolNotification,
    onMarkRead: () -> Unit,
) {
    val (icon, tint, statusLabel, badgeBg) = when (notification.status) {
        "success" -> listOf(Icons.Default.CheckCircle, Color(0xFF10B981), "成功", Color(0xFFDCFCE7))
        "error" -> listOf(Icons.Default.ErrorOutline, Color(0xFFDC2626), "失败", Color(0xFFFEE2E2))
        "warning" -> listOf(Icons.Default.WarningAmber, Color(0xFFD97706), "警告", Color(0xFFFEF3C7))
        else -> listOf(Icons.Default.NotificationsActive, Color(0xFFD98A2B), "通知", Color(0xFFFCE7C3))
    }
    val timeText = remember(notification.timestampMs) {
        if (notification.timestampMs > 0L) {
            SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(notification.timestampMs))
        } else ""
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (notification.acked) Color(0xFFEDE4D7) else Color(0xFFF3CFA0),
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (notification.acked) Color(0xFFFAF6F0) else Color.White,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !notification.acked, onClick = onMarkRead),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                icon as androidx.compose.ui.graphics.vector.ImageVector,
                contentDescription = null,
                tint = tint as Color,
                modifier = Modifier.size(24.dp).padding(top = 2.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (!notification.acked) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFEF4444))
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            notification.title,
                            fontWeight = if (notification.acked) FontWeight.Medium else FontWeight.Bold,
                            fontSize = 15.sp,
                            color = Color(0xFF3A2816),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (notification.acked) Color(0xFFEDE6DC) else Color(0xFFFFEDD5))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                if (notification.acked) "已读" else "未读",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (notification.acked) Color(0xFF786858) else Color(0xFFC2410C),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(badgeBg as Color)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                statusLabel as String,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = tint,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${notification.tool}" + if (timeText.isNotEmpty()) " · $timeText" else "",
                    fontSize = 12.sp,
                    color = Color(0xFF8D7B68),
                )

                val detail = notification.detail
                val tags = remember(detail) {
                    buildList {
                        if (detail != null) {
                            if (detail.action.isNotBlank()) add(detail.action)
                            if (detail.mode.isNotBlank()) add(detail.mode)
                        }
                    }
                }
                if (tags.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tags.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFFF5EFE6))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(tag, fontSize = 11.sp, color = Color(0xFF604020), fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                val metrics = remember(detail) {
                    buildList {
                        if (detail != null) {
                            detail.okCount?.let { if (it > 0 || (detail.errCount ?: 0) > 0) add("成功 $it 项") }
                            detail.errCount?.let { if (it > 0) add("失败 $it 项") }
                            detail.fileCount?.let { add("文件 $it 个") }
                            detail.localSize?.let { add("体积 ${NotificationHelper.formatBytes(it)}") }
                        }
                    }
                }
                if (metrics.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF9F5EE))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        metrics.forEach { m ->
                            Text(m, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF4A3018))
                        }
                    }
                }

                val formatted = remember(notification) { NotificationHelper.formatNotificationContent(notification) }
                if (formatted.summaryLine.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        formatted.summaryLine,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = Color(0xFF4A3018),
                    )
                }

                if (formatted.detailItems.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        formatted.detailItems.forEach { itemName ->
                            Text(
                                "• $itemName",
                                fontSize = 12.sp,
                                color = Color(0xFF5C4328),
                            )
                        }
                    }
                }

                if (formatted.remotePath.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF3F4F6))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "目标路径：${formatted.remotePath}",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF374151),
                        )
                    }
                }

                if (formatted.errorReason.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFFEF2F2))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "失败原因：${formatted.errorReason}",
                            fontSize = 12.sp,
                            color = Color(0xFFB91C1C),
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
        }
    }
}

private fun stateLabel(state: String): String = when (state) {
    "thinking" -> "思考中"
    "working" -> "执行中"
    "error" -> "异常"
    "notification" -> "等待交互"
    "done" -> "刚完成"
    else -> "空闲"
}
