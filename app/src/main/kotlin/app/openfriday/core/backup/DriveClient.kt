package app.openfriday.core.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Minimal Google Drive v3 REST client for the hidden appDataFolder. */
@Singleton
class DriveClient @Inject constructor() {
    private val http = app.openfriday.core.Http.builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable data class DriveFile(val id: String, val name: String, val createdTime: String? = null, val size: String? = null) {
        val createdAtMillis: Long get() = createdTime?.let { Instant.parse(it).toEpochMilli() } ?: 0L
    }

    @Serializable private data class FileList(val files: List<DriveFile> = emptyList(), val nextPageToken: String? = null)

    class DriveAuthException : IOException("Google Drive access was revoked or expired")

    suspend fun list(token: String): List<DriveFile> = withContext(Dispatchers.IO) {
        val out = mutableListOf<DriveFile>()
        var page: String? = null
        do {
            val url = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder" +
                "&fields=nextPageToken,files(id,name,createdTime,size)&orderBy=createdTime%20desc&pageSize=1000" +
                (page?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
            val body = execute(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
            val list = json.decodeFromString(FileList.serializer(), body.decodeToString())
            out += list.files
            page = list.nextPageToken
        } while (page != null)
        out
    }

    suspend fun upload(token: String, name: String, data: ByteArray): DriveFile = withContext(Dispatchers.IO) {
        val meta = """{"name":"$name","parents":["appDataFolder"]}"""
        val multipart = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(meta.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addPart(data.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,createdTime,size")
            .header("Authorization", "Bearer $token")
            .post(multipart)
            .build()
        json.decodeFromString(DriveFile.serializer(), execute(req).decodeToString())
    }

    suspend fun download(token: String, id: String): ByteArray = withContext(Dispatchers.IO) {
        execute(
            Request.Builder().url("https://www.googleapis.com/drive/v3/files/$id?alt=media")
                .header("Authorization", "Bearer $token").build(),
        )
    }

    suspend fun delete(token: String, id: String) = withContext(Dispatchers.IO) {
        execute(
            Request.Builder().url("https://www.googleapis.com/drive/v3/files/$id")
                .header("Authorization", "Bearer $token").delete().build(),
        )
        Unit
    }

    private fun execute(req: Request): ByteArray = http.newCall(req).execute().use { resp ->
        if (resp.code == 401 || resp.code == 403) throw DriveAuthException()
        if (!resp.isSuccessful) throw IOException("Drive error ${resp.code}")
        resp.body?.bytes() ?: ByteArray(0)
    }
}
