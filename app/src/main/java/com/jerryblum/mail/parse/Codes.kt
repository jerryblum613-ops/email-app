package com.jerryblum.mail.parse

/** Finds a one-time code in a message, on the device. */
object Codes {
    private val purpose = Regex(
        """verif|one[- ]?time|passcode|\botp\b|\b2fa\b|two[- ]?(factor|step)|security code|log[- ]?in|sign(ing)?[- ]?in|authenticat|access code|confirmation code|confirm (your|it|that)|your code|\bcode is\b|is your\b.{0,30}\bcode""",
        RegexOption.IGNORE_CASE,
    )
    private val notACode = Regex(
        """(promo|discount|coupon|voucher|gift|postal|zip|area|country|dress|referral|invite|qr|source|offer)[ -]*code""",
        RegexOption.IGNORE_CASE,
    )
    private const val TOKEN = """(?<![\w$€£#+./-])((?:[A-Z]-)?\d{4,8}|\d{3}[ -]\d{3}|(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8})(?![\w%/]|[.,-]\d)"""
    private val before = Regex("""\b(?:code|passcode|password|pin|otp)\b[^\d]{0,60}?$TOKEN""", RegexOption.IGNORE_CASE)
    private val after = Regex("""$TOKEN[^\d.]{0,40}\b(?:code|passcode|password|pin|otp)\b""", RegexOption.IGNORE_CASE)
    private val told = Regex("""\b(?:use|enter|type)\b[:\s]+$TOKEN""", RegexOption.IGNORE_CASE)
    private val alone = Regex("""(?m)^\s*$TOKEN\s*$""")

    fun find(subject: String, text: String): String? {
        val head = text.take(1500)
        val all = "$subject\n$head"
        if (!purpose.containsMatchIn(all) || !Regex("""code|passcode|password|\bpin\b|\botp\b""", RegexOption.IGNORE_CASE).containsMatchIn(all)) return null
        if (notACode.containsMatchIn(all)) return null
        for (source in listOf(subject, head)) {
            for (rx in listOf(alone, after, before, told)) {
                rx.findAll(source).map { it.groupValues[1] }.firstOrNull(::plausible)?.let { return it.replace(" ", "").trimCode() }
            }
        }
        return null
    }

    /** "123-456" is grouping, "G-123456" is a prefix that must not be typed. Both copy as digits. */
    private fun String.trimCode() = if (matches(Regex("""\d{3}-\d{3}|[A-Z]-\d+"""))) filter(Char::isDigit) else this

    private fun plausible(token: String): Boolean {
        // The search ignores case, so a mixed token must really be upper case.
        if (token.any { it.isLowerCase() }) return false
        return !(token.length == 4 && token.toIntOrNull() in 1990..2099)
    }
}
