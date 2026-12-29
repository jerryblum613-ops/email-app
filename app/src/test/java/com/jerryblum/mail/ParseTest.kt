package com.jerryblum.mail

import com.jerryblum.mail.data.OrderStage
import com.jerryblum.mail.parse.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate

class ParseTest {
    private val tue = LocalDate.of(2026, 12, 29)

    @Test fun `finds one-time codes`() {
        assertEquals("482913", Codes.find("Your verification code", "Your code is 482913. It expires in 10 minutes."))
        assertEquals("123456", Codes.find("G-123456 is your Google verification code", ""))
        assertEquals("739204", Codes.find("Sign in to Acme", "Enter this code to sign in:\n\n739 204\n\nIf you did not ask, ignore this."))
        assertEquals("7F3K9Q", Codes.find("Your login code", "Use 7F3K9Q to log in"))
        assertEquals("5521", Codes.find("Security code", "5521 is your one-time passcode. Sent 2026."))
        assertEquals("904412", Codes.find("Confirm your email", "Here is your confirmation code: 904412"))
    }

    @Test fun `does not mistake other numbers for codes`() {
        assertNull(Codes.find("20% off with code SAVE20", "Use promo code SAVE20 at checkout. Sign in to shop."))
        assertNull(Codes.find("Lunch in 2026?", "Shall we meet at 1230 on the 14th?"))
        assertNull(Codes.find("Your order #4829133", "Order 4829133 has shipped"))
        assertNull(Codes.find("Your December statement", "Balance 482913. Sign in to view."))
        assertNull(Codes.find("Sign in to view your bill", "Your bill of $1204.50 is due. Call 5551234."))
        assertNull(Codes.find("New sign-in to your account", "Confirm it was you. Our zip code is 90210"))
    }

    private fun order(subject: String, text: String, from: String = "Harbour Books", html: String? = null) =
        Orders.find(subject, from, "orders@harbour.example", text, html?.let(Html::parse), tue)

    @Test fun `reads a shipping letter`() {
        val o = order("Your order has shipped", "Order #HB-20491 is on its way. Arriving tomorrow between 10am and 2pm. Tracking number: 1Z999AA10123456784")!!
        assertEquals(OrderStage.SHIPPED, o.stage)
        assertEquals("HB-20491", o.orderNumber)
        assertEquals("1Z999AA10123456784", o.trackingNumber)
        assertEquals("https://www.ups.com/track?tracknum=1Z999AA10123456784", o.trackingUrl)
        assertEquals(tue.plusDays(1), o.expected)
        assertEquals("10am and 2pm", o.window)
        assertTrue(o.isPackage)
    }

    @Test fun `reads delivery days`() {
        fun d(s: String) = Orders.expectedDate(s, tue)
        assertEquals(LocalDate.of(2027, 1, 2), d("Estimated delivery: Saturday, January 2"))
        assertEquals(LocalDate.of(2026, 12, 31), d("Arriving Thursday"))
        assertEquals(LocalDate.of(2027, 1, 4), d("Expected 4 January"))
        assertEquals(LocalDate.of(2026, 12, 30), d("Delivery date 2026-12-30"))
        assertEquals(tue, d("Arriving today"))
        assertNull(d("Delivered 3 March 2024"))
        assertNull(d("Your meeting is tomorrow"))
    }

    @Test fun `subject decides the stage`() {
        assertEquals(OrderStage.OUT_FOR_DELIVERY, order("Out for delivery: \"Stoneware mug\"", "Order 555-12345 arrives today")!!.stage)
        assertEquals(OrderStage.DELIVERED, order("Delivered: your order 555-12345", "Your package was delivered")!!.stage)
        assertEquals("Stoneware mug", order("Shipped: \"Stoneware mug...\"", "Order 555-12345")!!.item)
    }

    @Test fun `ignores marketing and conversation`() {
        assertNull(order("Free shipping on every order, 20% off", "Order now, order 12345"))
        assertNull(order("Dinner on Saturday?", "I will order at 7. Arriving Saturday."))
    }

    @Test fun `reads shop markup`() {
        val html = """<script type="application/ld+json">[{"@type":"ParcelDelivery","trackingNumber":"ZX99","trackingUrl":"https://c.example/ZX99",
          "expectedArrivalUntil":"2026-12-30T18:00:00","deliveryStatus":"OutForDelivery","itemShipped":{"@type":"Product","name":"Arc desk lamp","image":"https://s.example/lamp.jpg"},
          "partOfOrder":{"@type":"Order","orderNumber":"a-1","merchant":{"@type":"Organization","name":"Field & Form"}}}]</script><p>Hi</p>"""
        val o = order("News", "Hi", html = html)!!
        assertEquals("Arc desk lamp", o.item); assertEquals("Field & Form", o.merchant); assertEquals("https://s.example/lamp.jpg", o.imageUrl)
        assertEquals(tue.plusDays(1), o.expected); assertEquals(OrderStage.OUT_FOR_DELIVERY, o.stage); assertEquals("A-1", o.orderNumber)
    }

    @Test fun `names the shop`() {
        assertEquals("Amazon", Orders.merchant("Amazon.com", "shipment-tracking@amazon.com"))
        assertEquals("Etsy", Orders.merchant("", "transaction@mail.etsy.com"))
        assertEquals("Marks", Orders.merchant("", "x@marks.co.uk"))
    }

    @Test fun `blocks trackers and keeps real pictures`() {
        val c = Html.clean(Html.parse("""<body onload="x()"><p>Hello <b>you</b></p>
          <img src="https://a.example/photo.jpg" width="600"><img src="https://a.example/x.gif" width="1" height="1">
          <img src="https://a.example/y.gif" style="width:1px;height:1px"><div style="display:none"><img src="https://a.example/z.png"></div>
          <img src="https://us1.list-manage.com/track/open.php?u=1"><img src="cid:logo@1">
          <script>steal()</script><iframe src="https://b.example"></iframe><a href="javascript:x()">bad</a><a href="https://ok.example">ok</a></body>"""))
        assertEquals(4, c.trackers)
        val html = c.html!!
        assertTrue("photo.jpg" in html); assertTrue(Html.INLINE_HOST in html); assertTrue("https://ok.example" in html)
        listOf("x.gif", "y.gif", "z.png", "list-manage", "<script", "steal", "<iframe", "javascript:", "onload").forEach { assertFalse(it, it in html) }
        assertTrue(c.text.startsWith("Hello you"))
    }

    @Test fun `folds the quoted conversation`() {
        val r = Html.split("<div>Yes, lovely.</div><div class=\"gmail_quote\">On Monday Nora wrote:<blockquote>Tea?</blockquote></div>")
        assertTrue(r.simple); assertTrue("lovely" in r.main); assertFalse("Tea" in r.main); assertTrue("Tea" in r.quoted!!)
        val f = Html.split("<div class=\"gmail_quote\">---------- Forwarded message ---------<br>News</div>")
        assertNull(f.quoted); assertTrue("News" in f.main)
    }

    @Test fun `addresses survive a round trip`() {
        val all = listOf(Address("Doe, Jane \"JJ\"", "jane@a.example"), Address("", "bob@b.example"), Address("Zoë", "zoe@c.example"))
        assertEquals(all, Addresses.parse(all.joinToString(", ")))
        val (good, rest) = Addresses.split("a@x.example nora, \"Ortiz, D\" <d@x.example>; ben@")
        assertEquals(listOf("a@x.example", "d@x.example"), good.map { it.email }); assertEquals("nora, ben@", rest)
        assertEquals(emptyList<Address>() to "nora", Addresses.split("nora"))
        assertFalse(Addresses.isValid("nora@")); assertFalse(Addresses.isValid("a b@c.de")); assertTrue(Addresses.isValid("a+b@c.co"))
    }

    @Test fun `writes a valid message and refuses smuggled headers`() {
        val mail = Outgoing(
            Address("", "me@x.example"), listOf(Address("Zoë\r\nBcc: thief@x.example", "zoe@c.example")), emptyList(), listOf(Address("", "b@b.example")),
            "Olá\r\nX-Bad: 1", "Dear Zoë", "<p>Dear Zoë</p>", "<1@x>", "<0@x> <1@x>",
            listOf(Part("résumé.pdf", "application/pdf", 3) { "abc".byteInputStream() }), "B",
        )
        val s = ByteArrayOutputStream().also(mail::write).toString()
        val head = s.substringBefore("\r\n\r\n")
        assertFalse(Regex("(?m)^X-Bad").containsMatchIn(head)); assertFalse(Regex("(?m)^Bcc: thief").containsMatchIn(head))
        assertTrue("In-Reply-To: <1@x>" in head); assertTrue("Bcc: <b@b.example>" in head)
        assertTrue("YWJj" in s); assertTrue("filename*=UTF-8''r%C3%A9sum%C3%A9.pdf" in s); assertTrue(s.trimEnd().endsWith("--B--"))
        assertTrue(s.split("\r\n").all { it.length < 998 && '\n' !in it })
    }
}
