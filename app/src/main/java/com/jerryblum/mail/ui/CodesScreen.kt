package com.jerryblum.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jerryblum.mail.data.CodeEntity
import kotlinx.coroutines.delay

/** Spaces a code the way people read it aloud. The copied code has no spaces. */
internal fun spaced(code: String) = when (code.length) {
    6 -> code.chunked(3).joinToString(" ")
    8 -> code.chunked(4).joinToString(" ")
    else -> code
}

@Composable
fun CodesScreen(codes: List<CodeEntity>?, onBack: () -> Unit, onOpen: (String) -> Unit, onCopy: (String) -> Unit, now: Long = System.currentTimeMillis()) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(colors.paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { IconAction(Icons.back, "Back to inbox", onBack) }
        LazyColumn(contentPadding = PaddingValues(bottom = bottom + 32.dp)) {
            item("title") { Heading("Codes", Type.screen, Modifier.padding(horizontal = Margin, vertical = 4.dp)) }
            when {
                codes == null -> items(3) { RowSkeleton(it) }
                codes.isEmpty() -> item("empty") { Pause("No codes yet", "When a sign-in or security code arrives, it will be here, ready to copy.") }
                else -> items(codes, { it.messageId }) { c -> Code(c, c == codes.first() && now - c.date < 20 * 60_000, onOpen, onCopy) }
            }
        }
    }
}

@Composable
private fun Code(c: CodeEntity, fresh: Boolean, onOpen: (String) -> Unit, onCopy: (String) -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2_000); copied = false } }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open message") { onOpen(c.threadId) }.padding(horizontal = Margin, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            Words(c.sender, if (fresh) Type.nameBold else Type.name, Modifier.weight(1f).alignByBaseline(), maxLines = 1)
            Words(remember(c.date) { When.short(context, c.date) }, Type.tiny, Modifier.alignByBaseline(), colors.muted)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            BasicText(
                spaced(c.code), Modifier.weight(1f).semantics { contentDescription = c.code.toList().joinToString(" ") },
                Type.code.copy(color = if (fresh) colors.ink else colors.muted), maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(20.sp, 44.sp, 1.sp),
            )
            val copy = { onCopy(c.code); copied = true }
            if (fresh) Primary(if (copied) "Copied" else "Copy", copy, height = 48.dp)
            else Box(
                Modifier.clip(RoundedCornerShape(24.dp)).background(colors.tile).clickable(role = Role.Button, onClick = copy)
                    .defaultMinSize(minHeight = 48.dp).padding(horizontal = 24.dp), Alignment.Center,
            ) { Words(if (copied) "Copied" else "Copy", Type.action, maxLines = 1) }
        }
    }
}
