package com.jerryblum.mail

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jerryblum.mail.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Base64

/** The real activity, database, navigation and transitions. Only Google is missing. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-560dpi")
class JourneyTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun message(id: String, from: String, subject: String, body: String, type: String = "text/plain") = RemoteThread(id, listOf(RemoteMessage(
        "m$id", id, listOf("INBOX", "UNREAD", "IMPORTANT"), "", System.currentTimeMillis().toString(),
        RemotePart(mimeType = type, headers = listOf(Header("From", "$from <x@a.example>"), Header("To", "me@x.example"), Header("Subject", subject)),
            body = RemoteBody(data = Base64.getUrlEncoder().encodeToString(body.toByteArray()))))))

    private fun await(text: String) = try {
        rule.waitUntil(8_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("Never saw \"$text\". On screen:\n" + rule.onAllNodes(isRoot()).printToString(50), e)
    }
    private fun gone(text: String) = rule.waitUntil(8_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }

    @Test fun `a morning with the mail`() {
        val graph = ApplicationProvider.getApplicationContext<App>().graph
        val dao = graph.repo.dao
        runBlocking {
            graph.settings.account = "me@x.example"; graph.settings.lastSync = 1; graph.settings.historyId = "1"; graph.settings.alertsAsked = true
            graph.repo.store(message("a", "Nora Feldman", "The kitchen drawings", "Here is the final set."))
            graph.repo.store(message("b", "Daniel Ortiz", "Dinner on Saturday?", "We found a table."))
            graph.repo.store(message("n", "Kiln Street", "Winter reading", "<table width=600><tr><td>Ten books<img src='https://x.example/o.gif' width=1 height=1></td></tr></table>", "text/html"))
            graph.repo.store(message("c", "Acme", "Your verification code", "Your code is 482913"))
            graph.repo.store(message("d", "Harbour Books", "Your order has shipped", "Order #HB-20491. Arriving tomorrow. Tracking number: 1Z999AA10123456784"))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("Nora Feldman")
            // Read
            rule.onNodeWithText("Nora Feldman").performClick(); await("Here is the final set.")
            rule.waitUntil(8_000) { rule.waitForIdle(); runBlocking { dao.thread("a")!!.unread.not() } }
            // Reply, write, close: a draft is kept and nothing is sent
            rule.onNodeWithText("Reply").performClick(); await("Send")
            rule.onNode(hasSetTextAction() and hasContentDescription("Write your reply")).performTextInput("Lovely, thank you")
            rule.onNodeWithContentDescription("Close and keep draft").performClick(); await("Here is the final set.")
            rule.waitUntil(8_000) { rule.waitForIdle(); runBlocking { dao.drafts().first().singleOrNull()?.body == "Lovely, thank you" } }
            // Archive from the message, then undo
            rule.onNodeWithContentDescription("Archive").performClick(); await("Archived"); gone("Nora Feldman")
            rule.onNodeWithText("Undo").performClick(); await("Nora Feldman")
            // A designed newsletter opens in the web view
            rule.onNodeWithText("Winter reading").performClick(); await("One tracking pixel blocked")
            rule.onNodeWithContentDescription("Back").performClick(); await("Daniel Ortiz")
            // Orders
            rule.onNodeWithText("Orders & Deliveries").performClick(); await("Parcel from Harbour Books"); await("Track package")
            rule.onNodeWithContentDescription("Back to inbox").performClick(); await("Daniel Ortiz")
            // Codes
            rule.onNodeWithText("Codes").performClick(); await("482 913")
            rule.onNodeWithText("Copy").performClick(); await("Copied")
            rule.onNodeWithContentDescription("Back to inbox").performClick(); await("Daniel Ortiz")
            // Search, offline
            rule.onNodeWithContentDescription("Search mail").performClick(); await("Find anything")
            rule.onNode(hasSetTextAction()).performTextInput("dinner"); await("Dinner on Saturday?")
            rule.onNodeWithContentDescription("Back").performClick(); await("Codes")
            // A blank page leaves nothing behind
            rule.onNodeWithText("Compose").performClick(); await("Send")
            rule.onNodeWithText("Send").performClick(); await("Add an address first.")
            rule.onNodeWithContentDescription("Close and keep draft").performClick(); await("Daniel Ortiz")
            assertEquals(1, runBlocking { dao.drafts().first().size })
            // A kept draft with no text survives being opened and closed again
            rule.onNodeWithText("Compose").performClick(); await("Send")
            rule.onNode(hasSetTextAction() and hasContentDescription("To")).performTextInput("ben@a.example")
            rule.onNodeWithContentDescription("Close and keep draft").performClick(); await("Daniel Ortiz")
            fun kept() = runBlocking { dao.drafts().first().any { it.to == "ben@a.example" } }
            rule.waitUntil(8_000) { rule.waitForIdle(); kept() }
            rule.onNode(hasText("ben@a.example", substring = true)).performClick(); await("Send")
            rule.onNodeWithContentDescription("Close and keep draft").performClick(); await("Daniel Ortiz")
            Thread.sleep(500); assertTrue(kept())
            // A typed address counts without pressing Next, and a half-typed one is explained
            rule.onNodeWithText("Compose").performClick(); await("Send")
            rule.onNode(hasSetTextAction() and hasContentDescription("To")).performTextInput("nora")
            rule.onNodeWithText("Send").performClick(); await("“nora” is not a complete address.")
            rule.onNode(hasSetTextAction() and hasContentDescription("To")).performTextInput("@a.example")
            rule.onNodeWithText("Send").performClick()
            rule.waitUntil(8_000) { rule.waitForIdle(); runBlocking { dao.drafts().first().any { it.to == "nora@a.example" && it.state == DraftState.QUEUED } } }
        }
        val clip = ApplicationProvider.getApplicationContext<App>().getSystemService(android.content.ClipboardManager::class.java).primaryClip!!
        assertEquals("482913", clip.getItemAt(0).text); assertTrue(clip.description.extras.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE))
    }
}
