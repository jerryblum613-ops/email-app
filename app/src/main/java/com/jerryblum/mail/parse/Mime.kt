package com.jerryblum.mail.parse

import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

data class Address(val name: String, val email: String) {
    /** Written so [Addresses.parse] reads it back, whatever the name contains. */
    override fun toString() = when {
        name.isBlank() || name == email -> email
        name.any { it in ",;<>\"@()\\" } -> "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\" <$email>"
        else -> "$name <$email>"
    }
}

object Addresses {
    private val one = Regex("""\s*(?:"((?:[^"\\]|\\.)*)"|([^<",]*?))\s*<([^<>\s]+@[^<>\s]+)>\s*|\s*([^\s<>,;"]+@[^\s<>,;"]+)\s*""")

    fun parse(header: String): List<Address> = one.findAll(header).map {
        val g = it.groupValues
        if (g[4].isNotEmpty()) Address("", g[4])
        else Address(g[1].replace(Regex("""\\(.)"""), "$1").ifEmpty { g[2] }.trim(), g[3])
    }.toList()

    /** Splits typed text into complete addresses and whatever is left over. */
    fun split(text: String): Pair<List<Address>, String> {
        val good = one.findAll(text).filter { m -> parse(m.value).all { isValid(it.email) } }.toList()
        val rest = good.asReversed().fold(text) { t, m -> t.replaceRange(m.range, " , ") }
        return good.flatMap { parse(it.value) } to rest.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    fun isValid(email: String) = Regex("""[^\s@<>,;"]+@[^\s@<>,;"]+\.[^\s@<>,;".]{2,}""").matches(email)
}

class Part(val name: String, val mime: String, val size: Long, val open: () -> InputStream)

/** Writes an RFC 5322 message. Attachments stream straight from disk. */
class Outgoing(
    val from: Address,
    val to: List<Address>,
    val cc: List<Address>,
    val bcc: List<Address>,
    val subject: String,
    val text: String,
    val html: String?,
    val inReplyTo: String,
    val references: String,
    val parts: List<Part>,
    private val boundary: String = "mail-" + java.util.UUID.randomUUID().toString().replace("-", ""),
) {
    fun write(out: OutputStream) {
        fun line(s: String = "") = out.write((s + "\r\n").toByteArray(Charsets.UTF_8))
        line("From: ${format(from)}")
        if (to.isNotEmpty()) line("To: ${list(to)}")
        if (cc.isNotEmpty()) line("Cc: ${list(cc)}")
        if (bcc.isNotEmpty()) line("Bcc: ${list(bcc)}")
        line("Subject: ${encode(subject)}")
        if (inReplyTo.isNotEmpty()) line("In-Reply-To: ${safe(inReplyTo)}")
        if (references.isNotEmpty()) line("References: ${safe(references).split(Regex("\\s+")).joinToString("\r\n ")}")
        line("MIME-Version: 1.0")
        val mixed = parts.isNotEmpty()
        if (mixed) {
            line("Content-Type: multipart/mixed; boundary=\"$boundary\"")
            line(); line("--$boundary")
        }
        if (html == null) {
            body("text/plain", text, ::line, out)
        } else {
            val alt = "$boundary-alt"
            line("Content-Type: multipart/alternative; boundary=\"$alt\"")
            line(); line("--$alt")
            body("text/plain", text, ::line, out)
            line("--$alt")
            body("text/html", html, ::line, out)
            line("--$alt--")
        }
        parts.forEach { p ->
            line("--$boundary")
            line("Content-Type: ${safe(p.mime).ifEmpty { "application/octet-stream" }}")
            line("Content-Disposition: attachment; ${filename(p.name)}")
            line("Content-Transfer-Encoding: base64")
            line()
            encoded(out) { sink -> p.open().use { it.copyTo(sink) } }
            line()
        }
        if (mixed) line("--$boundary--")
    }

    private fun body(type: String, content: String, line: (String) -> Unit, out: OutputStream) {
        line("Content-Type: $type; charset=UTF-8")
        line("Content-Transfer-Encoding: base64")
        line("")
        encoded(out) { it.write(content.toByteArray(Charsets.UTF_8)) }
        line("")
    }

    private fun encoded(out: OutputStream, block: (OutputStream) -> Unit) {
        val keepOpen = object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = Unit
        }
        Base64.getMimeEncoder().wrap(keepOpen).use(block)
    }

    companion object {
        /** Header values can never carry a line break, so nothing typed can add a header. */
        private fun safe(s: String) = s.replace(Regex("[\\r\\n\\u0000]+"), " ").trim()
        private fun list(a: List<Address>) = a.joinToString(",\r\n ") { format(it) }
        fun format(a: Address) = if (a.name.isBlank()) "<${safe(a.email)}>" else {
            val n = safe(a.name)
            val shown = if (n.all { it.code in 32..126 }) "\"" + n.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else encode(n)
            "$shown <${safe(a.email)}>"
        }

        fun encode(value: String): String {
            val s = safe(value)
            if (s.all { it.code in 32..126 }) return s
            val words = mutableListOf<String>()
            var chunk = StringBuilder()
            var bytes = 0
            s.codePoints().forEach { cp ->
                val c = String(Character.toChars(cp))
                val n = c.toByteArray(Charsets.UTF_8).size
                if (bytes + n > 42) { words += chunk.toString(); chunk = StringBuilder(); bytes = 0 }
                chunk.append(c); bytes += n
            }
            words += chunk.toString()
            return words.joinToString("\r\n ") { "=?UTF-8?B?" + Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) + "?=" }
        }

        private fun filename(name: String): String {
            val n = safe(name).replace("\"", "'").replace("\\", "_")
            if (n.all { it.code in 32..126 }) return "filename=\"$n\""
            val pct = n.toByteArray(Charsets.UTF_8).joinToString("") { b ->
                val c = b.toInt() and 0xff
                if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-._")) c.toChar().toString() else "%%%02X".format(c)
            }
            return "filename*=UTF-8''$pct"
        }
    }
}
