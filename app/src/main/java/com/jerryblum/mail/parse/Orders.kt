package com.jerryblum.mail.parse

import com.jerryblum.mail.data.OrderStage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jsoup.nodes.Document
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

data class OrderInfo(
    val merchant: String,
    val item: String?,
    val imageUrl: String?,
    val orderNumber: String?,
    val trackingNumber: String?,
    val trackingUrl: String?,
    val stage: Int,
    val expected: LocalDate?,
    val window: String?,
    /** False for receipts with nothing to deliver. They are filed under Orders but not tracked. */
    val isPackage: Boolean,
)

/** Reads order and delivery details from a message, on the device. */
object Orders {
    private val i = RegexOption.IGNORE_CASE
    private val subjectHint = Regex(
        """\b(your|new) .{0,40}\b(order|package|parcel|shipment|delivery)\b|\border (confirm|receiv|number|#|no)|\border\b.{0,30}\b(confirmed|placed|received|shipped|dispatched)|\bshipped\b|\bdispatched\b|out for delivery|\bdelivered\b|\barriving\b|\bon (its|the|their) way\b|shipping (confirm|update)|delivery (update|scheduled|today|tomorrow)|thanks? (you )?for your (order|purchase)|\breceipt\b""", i)
    private val marketing = Regex("""\d+ ?% ?off|\bsale\b|\bfree shipping\b|\bdeals?\b|last chance|\bsave\b""", i)
    private val ships = Regex("""\bship(ped|ping|ment|s)?\b|\bdeliver(y|ed|ing)?\b|\bdispatch|\bparcel\b|\bpackage\b|\bcourier\b|\btracking\b""", i)
    private val orderNo = Regex("""\border\s*(?:number|no\.?|id|#)?\s*[:#]?\s*#?\s*((?=[A-Z0-9-]*\d)[A-Z0-9][A-Z0-9-]{4,24})""", i)
    private val ups = Regex("""\b1Z[0-9A-Z]{16}\b""")
    private val usps = Regex("""\b9[2-5]\d{20}\b|\b9[2-5]\d{2}(?: \d{4}){4} \d{2}\b""")
    private val generic = Regex("""tracking\s*(?:number|no\.?|id|#)?\s*[:#]?\s*((?=[A-Z0-9]*\d{4})[A-Z0-9]{10,34})\b""", i)
    private val delivered = Regex("""\b(was|has been|been|were)\s+delivered\b|^\s*delivered\b|package delivered|order delivered""", i)
    private val out = Regex("""out for delivery|arriving today|delivery today""", i)
    private val shipped = Regex("""\b(has|have|been|is|was|just)\s+(shipped|dispatched)\b|^\s*shipped\b|\bon (its|the|their) way\b|\bin transit\b|\border .{0,30}(shipped|dispatched)""", i)
    private val quoted = Regex("""["“]([^"”]{3,90})["”]""")
    private val clock = Regex("""\b(\d{1,2}(?::\d{2})?\s?(?:am|pm)?)\s?(?:-|–|—|to|and)\s?(\d{1,2}(?::\d{2}\s?(?:am|pm)?|\s?(?:am|pm)))""", i)

    fun find(subject: String, fromName: String, fromEmail: String, text: String, doc: Document?, received: LocalDate): OrderInfo? {
        val merchant = merchant(fromName, fromEmail)
        doc?.let { structured(it, merchant, received) }?.let { return it }

        if (!subjectHint.containsMatchIn(subject) || marketing.containsMatchIn(subject)) return null
        val body = text.take(6000)
        val all = "$subject\n$body"
        val number = orderNo.find(all)?.groupValues?.get(1)?.uppercase()?.trimEnd('-')
        val tracking = (ups.find(all)?.value ?: usps.find(all)?.value ?: generic.find(all)?.groupValues?.get(1))?.replace(" ", "")?.uppercase()
        val expected = expectedDate(all, received)
        if (number == null && tracking == null && expected == null) return null
        // The subject is the news. The body often lists every stage, so it only fills in when the subject is silent.
        val stage = stage(subject) ?: stage(body.take(600)) ?: OrderStage.ORDERED
        return OrderInfo(
            merchant = merchant,
            item = quoted.find(subject)?.groupValues?.get(1)?.trim()?.removeSuffix("...")?.removeSuffix("…")?.trim(),
            imageUrl = doc?.let(::productImage),
            orderNumber = number,
            trackingNumber = tracking,
            trackingUrl = trackingUrl(tracking) ?: doc?.let(::trackingLink),
            stage = stage,
            expected = expected,
            window = window(all),
            isPackage = stage > OrderStage.ORDERED || ships.containsMatchIn(body),
        )
    }

    private fun stage(s: String): Int? = when {
        out.containsMatchIn(s) -> OrderStage.OUT_FOR_DELIVERY
        delivered.containsMatchIn(s) -> OrderStage.DELIVERED
        shipped.containsMatchIn(s) -> OrderStage.SHIPPED
        else -> null
    }

    fun merchant(name: String, email: String): String {
        val clean = name
            .replace(Regex("""\b(orders?|order[- ]?updates?|shipping|shipment tracking|shipments?|deliver(y|ies)|support|customer (service|care)|no-?reply|notifications?|auto-?confirm|store|team)\b""", i), "")
            .replace(Regex("""\.(com|co\.uk|net|org|de|fr|ca)\b""", i), "")
            .replace(Regex("""\s+"""), " ").trim(' ', '-', ',', '|', '.')
        if (clean.length >= 2 && '@' !in clean) return clean
        val parts = email.substringAfter('@').split('.')
        val core = if (parts.size >= 3 && parts[parts.size - 2].length <= 3) parts[parts.size - 3] else parts.getOrElse(parts.size - 2) { "" }
        return core.replaceFirstChar { it.uppercase() }.ifEmpty { "Order" }
    }

    // region Dates

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH = """(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?"""
    private const val DAY = """(monday|tuesday|wednesday|thursday|friday|saturday|sunday)"""
    private val cue = Regex("""arriv(?:ing|es?|al)|deliver(?:y|ed|ing)?|expected|estimated|get it|scheduled for""", i)
    private val date = Regex(
        """\b(today|tomorrow)\b|\b$MONTH\s+(\d{1,2})(?:st|nd|rd|th)?(?!\d)(?:,?\s+(20\d\d))?|\b(\d{1,2})(?:st|nd|rd|th)?\s+$MONTH(?:,?\s+(20\d\d))?|\b(20\d\d)-(\d\d)-(\d\d)\b|\b$DAY\b(?!,?\s+(?:$MONTH|\d))""", i)

    fun expectedDate(s: String, received: LocalDate): LocalDate? {
        for (c in cue.findAll(s)) {
            val near = s.substring(c.range.last + 1, minOf(s.length, c.range.last + 80))
            val m = date.find(near) ?: continue
            val d = resolve(m.groupValues, received) ?: continue
            if (!d.isBefore(received) && d.isBefore(received.plusDays(120))) return d
        }
        return null
    }

    private fun resolve(g: List<String>, received: LocalDate): LocalDate? = runCatching {
        fun month(s: String) = months.indexOf(s.take(3).lowercase()) + 1
        fun year(s: String, m: Int, d: Int): LocalDate {
            if (s.isNotEmpty()) return LocalDate.of(s.toInt(), m, d)
            val thisYear = LocalDate.of(received.year, m, d)
            return if (thisYear.isBefore(received.minusDays(60))) thisYear.plusYears(1) else thisYear
        }
        when {
            g[1].equals("today", true) -> received
            g[1].equals("tomorrow", true) -> received.plusDays(1)
            g[2].isNotEmpty() -> year(g[4], month(g[2]), g[3].toInt())
            g[5].isNotEmpty() -> year(g[7], month(g[6]), g[5].toInt())
            g[8].isNotEmpty() -> LocalDate.of(g[8].toInt(), g[9].toInt(), g[10].toInt())
            else -> received.with(TemporalAdjusters.nextOrSame(DayOfWeek.valueOf(g[11].uppercase())))
        }
    }.getOrNull()

    private fun window(s: String): String? = cue.findAll(s).firstNotNullOfOrNull { c ->
        clock.find(s.substring(c.range.last + 1, minOf(s.length, c.range.last + 100)))
    }?.let { "${it.groupValues[1].trim()} and ${it.groupValues[2].trim()}" }

    // endregion

    // region Links and pictures

    fun trackingUrl(tracking: String?): String? = when {
        tracking == null -> null
        ups.matches(tracking) -> "https://www.ups.com/track?tracknum=$tracking"
        usps.matches(tracking) -> "https://tools.usps.com/go/TrackConfirmAction?tLabels=$tracking"
        else -> null
    }

    private fun trackingLink(doc: Document): String? = doc.select("a[href^=http]").firstOrNull {
        Regex("""track|where.s my|view (your )?(order|shipment|package)""", i).containsMatchIn(it.text() + it.select("img").attr("alt"))
    }?.attr("href")

    /** The first picture that is plausibly a product: named, not a logo, not a spacer. */
    private fun productImage(doc: Document): String? = doc.select("img[src^=https]").firstOrNull {
        val w = it.attr("width").filter(Char::isDigit).toIntOrNull()
        val h = it.attr("height").filter(Char::isDigit).toIntOrNull()
        val alt = it.attr("alt")
        val noise = Regex("""logo|icon|banner|header|footer|facebook|instagram|twitter|app store|google play|spacer|pixel|star|arrow""", i)
        alt.length > 6 && (w == null || w in 60..400) && (h == null || h >= 60) && !noise.containsMatchIn(alt + it.attr("src"))
    }?.attr("src")

    // endregion

    // region schema.org markup, which large shops include for exactly this purpose

    private fun structured(doc: Document, fallback: String, received: LocalDate): OrderInfo? {
        val nodes = doc.select("script[type=application/ld+json]").flatMap { s ->
            runCatching { flatten(Json.parseToJsonElement(s.data())) }.getOrDefault(emptyList())
        }
        val parcel = nodes.firstOrNull { it.type().contains("ParcelDelivery") }
        val order = parcel?.obj("partOfOrder") ?: nodes.firstOrNull { it.type() == "Order" }
        if (parcel == null && order == null) return null
        val item = parcel?.obj("itemShipped")
            ?: order?.obj("acceptedOffer")?.obj("itemOffered")
            ?: order?.obj("orderedItem")?.let { it.obj("orderedItem") ?: it }
        val status = listOfNotNull(parcel?.str("deliveryStatus"), order?.str("orderStatus"), parcel?.obj("hasDeliveryStatus")?.str("name")).joinToString()
        val tracking = parcel?.str("trackingNumber")
        val expected = parcel?.let { it.str("expectedArrivalFrom") ?: it.str("expectedArrivalUntil") }
            ?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
        return OrderInfo(
            merchant = (order ?: parcel)?.let { it.obj("merchant") ?: it.obj("seller") }?.str("name") ?: fallback,
            item = item?.str("name"),
            imageUrl = item?.str("image")?.takeIf { it.startsWith("https") } ?: productImage(doc),
            orderNumber = order?.str("orderNumber")?.uppercase(),
            trackingNumber = tracking,
            trackingUrl = parcel?.str("trackingUrl")?.takeIf { it.startsWith("http") } ?: trackingUrl(tracking) ?: trackingLink(doc),
            stage = when {
                status.contains("Delivered") -> OrderStage.DELIVERED
                status.contains("OutForDelivery", true) || status.contains("Out for", true) -> OrderStage.OUT_FOR_DELIVERY
                parcel != null || status.contains("InTransit") -> OrderStage.SHIPPED
                else -> OrderStage.ORDERED
            },
            expected = expected ?: expectedDate(doc.text().take(6000), received),
            window = null,
            isPackage = parcel != null || ships.containsMatchIn(doc.text()),
        )
    }

    private fun flatten(e: JsonElement): List<JsonObject> = when (e) {
        is JsonArray -> e.flatMap(::flatten)
        is JsonObject -> listOf(e) + (e["@graph"]?.let(::flatten) ?: emptyList())
        else -> emptyList()
    }

    private fun JsonObject.type() = str("@type").orEmpty()
    private fun JsonObject.obj(k: String): JsonObject? = when (val v = get(k)) {
        is JsonObject -> v
        is JsonArray -> v.firstOrNull() as? JsonObject
        else -> null
    }
    private fun JsonObject.str(k: String): String? = when (val v = get(k)) {
        is JsonPrimitive -> v.contentOrNull
        is JsonArray -> (v.firstOrNull() as? JsonPrimitive)?.contentOrNull
        is JsonObject -> v.str("url") ?: v.str("name")
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    // endregion
}
