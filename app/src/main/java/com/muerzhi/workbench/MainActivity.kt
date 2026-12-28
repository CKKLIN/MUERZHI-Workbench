package com.muerzhi.workbench

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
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
                    primary = Color(0xFFD98A2B),
                    onPrimary = Color.White,
                    primaryContainer = Color(0xFFFCE7C3),
                    onPrimaryContainer = Color(0xFF4A3018),
                    secondary = Color(0xFF604020),
                    onSecondary = Color.White,
                    secondaryContainer = Color(0xFFF5DFC0),
                    onSecondaryContainer = Color(0xFF4A3018),
                    background = Color(0xFFFDF8F0),
                    surface = Color.White,
                    onSurface = Color(0xFF3A2816),
                )
            ) {
                MuerzhiWorkbenchApp()
            }
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            "muerzhi_tool_tasks",
            "工具箱任务通知",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "接收电脑端工具箱（如 FTP 发布台）的执行状态通知"
        }
        manager.createNotificationChannel(channel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuerzhiWorkbenchApp(vm: WorkbenchViewModel = viewModel()) {
    var selectedTab by remember { mutableIntStateOf(if (vm.config.isConfigured) 0 else 2) }
    val snackbarHostState = remember { SnackbarHostState() }

    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(vm.statusMessage, vm.errorMessage) {
        val msg = vm.errorMessage ?: vm.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearMessage()
        }
    }

    LaunchedEffect(vm.latestSystemNotification?.id) {
        val notif = vm.latestSystemNotification ?: return@LaunchedEffect
        showSystemNotification(context, notif)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo),
                            contentDescription = "MUERZHI 工作台",
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("MUERZHI 工作台", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color(0xFF4A3018))
                        Spacer(Modifier.width(10.dp))
                        ConnectionBadge(connected = vm.isConnected)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        when (selectedTab) {
                            0 -> vm.refreshAgentNow()
                            1 -> vm.refreshTodos()
                            else -> vm.testConnection()
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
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
                    label = { Text("AI 审批") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        vm.refreshTodos()
                    },
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = "待办同步") },
                    label = { Text("待办同步") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "连接设置") },
                    label = { Text("连接设置") },
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFFDF8F0))
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> AgentApprovalScreen(vm = vm, onGoSettings = { selectedTab = 2 })
                1 -> TodoSyncScreen(vm = vm, onGoSettings = { selectedTab = 2 })
                2 -> SettingsScreen(vm = vm)
            }
        }
    }

    vm.activeNotification?.let { notif ->
        ToolNotificationDialog(
            notification = notif,
            onDismiss = { vm.dismissNotification() },
        )
    }
}

@Composable
fun ToolNotificationDialog(notification: ToolNotification, onDismiss: () -> Unit) {
    val (icon, tint, statusLabel) = when (notification.status) {
        "success" -> Triple(Icons.Default.CheckCircle, Color(0xFF10B981), "执行成功")
        "error" -> Triple(Icons.Default.ErrorOutline, Color(0xFFDC2626), "执行失败")
        "warning" -> Triple(Icons.Default.WarningAmber, Color(0xFFD97706), "警告")
        else -> Triple(Icons.Default.NotificationsActive, Color(0xFFD98A2B), "状态通知")
    }
    val timeText = remember(notification.timestampMs) {
        if (notification.timestampMs > 0L) {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(notification.timestampMs))
        } else ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(notification.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${notification.tool} · $statusLabel" + if (timeText.isNotEmpty()) " · $timeText" else "",
                    fontSize = 12.sp,
                    color = Color(0xFF6B5A48),
                )
            }
        },
        text = {
            if (notification.message.isNotBlank()) {
                Text(
                    notification.message,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFF3A2816),
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("知道了")
            }
        },
    )
}

private fun showSystemNotification(context: Context, notif: ToolNotification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    val body = if (notif.message.isNotBlank()) "${notif.tool}：${notif.message}" else notif.tool
    val builder = NotificationCompat.Builder(context, "muerzhi_tool_tasks")
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(notif.title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.notify(notif.id.toInt(), builder.build())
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
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text("尚未配置公网服务器", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "请先前往「连接设置」填写通过 Cloudflare Tunnel 或 frp 映射出来的公网地址与 Bearer Token。",
                color = Color(0xFF64748B),
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onGoSettings) {
                Text("前往配置")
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
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("电脑 AI 状态", fontSize = 12.sp, color = Color(0xFF64748B))
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stateLabel(status.displayState),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("活跃会话：${status.sessionCount}", fontSize = 13.sp)
                        Text("待审批队列：${status.queueLength}", fontSize = 13.sp, color = Color(0xFFD98A2B))
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (vm.isAudioStreaming) Icons.Default.VolumeUp else Icons.Default.Headphones,
                        contentDescription = null,
                        tint = if (vm.isAudioStreaming) Color(0xFFD98A2B) else Color(0xFF6B5A48),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("电脑音频公网监听", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            if (vm.isAudioStreaming) "正在实时播放电脑声音 (24kHz ADPCM)" else "通过公网实时收听电脑系统音频",
                            fontSize = 12.sp,
                            color = Color(0xFF6B5A48),
                        )
                    }
                    Switch(
                        checked = vm.isAudioStreaming,
                        onCheckedChange = { vm.toggleAudioStream() },
                    )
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
        } else {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Default.TaskAlt,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("当前没有待审批的 AI 弹窗", fontWeight = FontWeight.Medium)
                        Text(
                            "每 2.5 秒自动轮询一次，电脑端触发审批时会立即显示在这里",
                            fontSize = 12.sp,
                            color = Color(0xFF64748B),
                        )
                    }
                }
            }
        }

        if (status.sessions.isNotEmpty()) {
            item {
                Text(
                    "活跃会话",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = Color(0xFF475569),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(status.sessions, key = { it.sessionId }) { session ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(session.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(session.sessionId.take(16), fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                        Spacer(Modifier.width(8.dp))
                        AssistChip(onClick = {}, label = { Text(stateLabel(session.state), fontSize = 12.sp) })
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
    var baseUrl by remember(vm.config.baseUrl) { mutableStateOf(vm.config.baseUrl) }
    var token by remember(vm.config.token) { mutableStateOf(vm.config.token) }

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
                shape = RoundedCornerShape(14.dp),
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
                    TextButton(onClick = { vm.testConnection() }, enabled = !vm.isBusy) {
                        Text("重测", color = Color(0xFF047857), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("服务器连接配置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("服务器地址") },
                    placeholder = { Text("https://xxxx.trycloudflare.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Bearer Token 密钥") },
                    placeholder = { Text("从电脑端设置窗口复制") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { vm.saveConfig(baseUrl, token) },
                    enabled = !vm.isBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (vm.isConnected) "更新配置并重新连接" else "保存并测试连接")
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("获取连接参数", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "打开电脑端「MUERZHI 万能 AI 悬浮球 → 设置 → 远程工作台服务器」，开启服务器后直接复制「公网服务器地址」和「Bearer Token」填入上方即可。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = Color(0xFF6B5A48),
                )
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
