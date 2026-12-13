package vn.kma.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AdminPanel(
    client: VaultClient,
    accounts: List<VaultClient.AdminAccount>,
    signingOut: Boolean,
    sessionStatus: String,
    onSignOut: () -> Unit,
    onAccounts: (List<VaultClient.AdminAccount>?) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showAudit by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf(emptyList<VaultClient.AdminEvent>()) }
    var pending by remember { mutableStateOf<VaultClient.AdminAccount?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val emails = remember(accounts) { accounts.associate { it.id to it.email } }

    fun run(message: String, action: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = message
            } finally {
                busy = false
            }
        }
    }

    val disabled = busy || signingOut
    val results = remember(accounts, search) { accounts.filter { it.email.contains(search.trim(), ignoreCase = true) } }
    val lockedCount = accounts.count { it.locked }

    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = Color(0xFFF1F5F8),
        topBar = {
            Surface(color = Color(0xFF172B42), contentColor = Color.White) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Quản trị", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold)
                        TextButton(
                            enabled = !disabled,
                            onClick = onSignOut,
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFDBE9F8))
                        ) { Text("Đăng xuất") }
                    }
                }
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            TabRow(
                selectedTabIndex = if (showAudit) 1 else 0,
                containerColor = Color.White,
                contentColor = Color(0xFF193C64)
            ) {
                Tab(selected = !showAudit, enabled = !disabled,
                    onClick = { showAudit = false; status = "" }, text = { Text("Tài khoản") })
                Tab(selected = showAudit, enabled = !disabled, onClick = {
                    showAudit = true
                    run("Không tải được nhật ký quản trị.") { events = client.adminAudit() }
                }, text = { Text("Nhật ký") })
            }
            if (disabled) LinearProgressIndicator(Modifier.fillMaxWidth())

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(if (showAudit) "Nhật ký quản trị" else "Quản trị tài khoản",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }
                if (sessionStatus.isNotBlank() || status.isNotBlank()) item {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(sessionStatus.ifBlank { status }, Modifier.fillMaxWidth().padding(12.dp))
                    }
                }
                if (showAudit) {
                    if (!busy && events.isEmpty() && status.isEmpty()) item { Text("Chưa có sự kiện.") }
                    items(events) { event -> AuditCard(event, emails) }
                } else {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdminMetric("Tài khoản", accounts.size, Modifier.weight(1f))
                            AdminMetric("Hoạt động", accounts.size - lockedCount, Modifier.weight(1f))
                            AdminMetric("Đã khóa", lockedCount, Modifier.weight(1f))
                        }
                    }
                    item {
                        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                            label = { Text("Tìm theo email") }, singleLine = true,
                            shape = MaterialTheme.shapes.large)
                    }
                    if (results.isEmpty()) item { Text("Không tìm thấy tài khoản.") }
                    items(results, key = { it.id }) { account ->
                        AccountCard(account, enabled = !disabled, onAction = { pending = account })
                    }
                }
            }
        }
    }

    pending?.let { account ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (account.locked) "Mở khóa tài khoản?" else "Khóa tài khoản?") },
            text = {
                Text(if (account.locked) "${account.email} sẽ có thể đăng nhập lại."
                    else "${account.email} sẽ bị đăng xuất và không thể đăng nhập cho đến khi được mở khóa.")
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Hủy") } },
            confirmButton = {
                Button(onClick = {
                    pending = null
                    run("Không cập nhật được tài khoản.") {
                        client.setAccountLocked(account.id, !account.locked)
                        onAccounts(client.adminAccounts())
                        status = if (account.locked) "Đã mở khóa tài khoản." else "Đã khóa tài khoản."
                    }
                }) { Text(if (account.locked) "Mở khóa" else "Khóa") }
            }
        )
    }
}

@Composable
private fun AdminMetric(label: String, count: Int, modifier: Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = Color.White) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp)) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, color = Color(0xFF193C64))
            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AccountCard(account: VaultClient.AdminAccount, enabled: Boolean, onAction: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = MaterialTheme.shapes.medium, color = Color(0xFFE7EFF9), contentColor = Color(0xFF193C64)) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                        Text(account.email.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(account.email, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text(if (account.role == "ADMIN") "Quản trị viên" else "Người dùng",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                StatusLabel(if (account.locked) "Đã khóa" else "Đang hoạt động", problem = account.locked)
                if (account.role == "USER") {
                    TextButton(enabled = enabled, onClick = onAction) {
                        Text(if (account.locked) "Mở khóa" else "Khóa tài khoản")
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditCard(event: VaultClient.AdminEvent, emails: Map<String, String>) {
    val action = when (event.action) {
        "LOGIN" -> "Đăng nhập"
        "ACCOUNT_LOCK" -> "Khóa tài khoản"
        "ACCOUNT_UNLOCK" -> "Mở khóa tài khoản"
        else -> event.action
    }
    val outcome = when (event.outcome) {
        "OK" -> "Thành công"
        "DENIED" -> "Bị từ chối"
        else -> event.outcome
    }
    val time = remember(event.at) {
        runCatching { auditTime.format(Instant.parse(event.at)) }.getOrDefault(event.at)
    }
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(action, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                StatusLabel(outcome, problem = event.outcome != "OK")
            }
            event.actorId?.takeIf { it.isNotBlank() }?.let { Text("Thực hiện bởi ${emails[it] ?: it}") }
            event.subjectId?.takeIf { it.isNotBlank() }?.let { Text("Tài khoản ${emails[it] ?: it}") }
            Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusLabel(label: String, problem: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (problem) Color(0xFFFFEDE7) else Color(0xFFE0F2E9),
        contentColor = if (problem) Color(0xFF883A25) else Color(0xFF1C5E47)
    ) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private val auditTime = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm:ss").withZone(ZoneId.systemDefault())
