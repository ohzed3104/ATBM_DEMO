package vn.kma.vault

import android.content.Context
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.lifecycle.AndroidViewModel

class MainActivity : ComponentActivity() {
    private val model by viewModels<VaultViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { VaultScreen(model) } }
    }
}

class VaultViewModel(application: Application) : AndroidViewModel(application) {
    val client = VaultClient(application)
    var pendingDownload: ByteArray? = null
}

@Composable
private fun VaultScreen(model: VaultViewModel) {
    val client = model.client
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var signedIn by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var currentFolder by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf(emptyList<VaultClient.Folder>()) }
    var documents by remember { mutableStateOf(emptyList<VaultClient.Document>()) }
    var query by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf<String?>(null) }
    var selectedDocument by remember { mutableStateOf<VaultClient.Document?>(null) }
    var documentName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var sharedView by remember { mutableStateOf(false) }
    var openLink by remember { mutableStateOf(false) }
    var linkInput by remember { mutableStateOf("") }
    var sharedLink by remember { mutableStateOf<VaultClient.LinkDocument?>(null) }
    var sharingDocument by remember { mutableStateOf<VaultClient.Document?>(null) }
    var history by remember { mutableStateOf<List<VaultClient.AuditEvent>?>(null) }
    var grants by remember { mutableStateOf(emptyList<VaultClient.Grant>()) }
    var links by remember { mutableStateOf(emptyList<VaultClient.ShareLink>()) }
    var issuedLink by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    fun launchAction(failureMessage: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = failureMessage
            } finally {
                busy = false
            }
        }
    }

    suspend fun reload() {
        folders = client.folders()
        documents = if (sharedView) client.shared() else client.documents(currentFolder, activeQuery)
    }

    suspend fun reloadSharing(id: String) {
        grants = client.grants(id)
        links = client.links(id)
    }

    fun openFolder(id: String?) {
        launchAction("Không mở được thư mục") {
            currentFolder = id
            activeQuery = null
            query = ""
            reload()
        }
    }

    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launchAction("Không tải lên được. Giới hạn tệp là 10 MiB.") {
            client.upload(uri, currentFolder)
            activeQuery = null
            query = ""
            reload()
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = model.pendingDownload
        model.pendingDownload = null
        if (uri != null && bytes != null) launchAction("Không lưu được tệp") {
            client.save(uri, bytes)
            status = "Đã lưu tài liệu."
        }
    }

    LaunchedEffect(client) {
        launchAction("Không khôi phục được phiên") {
            signedIn = client.restore()
            if (signedIn) reload()
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Kho tài liệu KMA", style = MaterialTheme.typography.headlineSmall)
        TextButton(enabled = !busy, onClick = { openLink = true }) { Text("Mở liên kết chia sẻ") }
        if (!signedIn) {
            OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("Mật khẩu") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button(enabled = !busy, onClick = {
                launchAction("Đăng nhập thất bại") {
                    client.login(email, password)
                    password = ""
                    signedIn = true
                    reload()
                }
            }) { Text("Đăng nhập") }
            OutlinedButton(enabled = !busy, onClick = {
                launchAction("Không đăng ký được. Kiểm tra email và độ dài mật khẩu.") {
                    client.register(email, password)
                    status = "Đã tiếp nhận đăng ký. Bạn có thể đăng nhập."
                }
            }) { Text("Đăng ký") }
            TextButton(enabled = !busy, onClick = {
                launchAction("Không kết nối được máy chủ") { status = client.health() }
            }) { Text("Kiểm tra kết nối") }
        } else {
            val selected = folders.find { it.id == currentFolder }
            Text(if (sharedView) "Được chia sẻ với tôi" else selected?.name ?: "Thư mục gốc",
                style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = !busy, onClick = {
                launchAction("Không tải được danh sách") {
                    sharedView = !sharedView
                    reload()
                }
            }) { Text(if (sharedView) "Tài liệu của tôi" else "Được chia sẻ với tôi") }
            if (!sharedView && selected != null) {
                Row {
                    TextButton(onClick = { openFolder(selected.parentId) }) { Text("Thư mục cha") }
                    TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("Xóa thư mục") }
                }
            }
            if (!sharedView) {
                folders.filter { it.parentId == currentFolder }.forEach { folder ->
                    OutlinedButton(onClick = { openFolder(folder.id) }) { Text(folder.name) }
                }
                OutlinedTextField(folderName, { folderName = it }, label = { Text("Tên thư mục") }, singleLine = true)
                Button(enabled = !busy && folderName.isNotBlank(), onClick = {
                    launchAction("Không tạo được thư mục") {
                        client.createFolder(folderName, currentFolder)
                        folderName = ""
                        reload()
                    }
                }) { Text("Tạo thư mục") }
                OutlinedTextField(query, { query = it }, label = { Text("Tên tài liệu cần tìm") }, singleLine = true)
                Row {
                    TextButton(enabled = !busy, onClick = {
                        launchAction("Không tìm được tài liệu") {
                            activeQuery = query.trim().ifEmpty { null }
                            reload()
                        }
                    }) { Text("Tìm kiếm") }
                    OutlinedButton(enabled = !busy, onClick = { upload.launch(arrayOf("*/*")) }) { Text("Tải lên") }
                }
            }
            documents.forEach { document ->
                TextButton(onClick = {
                    launchAction("Không mở được tài liệu") {
                        selectedDocument = client.document(document.id)
                        documentName = document.name
                    }
                }) {
                    Text(document.name)
                }
            }
            TextButton(enabled = !busy, onClick = {
                launchAction("Không đăng xuất được") {
                    client.logout()
                    currentFolder = null
                    folders = emptyList()
                    documents = emptyList()
                    sharedView = false
                    signedIn = false
                }
            }) { Text("Đăng xuất") }
        }
        if (status.isNotEmpty()) Text(status)
    }

    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Xóa thư mục?") },
            text = { Text("Tài liệu và thư mục con cũng sẽ bị xóa khỏi danh sách.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val id = currentFolder ?: return@TextButton
                    val parent = folders.find { it.id == id }?.parentId
                    launchAction("Không xóa được thư mục") {
                        client.deleteFolder(id)
                        currentFolder = parent
                        reload()
                    }
                }) { Text("Xóa") }
            }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Hủy") } })
    }

    selectedDocument?.let { document ->
        var destination by remember(document.id) { mutableStateOf(document.folderId) }
        var chooseFolder by remember(document.id) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { selectedDocument = null }, title = { Text(document.name) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text("${document.size} byte")
                    if (document.permission != "VIEW") {
                        TextButton(onClick = {
                            selectedDocument = null
                            launchAction("Không tải xuống được tài liệu") {
                                model.pendingDownload = client.download(document.id)
                                save.launch(document.name)
                            }
                        }) { Text("Tải xuống") }
                    }
                    if (document.permission == "OWNER") {
                        Row {
                            TextButton(onClick = {
                                selectedDocument = null
                                launchAction("Không đọc được quyền chia sẻ") {
                                    reloadSharing(document.id)
                                    issuedLink = null
                                    sharingDocument = document
                                }
                            }) { Text("Chia sẻ") }
                            TextButton(onClick = {
                                selectedDocument = null
                                launchAction("Không đọc được lịch sử") { history = client.audit(document.id) }
                            }) { Text("Lịch sử") }
                        }
                        OutlinedTextField(documentName, { documentName = it }, label = { Text("Tên tài liệu") })
                        TextButton(onClick = { chooseFolder = !chooseFolder }) {
                            Text(folders.find { it.id == destination }?.name ?: "Thư mục gốc")
                        }
                        if (chooseFolder) {
                            TextButton(onClick = { destination = null; chooseFolder = false }) { Text("Thư mục gốc") }
                            folders.forEach { folder ->
                                TextButton(onClick = { destination = folder.id; chooseFolder = false }) { Text(folder.name) }
                            }
                        }
                        TextButton(onClick = {
                            selectedDocument = null
                            launchAction("Không cập nhật được tài liệu") {
                                client.update(document.id, documentName, destination)
                                reload()
                            }
                        }) { Text("Lưu tên và vị trí") }
                        TextButton(onClick = {
                            selectedDocument = null
                            launchAction("Không xóa được tài liệu") {
                                client.deleteDocument(document.id)
                                reload()
                            }
                        }) { Text("Xóa tài liệu") }
                    }
                }
            }, confirmButton = { TextButton(onClick = { selectedDocument = null }) { Text("Đóng") } })
    }

    if (openLink) {
        AlertDialog(onDismissRequest = { openLink = false; linkInput = "" }, title = { Text("Mở liên kết chia sẻ") },
            text = { OutlinedTextField(linkInput, { linkInput = it }, label = { Text("Dán liên kết") }) },
            confirmButton = {
                TextButton(enabled = linkInput.isNotBlank() && !busy, onClick = {
                    val value = linkInput
                    openLink = false
                    linkInput = ""
                    launchAction("Liên kết không hợp lệ hoặc đã hết hạn") { sharedLink = client.linkInfo(value) }
                }) { Text("Mở") }
            }, dismissButton = {
                TextButton(onClick = { openLink = false; linkInput = "" }) { Text("Hủy") }
            })
    }
    sharedLink?.let { link ->
        AlertDialog(onDismissRequest = { sharedLink = null }, title = { Text(link.name) },
            text = { Text("${link.size} byte · ${permissionLabel(link.permission)}") },
            confirmButton = {
                if (link.permission == "DOWNLOAD") TextButton(onClick = {
                    sharedLink = null
                    launchAction("Liên kết hoặc quyền tải không còn hiệu lực") {
                        model.pendingDownload = client.linkDownload(link.token)
                        save.launch(link.name)
                    }
                }) { Text("Tải xuống") }
            },
            dismissButton = { TextButton(onClick = { sharedLink = null }) { Text("Đóng") } })
    }
    sharingDocument?.let { document ->
        SharingDialog(document, grants, links, issuedLink, busy,
            onClose = { sharingDocument = null; issuedLink = null },
            onGrant = { recipient, permission ->
                launchAction("Không cập nhật được chia sẻ") {
                    client.grant(document.id, recipient, permission)
                    reloadSharing(document.id)
                }
            },
            onLink = { permission, minutes ->
                launchAction("Không tạo được liên kết") {
                    issuedLink = client.createLink(document.id, permission, minutes)
                    reloadSharing(document.id)
                }
            },
            onRevoke = { resource, id ->
                launchAction("Không thu hồi được quyền") {
                    client.revoke(document.id, resource, id)
                    issuedLink = null
                    reloadSharing(document.id)
                }
            },
            onSend = { value -> sendLink(context, value) })
    }
    history?.let { events ->
        AlertDialog(onDismissRequest = { history = null }, title = { Text("Lịch sử tài liệu") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    if (events.isEmpty()) Text("Chưa có sự kiện.")
                    events.forEach { event ->
                        Text("${event.action} · ${event.outcome}", style = MaterialTheme.typography.titleSmall)
                        Text(event.at)
                        if (event.actor.isNotBlank()) Text(event.actor, style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
            }, confirmButton = { TextButton(onClick = { history = null }) { Text("Đóng") } })
    }
}

private fun permissionLabel(permission: String) = if (permission == "VIEW") "Xem thông tin" else "Tải xuống"

private fun sendLink(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    context.startActivity(Intent.createChooser(send, "Chia sẻ liên kết"))
}
