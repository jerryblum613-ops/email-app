package com.jerryblum.mail

import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.jerryblum.mail.data.*
import com.jerryblum.mail.parse.Address
import com.jerryblum.mail.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

/** 1440 x 3120 at 560 dpi: the Galaxy S26 Ultra. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [36], qualifiers = "w411dp-h891dp-560dpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val today = LocalDate.now()
    private fun at(day: Long, h: Int, m: Int) = today.minusDays(day).atTime(h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun t(id: String, who: String, subject: String, snippet: String, date: Long, unread: Boolean = false, file: Boolean = false) =
        ThreadEntity(id, who, "$id@x.example", subject, snippet, date, unread, 0, true, false, file, 1)
    private val rows = listOf(
        t("1", "Nora Feldman", "The kitchen drawings, final set", "I moved the window as you asked and the light is much better", at(0, 0, 5), true, true),
        t("2", "Riverside Clinic", "Your appointment on Thursday", "Please arrive ten minutes early and bring your insurance card", at(0, 0, 4), true),
        t("3", "Daniel Ortiz", "Dinner on Saturday?", "We found a table for six at half past seven, if that suits", at(0, 0, 3), true),
        t("4", "Westside School", "Winter term calendar", "The updated dates are attached, including the early finish", at(1, 9, 0)),
        t("5", "Amira Haddad", "Re: Contract, second draft", "Agreed on all points. I will send the signed copy tomorrow", at(1, 8, 0)),
        t("6", "City Water", "Your December statement", "Your statement is ready. Nothing is due until 14 January", at(2, 8, 0)),
    ) + (7..30).map { t("$it", "Sender $it", "Subject $it", "A line of preview text for this one", at(3, 8, 0)) }
    private val d = today.toEpochDay()
    private val orders = listOf(
        OrderEntity("o1", "1", "Field & Form", "Arc desk lamp", null, "A1", "1Z", "https://x", 1, d + 1, "10:00 and 14:00", at(0, 0, 1)),
        OrderEntity("o2", "2", "Harbour Books", "A Year of Gardens", null, "A2", null, null, 1, d + 3, null, at(0, 0, 1)),
        OrderEntity("o3", "3", "Kiln Street", "Stoneware mug, set of two", null, "A3", null, null, 0, d + 4, null, at(0, 0, 1), false),
        OrderEntity("o4", "4", "Weft", "Linen apron", null, "A4", null, null, 3, d - 2, null, at(1, 0, 1)),
    )
    private val inbox = InboxState(rows = rows, unread = 3, orders = orders)

    private fun shot(name: String, dark: Boolean = false, font: Float = 1f, act: () -> Unit = {}, content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { MailTheme(dark, content) }
        }
        rule.waitForIdle(); act(); rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Composable private fun Inbox(s: InboxState, a: InboxActions = InboxActions()) = InboxScreen(s, a, "Good morning") { Primary("Compose", {}, it, Icons.pen) }

    @Test fun inboxLight() = shot("inbox-light") { Inbox(inbox) }
    @Test fun inboxDark() = shot("inbox-dark", true) { Inbox(inbox) }
    @Test fun inboxScrolled() = shot("inbox-scrolled", act = { rule.onNode(hasScrollToIndexAction()).performScrollToIndex(6) }) { Inbox(inbox) }
    @Test fun inboxLoading() = shot("inbox-loading") { Inbox(InboxState(status = SyncStatus.SYNCING, synced = false, rows = emptyList())) }
    @Test fun inboxEmpty() = shot("inbox-empty") { Inbox(InboxState(rows = emptyList())) }
    @Test fun inboxOfflineFirst() = shot("inbox-offline-first", true) { Inbox(InboxState(rows = emptyList(), online = false, synced = false)) }
    @Test fun inboxOffline() = shot("inbox-offline") { Inbox(inbox.copy(online = false, drafts = listOf(DraftEntity(1, subject = "Shelves on page three", state = DraftState.QUEUED)))) }
    @Test fun inboxError() = shot("inbox-error") { Inbox(InboxState(rows = emptyList(), status = SyncStatus.ERROR, synced = false)) }
    @Test fun inboxLargeType() = shot("inbox-large", font = 2f) { Inbox(inbox) }

    private val html = "<div>Good morning,</div><div><br></div><div>I moved the window as you asked and the light is <b>much better</b>. It now falls across the long counter until about four in the afternoon.</div><div><br></div><div>The full set is attached, and the <a href='https://x.example'>joiner’s notes</a> are here. If you are happy with the shelves on page three, I can send everything on Thursday.</div><div><br></div><div>Nora</div><div class='gmail_quote'>On Monday you wrote:<blockquote>How is it going?</blockquote></div>"
    private val message = MessageEntity("m", "1", "Nora Feldman", "nora@x.example", "", "me@x.example, Daniel <d@x.example>", "", at(0, 0, 5), "s", "sn", " INBOX ", "", "", false, 0)
    private val thread = ThreadState(rows[0], listOf(message.copy(id = "m0", date = at(1, 9, 0), labels = " SENT ", snippet = "How is it going?"), message), mapOf("m" to BodyEntity("m", "", html, 1)),
        mapOf("m" to listOf(AttachmentEntity("m/1", "m", "", "Kitchen, final set.pdf", "application/pdf", 2_400_000, null, "/x"))), "me@x.example")
    private val settle = { Thread.sleep(400); rule.waitForIdle() }

    @Test fun messageLight() = shot("message-light", act = settle) { ThreadScreen(thread, ThreadActions()) }
    @Test fun messageDark() = shot("message-dark", true, act = settle) { ThreadScreen(thread, ThreadActions()) }
    @Test fun messageLarge() = shot("message-large", font = 2f, act = settle) { ThreadScreen(thread, ThreadActions()) }
    @Test fun messageLoading() = shot("message-loading") { ThreadScreen(ThreadState(rows[0], listOf(message)), ThreadActions()) }

    @Test fun ordersLight() = shot("orders-light") { OrdersScreen(OrdersState(orders), OrdersActions()) }
    @Test fun ordersDark() = shot("orders-dark", true) { OrdersScreen(OrdersState(orders), OrdersActions()) }
    @Test fun ordersLarge() = shot("orders-large", font = 2f) { OrdersScreen(OrdersState(orders), OrdersActions()) }
    @Test fun ordersEmpty() = shot("orders-empty") { OrdersScreen(OrdersState(emptyList()), OrdersActions()) }

    private val now = System.currentTimeMillis()
    private val codes = listOf(CodeEntity("1", "1", "482913", "Acme Bank", now - 60_000), CodeEntity("2", "2", "7F3K9Q", "Linear", now - 9e6.toLong()), CodeEntity("3", "3", "55210934", "City Library", at(2, 9, 0)))
    @Test fun codesLight() = shot("codes-light") { CodesScreen(codes, {}, {}, {}) }
    @Test fun codesDark() = shot("codes-dark", true) { CodesScreen(codes, {}, {}, {}) }
    @Test fun codesLarge() = shot("codes-large", font = 2f) { CodesScreen(codes, {}, {}, {}) }

    private val letter = ComposeState(listOf(Address("Nora Feldman", "n@x.example")), subject = "Shelves on page three", saved = true,
        body = "Dear Nora,\n\nThe light is lovely now, thank you. The shelves are right too, though I would lower the top one by a hand so we can reach it.\n\nPlease go ahead with the joiner on Thursday")
    @Test fun composeLight() = shot("compose-light") { ComposeScreen(letter, ComposeActions(), focus = false) }
    @Test fun composeDark() = shot("compose-dark", true) { ComposeScreen(letter, ComposeActions(), focus = false) }
    @Test fun composeLarge() = shot("compose-large", font = 2f) { ComposeScreen(letter.copy(quote = "x", files = listOf(DraftFile("Plan.pdf", "application/pdf", 90_000)), problem = "Attachments are over Gmail’s 25 MB limit."), ComposeActions(), focus = false) }
    @Test fun composeBlank() = shot("compose-blank") { ComposeScreen(ComposeState(), ComposeActions(), focus = false) }

    @Test fun search() = shot("search") { SearchScreen(SearchState("nora", rows.take(3), localOnly = true), {}, {}, {}, false) }
    @Test fun searchNone() = shot("search-none") { SearchScreen(SearchState("zebra", emptyList()), {}, {}, {}, false) }
    @Test fun welcome() = shot("welcome") { WelcomeScreen(null, false) {} }
    @Test fun settingsBlocked() = shot("settings-blocked") { SettingsScreen("me@x.example", true, listOf(420), {}, {}, {}, AlertsState(allowed = false, unrestricted = false)) }
    @Test fun settings() = shot("settings") { SettingsScreen("me@x.example", true, listOf(420, 510, 460), {}, {}, {}) }

    @Test fun swipeRevealsGraduallyAndActsOnlyPastTheTrigger() {
        val acts = mutableListOf<String>()
        rule.setContent { MailTheme(false) { Inbox(inbox, InboxActions(act = { r, a -> acts += "${r.id} $a" })) } }
        val row = rule.onNodeWithText("Nora Feldman", useUnmergedTree = true)
        fun drag(dx: Float, release: Boolean = true) = row.performTouchInput { down(center); repeat(20) { moveBy(Offset(dx * density / 20, 0f), 40) }
            if (release) { advanceEventTime(400); up() } }
        drag(70f); rule.waitForIdle(); assertEquals(emptyList<String>(), acts)
        drag(80f, false); rule.onRoot().captureRoboImage("build/shots/swipe-early.png"); row.performTouchInput { cancel() }; rule.waitForIdle()
        drag(150f, false); rule.onRoot().captureRoboImage("build/shots/swipe-armed.png"); row.performTouchInput { advanceEventTime(400); up() }
        rule.waitForIdle(); assertEquals(listOf("1 archive"), acts)
        rule.onNodeWithText("Daniel Ortiz", useUnmergedTree = true).performTouchInput { down(center); repeat(20) { moveBy(Offset(-150 * density / 20, 0f), 40) }; advanceEventTime(400); up() }
        rule.waitForIdle(); assertEquals(listOf("1 archive", "3 trash"), acts)
    }

    @Test fun everyControlIsAtLeast48dp() {
        val screens = listOf<@Composable () -> Unit>(
            { Inbox(inbox) }, { ThreadScreen(thread, ThreadActions()) }, { OrdersScreen(OrdersState(orders), OrdersActions()) }, { CodesScreen(codes, {}, {}, {}) },
            { ComposeScreen(letter, ComposeActions(), focus = false) }, { SearchScreen(SearchState("nora", rows.take(3)), {}, {}, {}, false) }, { SettingsScreen("a", true, listOf(1), {}, {}, {}) }, { WelcomeScreen(null, false) {} },
        )
        val index = androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent { MailTheme(false) { androidx.compose.runtime.key(index.intValue) { screens[index.intValue]() } } }
        val small = mutableListOf<String>()
        screens.indices.forEach { i ->
            index.intValue = i; rule.waitForIdle()
            rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().forEach { n ->
                val dp = with(n.layoutInfo.density) { n.size.width.toDp() to n.size.height.toDp() }
                val clipped = n.boundsInRoot.height < n.size.height - 1
                if (!clipped && (dp.first < 47.5.dp || dp.second < 47.5.dp)) small += "screen $i ${n.config} $dp"
            }
        }
        assertEquals("", small.joinToString("\n"))
    }

    @Test fun springsSettleWithin300ms() {
        // The longest journey: the full height of this screen, stopping when under a pixel away.
        val ms = Motion.move(1f).vectorize(Float.VectorConverter).getDurationNanos(
            androidx.compose.animation.core.AnimationVector1D(3120f), androidx.compose.animation.core.AnimationVector1D(0f), androidx.compose.animation.core.AnimationVector1D(0f)) / 1_000_000
        val fade = Motion.fade.vectorize(Float.VectorConverter).getDurationNanos(
            androidx.compose.animation.core.AnimationVector1D(1f), androidx.compose.animation.core.AnimationVector1D(0f), androidx.compose.animation.core.AnimationVector1D(0f)) / 1_000_000
        println("MEASURED longest travel $ms ms, fade $fade ms"); assertTrue("$ms", ms <= 300); assertTrue(fade <= 300)
    }

    @Test fun wordsMeetContrastAA() {
        fun lum(c: androidx.compose.ui.graphics.Color): Double { fun f(v: Float) = if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
            return 0.2126 * f(c.red) + 0.7152 * f(c.green) + 0.0722 * f(c.blue) }
        fun ratio(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double { val (h, l) = listOf(lum(a), lum(b)).sortedDescending()
            return (h + 0.05) / (l + 0.05) }
        listOf(Light, Dark).forEach { p ->
            listOf(p.ink to p.paper, p.muted to p.paper, p.accentText to p.paper, p.onAccent to p.accent, p.ink to p.tile, p.onSwipe to p.archive, p.onSwipe to p.delete).forEach { (a, b) -> assertTrue("$a on $b ${ratio(a, b)}", ratio(a, b) >= 4.5) }
            assertTrue(ratio(p.accent, p.paper) >= 3); assertTrue(ratio(p.muted, p.tile) >= 3)
        }
    }
}
