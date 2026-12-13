package vn.kma.vault

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.lifecycle.AndroidViewModel

class MainActivity : ComponentActivity() {
    private val model by viewModels<VaultViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = vaultColors) { VaultScreen(model) } }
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
    var textPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var documentName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var documentToDelete by remember { mutableStateOf<VaultClient.Document?>(null) }
    var sharedView by remember { mutableStateOf(false) }
    var openLink by remember { mutableStateOf(false) }
    var linkInput by remember { mutableStateOf("") }
    var sharedLink by remember { mutableStateOf<VaultClient.LinkDocument?>(null) }
    var sharingDocument by remember { mutableStateOf<VaultClient.Document?>(null) }
    var history by remember { mutableStateOf<List<VaultClient.AuditEvent>?>(null) }
    var grants by remember { mutableStateOf(emptyList<VaultClient.Grant>()) }
    var links by remember { mutableStateOf(emptyList<VaultClient.ShareLink>()) }
    var issuedLink by remember { mutableStateOf<String?>(null) }
    var adminAccounts by remember { mutableStateOf<List<VaultClient.AdminAccount>?>(null) }
    val context = LocalContext.current
    val clipboard = remember(context) { checkNotNull(context.getSystemService(ClipboardManager::class.java)) }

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

    suspend fun enterSession() {
        adminAccounts = client.adminAccounts()
        signedIn = true
        if (adminAccounts == null) reload()
    }

    fun signOut() {
        launchAction("Không đăng xuất được") {
            client.logout()
            signedIn = false
            adminAccounts = null
            currentFolder = null
            folders = emptyList()
            documents = emptyList()
            query = ""
            activeQuery = null
            sharedView = false
        }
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
            status = "Đã tải tài liệu lên."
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
            if (client.restore()) enterSession()
        }
    }

    val accounts = adminAccounts
    if (signedIn && accounts != null) {
        AdminPanel(client, accounts, signingOut = busy, sessionStatus = status,
            onSignOut = ::signOut, onAccounts = { adminAccounts = it })
        return
    }

    var showUpload by remember { mutableStateOf(false) }
    var createFolder by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var registering by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }

    val selected = folders.find { it.id == currentFolder }
    val folderTitle = selected?.name ?: "Thư mục gốc"
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            if (signedIn) Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Kho tài liệu", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Box {
                        TextButton(onClick = { showMenu = true }) { Text("Tùy chọn") }
                        DropdownMenu(showMenu, { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Mở liên kết chia sẻ") }, onClick = {
                                showMenu = false
                                openLink = true
                            })
                            if (!sharedView && selected != null) DropdownMenuItem(text = { Text("Xóa thư mục") }, onClick = {
                                showMenu = false
                                confirmDelete = true
                            })
                            DropdownMenuItem(text = { Text("Đăng xuất") }, enabled = !busy, onClick = {
                                showMenu = false
                                signOut()
                            })
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (signedIn && !sharedView) Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(enabled = !busy, onClick = { createFolder = true }) { Text("Tạo thư mục") }
                    Button(enabled = !busy, onClick = { showUpload = true }, modifier = Modifier.weight(1f)) {
                        Text("Tải lên")
                    }
                }
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!signedIn) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)
                ) {
                    Text("Kho tài liệu KMA", style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(if (registering) "Tạo tài khoản" else "Đăng nhập vào kho",
                        style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(),
                        label = { Text("Mật khẩu") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showPassword = !showPassword }) {
                                Text(if (showPassword) "Ẩn" else "Hiện")
                            }
                        },
                        supportingText = if (registering) ({ Text("Ít nhất 10 ký tự") }) else null)
                    Button(enabled = !busy && email.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (registering) launchAction("Không đăng ký được. Hãy kiểm tra email và mật khẩu.") {
                                client.register(email.trim(), password)
                                registering = false
                                status = "Đã tiếp nhận đăng ký. Bạn có thể đăng nhập."
                            } else launchAction("Đăng nhập thất bại. Kiểm tra email và mật khẩu, rồi thử lại.") {
                                client.login(email.trim(), password)
                                password = ""
                                showPassword = false
                                enterSession()
                            }
                        }) { Text(if (registering) "Đăng ký" else "Đăng nhập") }
                    TextButton(enabled = !busy, onClick = { registering = !registering; status = "" }) {
                        Text(if (registering) "Đã có tài khoản? Đăng nhập" else "Tạo tài khoản")
                    }
                    HorizontalDivider()
                    TextButton(enabled = !busy, onClick = { openLink = true }) { Text("Mở liên kết chia sẻ") }
                    VaultStatus(status)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to "Của tôi", true to "Được chia sẻ").forEach { (shared, label) ->
                        FilterChip(selected = sharedView == shared, enabled = !busy, label = { Text(label) },
                            onClick = {
                                if (shared != sharedView) launchAction("Không tải được danh sách") {
                                    sharedView = shared
                                    reload()
                                }
                            })
                    }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        if (!sharedView && selected != null) {
                            TextButton(enabled = !busy, onClick = { openFolder(selected.parentId) }) {
                                Text("‹  Thư mục cha")
                            }
                        }
                        Text(if (sharedView) "Được chia sẻ với tôi" else folderTitle,
                            style = MaterialTheme.typography.headlineSmall)
                    }
                    if (!sharedView) item {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                            label = { Text("Tìm theo tên tài liệu") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                launchAction("Không tìm được tài liệu") {
                                    activeQuery = query.trim().ifEmpty { null }
                                    reload()
                                }
                            }),
                            trailingIcon = {
                                TextButton(enabled = !busy, onClick = {
                                    launchAction("Không tìm được tài liệu") {
                                        activeQuery = query.trim().ifEmpty { null }
                                        reload()
                                    }
                                }) { Text("Tìm") }
                            })
                    }
                    if (status.isNotEmpty()) item { VaultStatus(status) }
                    val visibleFolders = if (sharedView || activeQuery != null) emptyList()
                        else folders.filter { it.parentId == currentFolder }
                    items(visibleFolders, key = { it.id }) { folder ->
                        VaultRow(folder.name, "Thư mục", "📁", !busy) { openFolder(folder.id) }
                    }
                    items(documents, key = { it.id }) { document ->
                        val size = android.text.format.Formatter.formatShortFileSize(context, document.size)
                        VaultRow(document.name, "$size · ${documentAccess(document.permission)}", "📄", !busy) {
                            launchAction("Không mở được tài liệu") {
                                selectedDocument = client.document(document.id)
                                documentName = document.name
                            }
                        }
                    }
                    if (!busy && documents.isEmpty() && visibleFolders.isEmpty() && status.isEmpty()) item {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (activeQuery != null && !sharedView) "Không tìm thấy tài liệu"
                                    else if (sharedView) "Chưa có tài liệu được chia sẻ" else "Thư mục này đang trống",
                                    style = MaterialTheme.typography.titleMedium)
                                if (!sharedView && activeQuery == null)
                                    Text("Bấm Tải lên để chọn tệp trên thiết bị.")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showUpload) AlertDialog(
        onDismissRequest = { showUpload = false },
        title = { Text("Tải lên") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Lưu vào $folderTitle")
                Text("Chọn tệp tối đa 10 MiB. Nếu mục Gần đây trống, mở menu ☰ rồi chọn Downloads.")
            }
        },
        confirmButton = {
            Button(onClick = { showUpload = false; upload.launch(arrayOf("*/*")) }) { Text("Chọn tệp") }
        },
        dismissButton = { TextButton(onClick = { showUpload = false }) { Text("Hủy") } }
    )

    if (createFolder) AlertDialog(
        onDismissRequest = { createFolder = false; folderName = "" },
        title = { Text("Tạo thư mục") },
        text = {
            OutlinedTextField(folderName, { folderName = it }, Modifier.fillMaxWidth(),
                label = { Text("Tên thư mục") }, singleLine = true)
        },
        confirmButton = {
            Button(enabled = folderName.isNotBlank(), onClick = {
                val name = folderName.trim()
                createFolder = false
                folderName = ""
                launchAction("Không tạo được thư mục") {
                    client.createFolder(name, currentFolder)
                    reload()
                    status = "Đã tạo thư mục."
                }
            }) { Text("Tạo") }
        },
        dismissButton = { TextButton(onClick = { createFolder = false; folderName = "" }) { Text("Hủy") } }
    )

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
                    if (canPreview(document.name, document.size)) {
                        FilledTonalButton(onClick = {
                            selectedDocument = null
                            launchAction("Không xem được tệp. Kiểm tra quyền và định dạng UTF-8.") {
                                textPreview = document.name to client.preview(document.id)
                            }
                        }) { Text("Xem nội dung") }
                    } else if (document.permission == "VIEW") {
                        Text("Xem trực tiếp hỗ trợ tệp TXT UTF-8 tối đa 256 KiB.")
                    }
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
                            documentToDelete = document
                        }) { Text("Xóa tài liệu") }
                    }
                }
            }, confirmButton = { TextButton(onClick = { selectedDocument = null }) { Text("Đóng") } })
    }

    documentToDelete?.let { document ->
        AlertDialog(
            onDismissRequest = { documentToDelete = null },
            title = { Text("Xóa tài liệu?") },
            text = { Text("Tệp ${document.name} sẽ biến mất khỏi danh sách. Các liên kết chia sẻ sẽ hết hiệu lực.") },
            confirmButton = {
                TextButton(onClick = {
                    documentToDelete = null
                    launchAction("Không xóa được tài liệu") {
                        client.deleteDocument(document.id)
                        reload()
                        status = "Đã xóa tài liệu."
                    }
                }) { Text("Xóa", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { documentToDelete = null }) { Text("Hủy") } }
        )
    }

    if (openLink) {
        AlertDialog(onDismissRequest = { openLink = false; linkInput = "" }, title = { Text("Mở liên kết chia sẻ") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(linkInput, { linkInput = it }, Modifier.fillMaxWidth(),
                        label = { Text("Dán liên kết") })
                    TextButton(onClick = {
                        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                            ?.text?.let { linkInput = it.toString().trim() }
                    }) { Text("Dán từ bộ nhớ tạm") }
                }
            },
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
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${link.size} byte · ${permissionLabel(link.permission)}")
                    if (canPreview(link.name, link.size)) {
                        FilledTonalButton(onClick = {
                            sharedLink = null
                            launchAction("Không xem được tệp. Kiểm tra hiệu lực link và định dạng UTF-8.") {
                                textPreview = link.name to client.linkPreview(link.token)
                            }
                        }) { Text("Xem nội dung") }
                    } else if (link.permission == "VIEW") {
                        Text("Xem trực tiếp hỗ trợ tệp TXT UTF-8 tối đa 256 KiB.")
                    }
                }
            },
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
    textPreview?.let { (name, content) ->
        AlertDialog(
            onDismissRequest = { textPreview = null },
            title = { Text(name) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text(content.removePrefix("\uFEFF").ifEmpty { "Tệp văn bản trống." })
                }
            },
            confirmButton = { TextButton(onClick = { textPreview = null }) { Text("Đóng") } }
        )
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
            onCopy = { value ->
                val clip = ClipData.newPlainText("Liên kết tài liệu", value)
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                clipboard.setPrimaryClip(clip)
            })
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

private val vaultColors = lightColorScheme(
    primary = Color(0xFF145D55),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDECE4),
    onPrimaryContainer = Color(0xFF123E38),
    background = Color(0xFFF5F8F6),
    onBackground = Color(0xFF192824),
    surface = Color(0xFFF9FCFA),
    onSurface = Color(0xFF192824),
    surfaceVariant = Color(0xFFE2EDE8),
    onSurfaceVariant = Color(0xFF42534C),
    outline = Color(0xFF6E8078),
)

@Composable
private fun VaultStatus(status: String) {
    if (status.isNotEmpty()) Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(status, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun VaultRow(title: String, subtitle: String, badge: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Text(badge) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.titleLarge)
        }
    }
}

private fun documentAccess(permission: String) = when (permission) {
    "OWNER" -> "Của tôi"
    "VIEW" -> "Chỉ xem"
    else -> "Có thể tải xuống"
}

private fun canPreview(name: String, size: Long) =
    name.endsWith(".txt", ignoreCase = true) && size <= 256 * 1024

private fun permissionLabel(permission: String) = if (permission == "VIEW") "Chỉ xem" else "Tải xuống"

