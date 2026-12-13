package vn.kma.vault

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import org.json.JSONArray
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.*

interface VaultApi {
    @POST("api/auth/{action}")
    suspend fun auth(@Path("action") action: String, @Body body: RequestBody): Response<ResponseBody>

    @POST("api/auth/logout")
    suspend fun logout(@Header("Authorization") authorization: String): Response<Unit>

    @GET("api/folders")
    suspend fun folders(@Header("Authorization") authorization: String): ResponseBody

    @POST("api/folders")
    suspend fun createFolder(@Header("Authorization") authorization: String, @Body body: RequestBody): ResponseBody

    @DELETE("api/folders/{id}")
    suspend fun deleteFolder(@Header("Authorization") authorization: String, @Path("id") id: String)

    @GET("api/documents")
    suspend fun documents(@Header("Authorization") authorization: String,
                          @Query("folderId") folder: String?, @Query("query") query: String?): ResponseBody

    @Multipart
    @POST("api/documents")
    suspend fun upload(@Header("Authorization") authorization: String, @Query("folderId") folder: String?,
                       @Part file: MultipartBody.Part): ResponseBody

    @GET("api/documents/{id}/content")
    suspend fun download(@Header("Authorization") authorization: String, @Path("id") id: String): ResponseBody

    @PATCH("api/documents/{id}")
    suspend fun update(@Header("Authorization") authorization: String, @Path("id") id: String,
                       @Body body: RequestBody)

    @DELETE("api/documents/{id}")
    suspend fun deleteDocument(@Header("Authorization") authorization: String, @Path("id") id: String)

    @GET("api/documents/{id}")
    suspend fun document(@Header("Authorization") authorization: String, @Path("id") id: String): ResponseBody

    @GET("api/documents/shared")
    suspend fun shared(@Header("Authorization") authorization: String): ResponseBody

    @GET("api/documents/{id}/{resource}")
    suspend fun related(@Header("Authorization") authorization: String, @Path("id") id: String,
                        @Path("resource") resource: String): ResponseBody

    @POST("api/documents/{id}/{resource}")
    suspend fun share(@Header("Authorization") authorization: String, @Path("id") id: String,
                      @Path("resource") resource: String, @Body body: RequestBody): Response<ResponseBody>

    @DELETE("api/documents/{id}/{resource}/{shareId}")
    suspend fun revoke(@Header("Authorization") authorization: String, @Path("id") id: String,
                       @Path("resource") resource: String, @Path("shareId") shareId: String)

    @POST("api/shared/{operation}")
    suspend fun openLink(@Path("operation") operation: String, @Body body: RequestBody): ResponseBody

    @GET("api/admin/accounts")
    suspend fun adminAccounts(@Header("Authorization") authorization: String): ResponseBody

    @GET("api/admin/audit")
    suspend fun adminAudit(@Header("Authorization") authorization: String): ResponseBody

    @PATCH("api/admin/accounts/{id}")
    suspend fun setAccountLocked(@Header("Authorization") authorization: String,
                                 @Path("id") id: String, @Body body: RequestBody)
}

class VaultClient(context: Context) {
    private val baseUrl = BuildConfig.VAULT_BASE_URL
    private val api = Retrofit.Builder().baseUrl(baseUrl).build().create(VaultApi::class.java)
    private val store = SessionStore(context)
    private val resolver = context.contentResolver
    private val sessionLock = Mutex()
    private var accessToken: String? = null

    suspend fun register(email: String, password: String) {
        exchange("register", credentials(email, password))?.close()
    }

    suspend fun login(email: String, password: String) = withContext(Dispatchers.IO) {
        sessionLock.withLock { accept(exchange("login", credentials(email, password))) }
    }

    suspend fun restore(): Boolean = withContext(Dispatchers.IO) {
        sessionLock.withLock { accessToken != null || refresh() }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        sessionLock.withLock {
            if (accessToken != null || refresh()) {
                var response = api.logout(bearer())
                if (response.code() == 401) {
                    response.errorBody()?.close()
                    if (refresh()) response = api.logout(bearer())
                }
                response.errorBody()?.close()
                if (!response.isSuccessful && response.code() != 401) throw HttpException(response)
            }
            accessToken = null
            store.clear()
        }
    }

    suspend fun folders(): List<Folder> = authorized { token ->
        api.folders(token).use { body ->
            val json = org.json.JSONArray(body.string())
            (0 until json.length()).map { index ->
                val item = json.getJSONObject(index)
                Folder(item.getString("id"), item.getString("name"),
                    if (item.isNull("parentId")) null else item.getString("parentId"))
            }
        }
    }

    suspend fun createFolder(name: String, parent: String?) = authorized { token ->
        val data = JSONObject().put("name", name).put("parentId", parent ?: JSONObject.NULL)
        api.createFolder(token, jsonBody(data)).close()
    }

    suspend fun deleteFolder(id: String) = authorized { api.deleteFolder(it, id) }

    suspend fun documents(folder: String?, query: String?) = authorized { token ->
        parseList(api.documents(token, folder, query), ::document)
    }

    suspend fun shared() = authorized { parseList(api.shared(it), ::document) }

    suspend fun adminAccounts(): List<AdminAccount>? {
        return try {
            authorized { token ->
                parseList(api.adminAccounts(token)) {
                    AdminAccount(it.getString("id"), it.getString("email"),
                        it.getString("role"), it.getBoolean("locked"))
                }
            }
        } catch (failure: HttpException) {
            if (failure.code() != 403) throw failure
            failure.response()?.errorBody()?.close()
            null
        }
    }

    suspend fun adminAudit() = authorized { token ->
        parseList(api.adminAudit(token)) {
            AdminEvent(it.getString("at"), it.getString("action"), it.getString("outcome"),
                it.optString("actorId", "").takeUnless { value -> value == "null" },
                it.optString("subjectId", "").takeUnless { value -> value == "null" })
        }
    }

    suspend fun setAccountLocked(id: String, locked: Boolean) = authorized { token ->
        api.setAccountLocked(token, id, jsonBody(JSONObject().put("locked", locked)))
    }

    suspend fun document(id: String) = authorized { token ->
        api.document(token, id).use { document(JSONObject(it.string())) }
    }

    suspend fun grants(id: String) = authorized { token ->
        parseList(api.related(token, id, "grants")) {
            Grant(it.getString("id"), it.getString("email"), it.getString("permission"))
        }
    }

    suspend fun links(id: String) = authorized { token ->
        parseList(api.related(token, id, "links")) {
            ShareLink(it.getString("id"), it.getString("permission"), it.getLong("expiresAt"),
                it.getBoolean("revoked"))
        }
    }

    suspend fun audit(id: String) = authorized { token ->
        parseList(api.related(token, id, "audit")) {
            AuditEvent(it.getString("at"), it.getString("action"), it.getString("outcome"),
                if (it.isNull("linkId")) it.optString("actorId", "") else it.getString("linkId"))
        }
    }

    suspend fun grant(id: String, email: String, permission: String) = authorized { token ->
        share(token, id, "grants", JSONObject().put("email", email).put("permission", permission))?.close()
    }

    suspend fun createLink(id: String, permission: String, minutes: Int) = authorized { token ->
        val payload = JSONObject().put("permission", permission).put("minutes", minutes)
        val result = share(token, id, "links", payload) ?: error("Thiếu liên kết")
        result.use { baseUrl + "share.html#" + JSONObject(it.string()).getString("token") }
    }

    suspend fun revoke(id: String, resource: String, shareId: String) =
        authorized { api.revoke(it, id, resource, shareId) }

    suspend fun linkInfo(value: String) = withContext(Dispatchers.IO) {
        val token = value.trim().substringAfterLast('#')
        check(token.matches(Regex("[A-Za-z0-9_-]{43}"))) { "Liên kết không hợp lệ" }
        api.openLink("detail", jsonBody(JSONObject().put("token", token))).use {
            val item = JSONObject(it.string())
            LinkDocument(token, item.getString("name"), item.getLong("size"), item.getString("permission"))
        }
    }

    suspend fun linkDownload(token: String) = withContext(Dispatchers.IO) {
        api.openLink("content", jsonBody(JSONObject().put("token", token))).use { it.bytes() }
    }

    suspend fun preview(id: String) = authorized { token ->
        api.related(token, id, "preview").use { JSONObject(it.string()).getString("text") }
    }

    suspend fun linkPreview(token: String) = withContext(Dispatchers.IO) {
        api.openLink("preview", jsonBody(JSONObject().put("token", token))).use {
            JSONObject(it.string()).getString("text")
        }
    }

    private suspend fun share(token: String, id: String, resource: String, payload: JSONObject): ResponseBody? {
        val response = api.share(token, id, resource, jsonBody(payload))
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw HttpException(response)
        }
        return response.body()
    }

    private fun document(item: JSONObject) = Document(item.getString("id"), item.getString("name"),
        item.getLong("size"), item.getString("permission"),
        if (item.isNull("folderId")) null else item.getString("folderId"))

    private fun <T> parseList(body: ResponseBody, parse: (JSONObject) -> T): List<T> = body.use {
        val values = JSONArray(it.string())
        (0 until values.length()).map { index -> parse(values.getJSONObject(index)) }
    }

    suspend fun upload(uri: Uri, folder: String?) = authorized { token ->
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "tai-lieu"
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                check(result.size() + count <= 10 * 1024 * 1024) { "Tệp vượt quá 10 MiB" }
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        } ?: error("Không mở được tệp")
        val data = RequestBody.create(MediaType.parse("application/octet-stream"), bytes)
        api.upload(token, folder, MultipartBody.Part.createFormData("file", name, data)).close()
    }

    suspend fun download(id: String) = authorized { token -> api.download(token, id).use { it.bytes() } }

    suspend fun save(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val output = resolver.openOutputStream(uri, "wt") ?: error("Không mở được đích lưu")
        output.use { it.write(bytes) }
    }

    suspend fun update(id: String, name: String, folder: String?) = authorized { token ->
        api.update(token, id, jsonBody(JSONObject().put("name", name).put("folderId", folder ?: JSONObject.NULL)))
    }

    suspend fun deleteDocument(id: String) = authorized { api.deleteDocument(it, id) }

    private suspend fun <T> authorized(call: suspend (String) -> T): T = withContext(Dispatchers.IO) {
        sessionLock.withLock {
            check(accessToken != null || refresh()) { "Phiên đã hết hạn" }
            try {
                call(bearer())
            } catch (failure: HttpException) {
                if (failure.code() != 401 || !refresh()) throw failure
                call(bearer())
            }
        }
    }

    private suspend fun refresh(): Boolean {
        val previous = store.read() ?: return false
        return try {
            accept(exchange("refresh", JSONObject().put("refreshToken", previous)))
            true
        } catch (failure: HttpException) {
            if (failure.code() != 401) throw failure
            accessToken = null
            store.clear()
            false
        }
    }

    private fun accept(body: ResponseBody?) {
        val payload = body?.use { JSONObject(it.string()) } ?: error("Máy chủ thiếu phiên")
        store.write(payload.getString("refreshToken"))
        accessToken = payload.getString("accessToken")
    }

    private suspend fun exchange(action: String, data: JSONObject): ResponseBody? {
        val response = api.auth(action, jsonBody(data))
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw HttpException(response)
        }
        return response.body()
    }

    private fun bearer() = "Bearer ${checkNotNull(accessToken)}"
    private fun jsonBody(data: JSONObject) = RequestBody.create(MediaType.parse("application/json"), data.toString())

    private fun credentials(email: String, password: String) =
        JSONObject().put("email", email).put("password", password)

    data class Folder(val id: String, val name: String, val parentId: String?)
    data class Document(val id: String, val name: String, val size: Long, val permission: String, val folderId: String?)
    data class Grant(val id: String, val email: String, val permission: String)
    data class ShareLink(val id: String, val permission: String, val expiresAt: Long, val revoked: Boolean)
    data class AuditEvent(val at: String, val action: String, val outcome: String, val actor: String)
    data class LinkDocument(val token: String, val name: String, val size: Long, val permission: String)
    data class AdminAccount(val id: String, val email: String, val role: String, val locked: Boolean)
    data class AdminEvent(val at: String, val action: String, val outcome: String,
                          val actorId: String?, val subjectId: String?)
}
