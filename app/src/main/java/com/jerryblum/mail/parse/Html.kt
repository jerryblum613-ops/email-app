package com.jerryblum.mail.parse

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/** A message body made safe to show: no scripts, forms, frames or tracking pixels. */
data class CleanBody(val text: String, val html: String?, val trackers: Int)

object Html {
    const val INLINE_HOST = "inline.mail.invalid"

    private val trackerHosts = Regex(
        """(^|\.)(list-manage\.com|mailtrack\.io|mailfoogae\.appspot\.com|yesware\.com|getnotify\.com|bananatag\.com|mixmax\.com|streak\.com|sidekickopen\d*\.com|hubspotemail\.net|google-analytics\.com|doubleclick\.net|emltrk\.com|litmus\.com|superhuman\.com|mandrillapp\.com|pstmrk\.it|track\.customer\.io|awstrack\.me|demdex\.net|omtrdc\.net|scorecardresearch\.com|facebook\.com)$""",
        RegexOption.IGNORE_CASE,
    )
    private val trackerPaths = Regex(
        """/(wf/open|track/open|open\.aspx|e/o/|trk/open|o\.gif|open\.gif|pixel(\.gif|\.png|/|\?)|beacon|/imp\?|email/open|trackopen)""",
        RegexOption.IGNORE_CASE,
    )

    fun isTracker(url: String): Boolean {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':')
        return trackerHosts.containsMatchIn(host) || trackerPaths.containsMatchIn(url)
    }

    fun parse(html: String): Document = Jsoup.parse(html)

    fun clean(doc: Document): CleanBody {
        val copy = doc.clone()
        var trackers = 0
        copy.select("img").forEach { img ->
            val src = img.attr("src").trim()
            when {
                src.startsWith("cid:", true) -> img.attr("src", "https://$INLINE_HOST/" + src.drop(4).trim('<', '>'))
                src.startsWith("data:image/", true) -> Unit
                !src.startsWith("http", true) -> img.remove()
                isTiny(img) || isHidden(img) || isTracker(src) -> { trackers++; img.remove() }
                else -> img.attr("src", src.replaceFirst(Regex("^http:", RegexOption.IGNORE_CASE), "https:"))
            }
            img.removeAttr("srcset")
        }
        copy.select("script,noscript,iframe,frame,object,embed,form,input,button,select,textarea,link,base,meta,audio,video,svg,math,template").forEach {
            if (it.normalName() == "form") it.unwrap() else it.remove()
        }
        copy.allElements.forEach { el ->
            el.attributes().asList().map { it.key }.filter { it.startsWith("on", true) || it.equals("background", true) || it.equals("ping", true) }.forEach(el::removeAttr)
            val href = el.attr("href").trim()
            if (href.isNotEmpty() && !Regex("^(https?:|mailto:|tel:|#)", RegexOption.IGNORE_CASE).containsMatchIn(href)) el.removeAttr("href")
        }
        val text = text(copy)
        return CleanBody(text, copy.outerHtml(), trackers)
    }

    private fun isTiny(img: Element): Boolean {
        fun size(name: String): Int? = Regex("(?:^|[;\\s])$name\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE).find(img.attr("style"))?.groupValues?.get(1)?.toIntOrNull()
            ?: img.attr(name).trim().removeSuffix("px").toIntOrNull()
        return (size("width") ?: 99) <= 2 || (size("height") ?: 99) <= 2
    }

    private fun isHidden(img: Element) = generateSequence(img) { it.parent() }.take(3).any {
        Regex("""display\s*:\s*none|visibility\s*:\s*hidden|opacity\s*:\s*0(?![.\d])""", RegexOption.IGNORE_CASE).containsMatchIn(it.attr("style"))
    }

    /** Readable plain text, keeping paragraphs. */
    fun text(doc: Document): String {
        val out = StringBuilder()
        val blocks = setOf("p", "div", "tr", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "blockquote", "ul", "ol")
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: org.jsoup.nodes.Node, depth: Int) {
                when {
                    node is TextNode -> {
                        val t = node.text()
                        if (t.isNotBlank() || (out.isNotEmpty() && !out.last().isWhitespace())) out.append(if (out.isEmpty() || out.last().isWhitespace()) t.trimStart() else t)
                    }
                    node.nodeName() == "br" -> out.append('\n')
                    node.nodeName() in blocks -> if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                }
            }
            override fun tail(node: org.jsoup.nodes.Node, depth: Int) {
                when (node.nodeName()) {
                    "p", "h1", "h2", "h3", "table" -> out.append("\n\n")
                    "td" -> out.append(' ')
                    in blocks -> if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                }
            }
        }, doc.body())
        return out.toString().replace(Regex("[\\u200B-\\u200F\\u034F\\uFEFF\\u00AD]"), "").replace('\u00A0', ' ')
            .replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** What the reader shows: the new words, and the older conversation kept behind a tap. */
    data class Reading(val main: String, val quoted: String?, val simple: Boolean)

    fun split(html: String): Reading {
        val doc = Jsoup.parse(html)
        val quote = doc.selectFirst("div.gmail_quote, blockquote[type=cite], div.yahoo_quoted, #divRplyFwdMsg, #appendonsend")
        val forwarded = quote?.text()?.contains("Forwarded message") == true
        var quoted: String? = null
        if (quote != null && !forwarded) {
            quoted = quote.outerHtml()
            quote.remove()
            if (doc.body().text().isBlank() && doc.select("img").isEmpty()) return Reading(html, null, isSimple(Jsoup.parse(html)))
        }
        val simple = isSimple(doc)
        return Reading(if (simple) doc.body().html() else doc.outerHtml(), quoted, simple)
    }

    /** Letters from people are set in our own type. Designed newsletters keep their layout. */
    private fun isSimple(doc: Document) = doc.select("table, img, style, video").isEmpty() && doc.body().html().length < 60_000
}
