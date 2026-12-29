package com.jerryblum.mail.data

import com.jerryblum.mail.parse.Addresses
import com.jerryblum.mail.parse.CleanBody
import com.jerryblum.mail.parse.Codes
import com.jerryblum.mail.parse.Html
import com.jerryblum.mail.parse.OrderInfo
import com.jerryblum.mail.parse.Orders
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneId

/** Everything the app learns from one Gmail message. */
class Converted(
    val message: MessageEntity,
    val body: BodyEntity,
    val attachments: List<AttachmentEntity>,
    val code: CodeEntity?,
    val order: OrderInfo?,
)

object Convert {
    fun message(m: RemoteMessage, zone: ZoneId = ZoneId.systemDefault()): Converted {
        val root = m.payload ?: RemotePart()
        var plain: String? = null
        var html: String? = null
        val files = mutableListOf<AttachmentEntity>()

        fun walk(p: RemotePart) {
            val data = p.body.data
            val isFile = p.filename.isNotEmpty() || (p.body.attachmentId != null && !p.mimeType.startsWith("multipart/"))
            when {
                isFile -> files += AttachmentEntity(
                    key = "${m.id}/${p.partId}",
                    messageId = m.id,
                    remoteId = p.body.attachmentId.orEmpty(),
                    name = p.filename.ifEmpty { "Attachment" },
                    mime = p.mimeType,
                    size = p.body.size,
                    cid = p.header("Content-ID").trim('<', '>', ' ').ifEmpty { null },
                )
                data != null && p.mimeType == "text/html" -> html = (html ?: "") + text(p, data)
                data != null && p.mimeType.startsWith("text/") -> plain = (plain?.plus("\n") ?: "") + text(p, data)
            }
            p.parts.forEach(::walk)
        }
        walk(root)

        val doc = html?.let(Html::parse)
        val clean = doc?.let(Html::clean) ?: CleanBody(plain.orEmpty().replace("\r\n", "\n").trim(), null, 0)
        // An embedded picture belongs in the message, not in the list of attachments.
        val shown = files.map { f -> if (f.cid != null && html?.contains("cid:${f.cid}") == true) f else f.copy(cid = null) }

        val from = Addresses.parse(root.header("From")).firstOrNull()
        val fromEmail = from?.email.orEmpty()
        val fromName = from?.name?.ifEmpty { null } ?: fromEmail.ifEmpty { "Unknown sender" }
        val subject = root.header("Subject").trim()
        val date = m.internalDate.toLongOrNull() ?: 0
        val sent = "SENT" in m.labelIds
        val bulk = root.header("List-Unsubscribe").isNotEmpty() || root.header("Precedence").lowercase() in setOf("bulk", "list")

        val code = if (sent) null else Codes.find(subject, clean.text)
        val day = Instant.ofEpochMilli(date).atZone(zone).toLocalDate()
        val order = if (sent || code != null) null else Orders.find(subject, fromName, fromEmail, clean.text, doc, day)
        val section = when {
            code != null -> Section.CODES
            order != null -> Section.ORDERS
            m.labelIds.any { it == "CATEGORY_PROMOTIONS" || it == "CATEGORY_SOCIAL" || it == "CATEGORY_FORUMS" } -> Section.OTHER
            "IMPORTANT" in m.labelIds || "STARRED" in m.labelIds -> Section.IMPORTANT
            !bulk && "CATEGORY_UPDATES" !in m.labelIds -> Section.IMPORTANT
            else -> Section.OTHER
        }
        return Converted(
            message = MessageEntity(
                id = m.id, threadId = m.threadId, fromName = fromName, fromEmail = fromEmail,
                replyTo = root.header("Reply-To"), to = root.header("To"), cc = root.header("Cc"),
                date = date, subject = subject,
                snippet = clean.text.take(400).replace(Regex("\\s+"), " ").trim().take(160).ifEmpty { m.snippet },
                labels = labels(m.labelIds), rfcId = root.header("Message-ID"), references = root.header("References"),
                bulk = bulk, section = section,
            ),
            body = BodyEntity(m.id, clean.text, clean.html, clean.trackers),
            attachments = shown,
            code = code?.let { CodeEntity(m.id, m.threadId, it, Orders.merchant(fromName, fromEmail), date) },
            order = order,
        )
    }

    fun labels(ids: Collection<String>) = ids.joinToString(" ", " ", " ")

    private fun text(p: RemotePart, data: String): String {
        val bytes = Gmail.decode(data)
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            val name = Regex("charset=\"?([^\";\\s]+)", RegexOption.IGNORE_CASE).find(p.header("Content-Type"))?.groupValues?.get(1)
            String(bytes, runCatching { charset(name!!) }.getOrDefault(Charsets.ISO_8859_1))
        }
    }
}
