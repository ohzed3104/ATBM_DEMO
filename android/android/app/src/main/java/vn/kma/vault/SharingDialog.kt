package vn.kma.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant

@Composable
fun SharingDialog(
    document: VaultClient.Document,
    grants: List<VaultClient.Grant>,
    links: List<VaultClient.ShareLink>,
    issuedLink: String?,
    busy: Boolean,
    onClose: () -> Unit,
    onGrant: (String, String) -> Unit,
    onLink: (String, Int) -> Unit,
    onRevoke: (String, String) -> Unit,
    onCopy: (String) -> Unit
) {
    var recipient by remember(document.id) { mutableStateOf("") }
    var permission by remember(document.id) { mutableStateOf("VIEW") }
    var duration by remember(document.id) { mutableStateOf("60") }
    var copied by remember(issuedLink) { mutableStateOf(false) }
    val minutes = duration.toIntOrNull()
    AlertDialog(onDismissRequest = onClose, title = { Text("Chia sẻ tài liệu") }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(document.name, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(permission == "VIEW", { permission = "VIEW" }, label = { Text("Xem") })
                FilterChip(permission == "DOWNLOAD", { permission = "DOWNLOAD" }, label = { Text("Tải xuống") })
            }
            OutlinedTextField(recipient, { recipient = it }, label = { Text("Email người nhận") }, singleLine = true)
            TextButton(enabled = !busy && recipient.isNotBlank(), onClick = { onGrant(recipient, permission) }) {
                Text("Cấp quyền theo email")
            }
            grants.forEach { grant ->
                Text("${grant.email} · ${grant.permission}")
                TextButton(enabled = !busy, onClick = { onRevoke("grants", grant.id) }) { Text("Thu hồi quyền") }
            }
            HorizontalDivider()
            OutlinedTextField(duration, { duration = it }, label = { Text("Thời hạn theo phút") }, singleLine = true)
            TextButton(enabled = !busy && minutes != null && minutes in 1..10080, onClick = {
                minutes?.let { onLink(permission, it) }
            }) { Text("Tạo liên kết") }
            if (issuedLink != null) {
                SelectionContainer { Text(issuedLink) }
                FilledTonalButton(onClick = {
                    onCopy(issuedLink)
                    copied = true
                }) { Text(if (copied) "Đã sao chép" else "Sao chép liên kết") }
            }
            links.forEach { link ->
                Text("${link.permission} · ${Instant.ofEpochMilli(link.expiresAt)}")
                if (link.revoked) Text("Đã thu hồi")
                else TextButton(enabled = !busy, onClick = { onRevoke("links", link.id) }) { Text("Thu hồi liên kết") }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("Đóng") } })
}
