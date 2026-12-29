package com.jerryblum.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.jerryblum.mail.data.AttachmentEntity
import com.jerryblum.mail.data.BodyEntity
import com.jerryblum.mail.data.MessageEntity
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.ReplyKind
import com.jerryblum.mail.data.ThreadEntity
import com.jerryblum.mail.parse.Addresses
import com.jerryblum.mail.parse.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class ThreadState(
    val thread: ThreadEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val bodies: Map<String, BodyEntity> = emptyMap(),
    val files: Map<String, List<AttachmentEntity>> = emptyMap(),
    val me: String = "",
    val pictures: Boolean = true,
    /** Keys of attachments being fetched, and those that could not be. */
    val loading: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
)

class ThreadActions(
    val back: () -> Unit = {},
    val act: (String) -> Unit = {},
    val reply: (String, ReplyKind) -> Unit = { _, _ -> },
    val file: (AttachmentEntity) -> Unit = {},
    val link: (String) -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThreadScreen(state: ThreadState, actions: ThreadActions, modifier: Modifier = Modifier) {
    val shown = remember(state.messages) { state.messages.filter { !it.has("TRASH") }.ifEmpty { state.messages } }
    val last = shown.lastOrNull()
    Column(modifier.fillMaxSize().background(colors.paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.back, "Back", actions.back)
            Spacer(Modifier.weight(1f))
            IconAction(Icons.unread, "Mark as unread", { actions.act(OpType.UNREAD) })
            if (state.thread?.inInbox != false) IconAction(Icons.archive, "Archive", { actions.act(OpType.ARCHIVE) })
            IconAction(Icons.trash, "Delete", { actions.act(OpType.TRASH) })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Heading(state.thread?.subject.orEmpty(), Type.subject, Modifier.padding(start = Margin, end = Margin, top = 8.dp))
            Spacer(Modifier.height(12.dp))
            if (shown.isEmpty()) BodySkeleton()
            shown.forEach { m -> key(m.id) { Message(m, m.id == last?.id, state, actions) } }
            Spacer(Modifier.height(24.dp))
        }
        if (last != null) FlowRow(
            Modifier.fillMaxWidth().background(colors.paper).navigationBarsPadding().padding(start = Margin, end = 12.dp, top = 12.dp, bottom = 16.dp),
            Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Primary("Reply", { actions.reply(last.id, ReplyKind.ONE) }, Modifier.weight(1f), Icons.reply)
            if (others(last, state.me)) Quiet("Reply all", { actions.reply(last.id, ReplyKind.ALL) })
            Quiet("Forward", { actions.reply(last.id, ReplyKind.FORWARD) })
        }
    }
}

private fun others(m: MessageEntity, me: String) = (Addresses.parse(m.to) + Addresses.parse(m.cc)).count { !it.email.equals(me, true) } > 0

@Composable
private fun Message(m: MessageEntity, newest: Boolean, state: ThreadState, actions: ThreadActions) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(newest) }
    var people by rememberSaveable { mutableStateOf(false) }
    val time = remember(m.date) { When.full(context, m.date) }
    Column(Modifier.fillMaxWidth()) {
        Column(
            // The newest message is always open, so its header is not a button and sits closer.
            (if (newest) Modifier.padding(top = 8.dp) else Modifier.clickable(onClickLabel = if (open) "Fold message" else "Open message") { open = !open }.heightIn(min = 48.dp).padding(vertical = 8.dp))
                .fillMaxWidth().padding(horizontal = Margin), Arrangement.Center,
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                Words(if (m.has("SENT")) "You" else m.fromName, Type.action, Modifier.weight(1f).alignByBaseline(), maxLines = 1)
                Words(time, Type.small, Modifier.alignByBaseline(), colors.muted)
            }
            if (!open) Words(m.snippet, Type.row, color = colors.muted, maxLines = 1)
        }
        if (!open) return@Column
        Row(
            Modifier.clickable(onClickLabel = if (people) "Hide addresses" else "Show addresses") { people = !people }
                .heightIn(min = 48.dp).padding(horizontal = Margin),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            if (people) Column(Modifier.padding(vertical = 8.dp)) {
                listOf("From" to m.fromEmail, "To" to m.to, "Cc" to m.cc).filter { it.second.isNotBlank() }.forEach { (k, v) ->
                    Words("$k  $v", Type.small, color = colors.muted)
                }
            } else {
                Words(recipients(m, state.me), Type.small, Modifier.weight(1f, false), colors.muted, 1)
                Glyph(Icons.chevron, size = 18.dp, tint = colors.muted)
            }
        }
        val body = state.bodies[m.id]
        if (body == null) BodySkeleton() else Body(m, body, state, actions)
        state.files[m.id].orEmpty().filter { it.cid == null }.forEach { a ->
            FileRow(a.name, a.mime, when (a.key) {
                in state.loading -> "Opening"
                in state.failed -> "Could not be fetched. Tap to try again"
                else -> When.size(a.size) + if (a.localPath != null) ", saved for offline" else ""
            }, a.localPath != null) { actions.file(a) }
        }
        if (body != null && body.trackers > 0) Words(
            if (body.trackers == 1) "One tracking pixel blocked" else "${body.trackers} tracking pixels blocked",
            Type.small, Modifier.padding(horizontal = Margin, vertical = 12.dp), colors.muted,
        )
    }
}

private fun recipients(m: MessageEntity, me: String): String {
    val names = (Addresses.parse(m.to) + Addresses.parse(m.cc)).map { if (it.email.equals(me, true)) "me" else it.name.ifEmpty { it.email }.substringBefore(' ') }.distinct()
    return "to " + when {
        names.isEmpty() -> "undisclosed recipients"
        names.size <= 3 -> if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
        else -> names.take(2).joinToString(", ") + " and ${names.size - 2} others"
    }
}

private class Ready(val native: AnnotatedString?, val html: String?, val quoted: AnnotatedString?)

@Composable
private fun Body(m: MessageEntity, body: BodyEntity, state: ThreadState, actions: ThreadActions) {
    val links = TextLinkStyles(SpanStyle(color = colors.accentText, textDecoration = TextDecoration.Underline))
    var older by rememberSaveable { mutableStateOf(false) }
    var pictures by rememberSaveable { mutableStateOf(state.pictures) }
    val open = { link: LinkAnnotation -> (link as? LinkAnnotation.Url)?.let { actions.link(it.url) } ?: Unit }
    // Parsing leaves the main thread alone so the row can keep expanding.
    val ready by produceState<Ready?>(if (body.html == null) Ready(AnnotatedString(body.text), null, null) else null, body, links) {
        if (body.html != null) value = withContext(Dispatchers.Default) {
            val r = Html.split(body.html)
            val quoted = r.quoted?.let { AnnotatedString.fromHtml(it, links, open).tidy() }
            if (r.simple) Ready(AnnotatedString.fromHtml(r.main, links, open).tidy(), null, quoted) else Ready(null, r.main, quoted)
        }
    }
    val now = ready
    when {
        now == null -> BodySkeleton()
        now.native != null -> SelectionContainer {
            BasicText(now.native, Modifier.padding(horizontal = Margin).padding(top = 4.dp, bottom = 12.dp), Type.reading.copy(color = colors.ink))
        }
        else -> {
            if (!pictures) Quiet("Show pictures", { pictures = true }, Modifier.padding(horizontal = 12.dp), colors.accentText)
            LetterView(now.html!!, m.id, pictures, actions.link, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        }
    }
    // When the conversation is listed above, its quoted copy would only repeat it.
    if (now?.quoted != null && state.messages.size == 1) {
        Quiet(if (older) "Hide earlier messages" else "Show earlier messages", { older = !older }, Modifier.padding(horizontal = 12.dp), colors.muted, Type.small)
        if (older) SelectionContainer { BasicText(now.quoted, Modifier.padding(horizontal = Margin, vertical = 8.dp), Type.row.copy(color = colors.muted)) }
    }
}

private fun AnnotatedString.tidy(): AnnotatedString {
    val end = text.indexOfLast { !it.isWhitespace() } + 1
    val start = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    return if (start >= end) AnnotatedString("") else subSequence(start, end)
}

@Composable
fun FileRow(name: String, mime: String, detail: String, saved: Boolean, onRemove: (() -> Unit)? = null, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Open", onClick = onOpen).padding(start = Margin, end = 12.dp, top = 8.dp, bottom = 8.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(48.dp, 60.dp).clip(RoundedCornerShape(3.dp)).background(colors.tile), Alignment.Center) {
        Glyph(if (mime.startsWith("image/")) Icons.photo else Icons.file, tint = colors.muted)
    }
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
        Words(name, Type.bodyMedium, maxLines = 2)
        Words(detail, Type.small, color = colors.muted)
    }
    if (onRemove != null) IconAction(Icons.close, "Remove $name", onRemove)
    else if (!saved) Box(Modifier.size(48.dp), Alignment.Center) { Glyph(Icons.download) }
}

@Composable
fun BodySkeleton() = Column(Modifier.padding(horizontal = Margin, vertical = 12.dp).semantics { contentDescription = "Loading" }, Arrangement.spacedBy(16.dp)) {
    listOf(0.4f, 0.96f, 0.9f, 0.62f, 0.94f, 0.72f).forEach { Bar(it, 12.dp) }
}
