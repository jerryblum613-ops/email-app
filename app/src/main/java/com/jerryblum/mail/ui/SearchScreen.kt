package com.jerryblum.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.jerryblum.mail.data.ThreadEntity

@Immutable
data class SearchState(val query: String = "", val rows: List<ThreadEntity>? = null, val asking: Boolean = false, val localOnly: Boolean = false)

@Composable
fun SearchScreen(state: SearchState, onQuery: (String) -> Unit, onBack: () -> Unit, onOpen: (ThreadEntity) -> Unit, focus: Boolean = true, rowModifier: @Composable (ThreadEntity) -> Modifier = { Modifier }) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    if (focus) LaunchedEffect(Unit) { if (state.query.isEmpty()) requester.requestFocus() }
    Column(Modifier.fillMaxSize().background(colors.paper).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.back, "Back", onBack)
            BasicTextField(
                state.query, onQuery, Modifier.weight(1f).padding(horizontal = 8.dp).focusRequester(requester).semantics { contentDescription = "Search mail" },
                textStyle = Type.lead.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { keyboard?.hide() },
                decorationBox = { field -> Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) { if (state.query.isEmpty()) Words("Search all mail", Type.lead, color = colors.muted); field() } },
            )
            if (state.query.isNotEmpty()) IconAction(Icons.close, "Clear", { onQuery("") })
        }
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp)) {
            val rows = state.rows
            when {
                state.query.isBlank() -> item { Pause("Find anything", "Try a name, a word you remember, or be exact: from:nora has:attachment") }
                rows == null || (rows.isEmpty() && state.asking) -> items(5) { RowSkeleton(it) }
                rows.isEmpty() -> item { Pause("Nothing found", if (state.localOnly) "Only mail saved on this phone was searched, because it is offline." else "No mail matches “${state.query}”. A shorter word may help.") }
                else -> {
                    if (state.localOnly) item { Words("Offline. Showing mail saved on this phone.", Type.small, Modifier.padding(horizontal = Margin, vertical = 8.dp), colors.muted) }
                    items(rows, { it.id }) { ThreadRow(it, { onOpen(it) }, rowModifier(it)) }
                }
            }
        }
    }
}
