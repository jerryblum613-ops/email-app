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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.jerryblum.mail.data.Contact
import com.jerryblum.mail.data.DraftFile
import com.jerryblum.mail.parse.Address
import com.jerryblum.mail.parse.Addresses

@Immutable
data class ComposeState(
    val to: List<Address> = emptyList(),
    val cc: List<Address> = emptyList(),
    val bcc: List<Address> = emptyList(),
    /** Addresses still being typed, for To, Cc and Bcc. */
    val typing: List<String> = listOf("", "", ""),
    val subject: String = "",
    val body: String = "",
    val quote: String = "",
    val files: List<DraftFile> = emptyList(),
    val isReply: Boolean = false,
    val saved: Boolean = false,
    val problem: String? = null,
)

/** Turns half-typed but complete addresses into real ones, so Send and Close never lose them. */
fun ComposeState.settled(): ComposeState {
    fun join(list: List<Address>, text: String) = (list + Addresses.split(text).first).distinctBy { it.email.lowercase() }
    return copy(
        to = join(to, typing[0]), cc = join(cc, typing[1]), bcc = join(bcc, typing[2]),
        typing = typing.map { Addresses.split(it).second },
    )
}

class ComposeActions(
    val change: (ComposeState) -> Unit = {},
    val close: () -> Unit = {},
    val send: () -> Unit = {},
    val attach: () -> Unit = {},
    val photo: () -> Unit = {},
    val dropQuote: () -> Unit = {},
    val removeFile: (DraftFile) -> Unit = {},
    val contacts: suspend (String) -> List<Contact> = { emptyList() },
)

@Composable
fun ComposeScreen(state: ComposeState, actions: ComposeActions, modifier: Modifier = Modifier, focus: Boolean = true) {
    val toFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    var copies by rememberSaveable { mutableStateOf(false) }
    var quote by rememberSaveable { mutableStateOf(false) }
    if (focus) LaunchedEffect(Unit) { if (state.to.isEmpty()) toFocus.requestFocus() else bodyFocus.requestFocus() }

    Column(modifier.fillMaxSize().background(colors.paper).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = Margin), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.close, "Close and keep draft", actions.close)
            Spacer(Modifier.weight(1f))
            Primary("Send", actions.send, height = 48.dp)
        }
        if (state.problem != null) Words(state.problem, Type.bodyMedium, Modifier.padding(horizontal = Margin, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Margin, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                People("To", state.to, state.typing[0], { l, t -> actions.change(state.copy(to = l, typing = listOf(t, state.typing[1], state.typing[2]))) }, actions.contacts, Modifier.weight(1f), toFocus)
                if (!copies && state.cc.isEmpty() && state.bcc.isEmpty()) Quiet("Cc, Bcc", { copies = true }, color = colors.muted, style = Type.body, pad = 0.dp)
            }
            if (copies || state.cc.isNotEmpty() || state.bcc.isNotEmpty()) {
                People("Cc", state.cc, state.typing[1], { l, t -> actions.change(state.copy(cc = l, typing = listOf(state.typing[0], t, state.typing[2]))) }, actions.contacts)
                People("Bcc", state.bcc, state.typing[2], { l, t -> actions.change(state.copy(bcc = l, typing = listOf(state.typing[0], state.typing[1], t))) }, actions.contacts)
            }
            Spacer(Modifier.height(12.dp))
            Field(state.subject, { actions.change(state.copy(subject = it.replace("\n", " "))) }, "Subject", Type.subject, Modifier.heightIn(min = 48.dp), action = ImeAction.Next)
            Spacer(Modifier.height(16.dp))
            Field(state.body, { actions.change(state.copy(body = it)) }, if (state.isReply) "Write your reply" else "Write your message", Type.reading, Modifier.focusRequester(bodyFocus).defaultMinSize(minHeight = 160.dp))
            if (state.quote.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Quiet(if (quote) "Hide original" else "Original included", { quote = !quote }, color = colors.muted, style = Type.small, pad = 0.dp)
                    Quiet("Leave it out", actions.dropQuote, color = colors.muted, style = Type.small, pad = 0.dp)
                }
                if (quote) Words(state.quote.take(4000), Type.small, color = colors.muted)
            }
        }
        state.files.forEach { f -> FileRow(f.name, f.mime, When.size(f.size), true, { actions.removeFile(f) }) {} }
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = Margin, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.clip, "Attach a file", actions.attach)
            IconAction(Icons.photo, "Add a photo", actions.photo)
            Spacer(Modifier.weight(1f))
            if (state.saved) Words("Draft saved on this phone", Type.small, color = colors.muted)
        }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: String, style: TextStyle, modifier: Modifier = Modifier, action: ImeAction = ImeAction.Default) {
    // The field owns the cursor. Outside changes, such as a restored draft, still win.
    var own by remember { mutableStateOf(TextFieldValue(value, TextRange(0))) }
    if (own.text != value) own = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        own, { val changed = it.text != own.text; own = it; if (changed) onChange(it.text) }, modifier.fillMaxWidth().semantics { contentDescription = hint },
        textStyle = style.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
        decorationBox = { inner -> Box { if (value.isEmpty()) Words(hint, style, color = colors.muted); inner() } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun People(label: String, list: List<Address>, typed: String, onChange: (List<Address>, String) -> Unit, contacts: suspend (String) -> List<Contact>, modifier: Modifier = Modifier, focus: FocusRequester? = null) {
    var found by remember { mutableStateOf(emptyList<Contact>()) }
    LaunchedEffect(typed) { found = if (typed.trim().length < 2) emptyList() else contacts(typed.trim()) }
    fun commit(text: String) {
        val (a, rest) = Addresses.split(text)
        if (a.isNotEmpty()) onChange((list + a).distinctBy { it.email.lowercase() }, rest) else if (text != typed) onChange(list, text)
    }
    Column(modifier) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.width(48.dp).heightIn(min = 48.dp), Alignment.CenterStart) { Words(label, Type.body, color = colors.muted) }
            FlowRow(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                list.forEach { a ->
                    Row(
                        Modifier.clickable(role = Role.Button, onClickLabel = "Remove") { onChange(list - a, typed) }.heightIn(min = 48.dp).semantics(mergeDescendants = true) {},
                        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
                    ) { Words(a.name.ifEmpty { a.email }, Type.bodyMedium, Modifier.weight(1f, false), maxLines = 1); Glyph(Icons.close, size = 14.dp, tint = colors.muted) }
                }
                BasicTextField(
                    typed, { if (it.endsWith(",") || it.endsWith(";") || (it.endsWith(" ") && '@' in it)) commit(it) else onChange(list, it) },
                    Modifier.widthIn(min = 96.dp).weight(1f).heightIn(min = 48.dp).then(focus?.let { Modifier.focusRequester(it) } ?: Modifier)
                        .onFocusChanged { if (!it.isFocused) commit(typed) }.semantics { contentDescription = label },
                    textStyle = Type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions { commit(typed); defaultKeyboardAction(ImeAction.Next) },
                    decorationBox = { Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) { it() } },
                )
            }
        }
        found.filter { c -> list.none { it.email.equals(c.fromEmail, true) } }.forEach { c ->
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onChange(list + Address(c.fromName, c.fromEmail), "") }.padding(start = 48.dp, top = 6.dp, bottom = 6.dp),
            ) { Words(c.fromName, Type.body, maxLines = 1); Words(c.fromEmail, Type.small, color = colors.muted, maxLines = 1) }
        }
    }
}
