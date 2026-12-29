package com.jerryblum.mail.data

import com.jerryblum.mail.parse.Outgoing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException

@Serializable data class Profile(val emailAddress: String, val historyId: String)
@Serializable data class Ref(val id: String, val threadId: String = "")
@Serializable data class ThreadList(val threads: List<Ref> = emptyList(), val nextPageToken: String? = null)
@Serializable data class RemoteThread(val id: String, val messages: List<RemoteMessage> = emptyList())
@Serializable data class RemoteMessage(
    val id: String,
    val threadId: String,
    val labelIds: List<String> = emptyList(),
    val snippet: String = "",
    val internalDate: String = "0",
    val payload: RemotePart? = null,
)
@Serializable data class RemotePart(
    val partId: String = "",
    val mimeType: String = "",
    val filename: String = "",
    val headers: List<Header> = emptyList(),
    val body: RemoteBody = RemoteBody(),
    val parts: List<RemotePart> = emptyList(),
) {
    fun header(name: String) = headers.firstOrNull { it.name.equals(name, true) }?.value.orEmpty()
}
@Serializable data class Header(val name: String, val value: String)
@Serializable data class RemoteBody(val attachmentId: String? = null, val size: Long = 0, val data: String? = null)
@Serializable data class HistoryList(val history: List<History> = emptyList(), val nextPageToken: String? = null, val historyId: String = "")
@Serializable data class History(
    val messagesAdded: List<MessageChange> = emptyList(),
    val messagesDeleted: List<MessageChange> = emptyList(),
    val labelsAdded: List<MessageChange> = emptyList(),
    val labelsRemoved: List<MessageChange> = emptyList(),
)
@Serializable data class MessageChange(val message: RemoteMessage, val labelIds: List<String> = emptyList())

class GmailError(val status: Int, message: String) : Exception(message)
class SignInNeeded : Exception("Sign in needed")

interface TokenSource {
    suspend fun token(): String
    suspend fun invalidate(token: String)
}

/** The few Gmail calls the app makes. There is no permanent delete here on purpose. */
class Gmail(
    private val http: OkHttpClient,
    private val tokens: TokenSource,
    private val base: String = "https://gmail.googleapis.com",
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val jsonType = "application/json".toMediaType()

    /** A cut-off answer is a connection problem, not a crash. */
    private inline fun <reified T> read(text: String): T = try {
        json.decodeFromString<T>(text)
    } catch (e: SerializationException) {
        throw IOException("Incomplete answer from Gmail", e)
    }

    suspend fun profile(): Profile = read(get("profile"))

    suspend fun threads(query: String, max: Int, page: String? = null): ThreadList =
        read(get("threads", "q" to query, "maxResults" to max.toString(), "pageToken" to page))

    suspend fun thread(id: String): RemoteThread = read(get("threads/$id", "format" to "full"))

    suspend fun message(id: String): RemoteMessage = read(get("messages/$id", "format" to "full"))

    suspend fun history(since: String, page: String?): HistoryList =
        read(get("history", "startHistoryId" to since, "maxResults" to "500", "pageToken" to page))

    suspend fun attachment(messageId: String, id: String): ByteArray =
        decode(read<RemoteBody>(get("messages/$messageId/attachments/$id")).data.orEmpty())

    suspend fun modify(threadId: String, add: List<String>, remove: List<String>) {
        val body = buildJsonObject {
            putJsonArray("addLabelIds") { add.forEach { add(it) } }
            putJsonArray("removeLabelIds") { remove.forEach { add(it) } }
        }
        call(url("threads/$threadId/modify"), body.toString().toRequestBody(jsonType))
    }

    suspend fun trash(threadId: String) { call(url("threads/$threadId/trash"), ByteArray(0).toRequestBody()) }
    suspend fun untrash(threadId: String) { call(url("threads/$threadId/untrash"), ByteArray(0).toRequestBody()) }

    /**
     * Sends once. It is never retried here, because a dropped connection does not reveal
     * whether Gmail already accepted the message.
     */
    suspend fun send(mail: Outgoing, threadId: String?): Ref {
        val boundary = "upload-" + java.util.UUID.randomUUID()
        val meta = buildJsonObject { if (threadId != null) put("threadId", threadId) }.toString()
        val body = object : RequestBody() {
            override fun contentType() = "multipart/related; boundary=\"$boundary\"".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n")
                sink.writeUtf8("--$boundary\r\nContent-Type: message/rfc822\r\n\r\n")
                mail.write(sink.outputStream())
                sink.writeUtf8("\r\n--$boundary--\r\n")
            }
        }
        val url = "$base/upload/gmail/v1/users/me/messages/send?uploadType=multipart".toHttpUrl()
        return read(once(url, body, tokens.token()))
    }

    private fun url(path: String, vararg query: Pair<String, String?>) =
        "$base/gmail/v1/users/me/$path".toHttpUrl().newBuilder().apply {
            query.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
        }.build()

    private suspend fun get(path: String, vararg query: Pair<String, String?>) = call(url(path, *query), null)

    private suspend fun call(url: okhttp3.HttpUrl, body: RequestBody?): String {
        var renewed = false
        var attempt = 0
        while (true) {
            val token = tokens.token()
            try {
                return once(url, body, token)
            } catch (e: GmailError) {
                if (e.status == 401 && !renewed) {
                    renewed = true
                    tokens.invalidate(token)
                    continue
                }
                if (e.status == 401) throw SignInNeeded()
                val busy = e.status == 429 || e.status >= 500 || (e.status == 403 && "ateLimit" in e.message.orEmpty())
                if (!busy || attempt >= 4) throw e
                delay((500L shl attempt) + (0..250).random())
                attempt++
            }
        }
    }

    private suspend fun once(url: okhttp3.HttpUrl, body: RequestBody?, token: String): String = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply { if (body != null) post(body) }.build()
        http.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw GmailError(r.code, text.take(800))
            text
        }
    }

    companion object {
        fun decode(data: String): ByteArray = java.util.Base64.getUrlDecoder().decode(data.trimEnd('='))
    }
}

/** Runs the block and turns any ordinary failure into null, but never swallows cancellation. */
suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: IOException) {
    null
} catch (_: GmailError) {
    null
}
