package com.jerryblum.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
fun WelcomeScreen(problem: String?, busy: Boolean, onSignIn: () -> Unit) = Column(
    Modifier.fillMaxSize().background(colors.paper).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Margin),
) {
    Spacer(Modifier.height(160.dp))
    Heading("Your mail,\nwell kept", Type.greeting)
    Spacer(Modifier.height(20.dp))
    Words("The important things first. Parcels and codes in their own place. Everything stays on this phone, and nothing is sent or deleted unless you do it.", Type.lead, color = colors.muted)
    Spacer(Modifier.height(40.dp))
    Primary(if (busy) "Waiting for Google" else "Continue with Google", { if (!busy) onSignIn() }, Modifier.fillMaxWidth())
    if (problem != null) Words(problem, Type.body, Modifier.padding(top = 20.dp).semantics { liveRegion = LiveRegionMode.Polite })
    Words("Google will ask to let this app read, send and organise your mail. It cannot permanently delete anything.", Type.small, Modifier.padding(vertical = 24.dp), colors.muted)
}

@Composable
fun SettingsScreen(account: String, pictures: Boolean, openings: List<Int>, onPictures: (Boolean) -> Unit, onBack: () -> Unit, onSignOut: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(colors.paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { IconAction(Icons.back, "Back to inbox", onBack) }
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = Margin)) {
            Heading("Settings", Type.screen, Modifier.padding(vertical = 4.dp))
            Heading("Privacy", Type.section, Modifier.padding(top = 28.dp, bottom = 4.dp))
            SwitchLine("Show pictures in mail", "Tracking pixels are blocked either way", pictures, onPictures)
            Words("Mail, codes and orders are sorted on this phone and never leave it.", Type.small, Modifier.padding(top = 8.dp), colors.muted)
            Heading("Speed", Type.section, Modifier.padding(top = 32.dp, bottom = 4.dp))
            if (openings.isEmpty()) Words("Opening times will appear here.", Type.body, color = colors.muted)
            else {
                val sorted = openings.sorted()
                fun s(ms: Int) = String.format(Locale.getDefault(), "%.2f s", ms / 1000.0)
                Words("Your inbox opens in ${s(sorted[sorted.size / 2])}", Type.body)
                Words("Typical of the last ${openings.size}. Slowest ${s(sorted.last())}, latest ${s(openings.last())}.", Type.small, color = colors.muted)
            }
            Heading("Account", Type.section, Modifier.padding(top = 32.dp, bottom = 4.dp))
            Words(account, Type.body)
            if (!sure) Quiet("Sign out", { sure = true }, pad = 0.dp)
            else {
                Words("This removes all mail and drafts from this phone. Your Gmail stays as it is.", Type.body, Modifier.padding(top = 12.dp), colors.muted)
                Row { Quiet("Sign out and remove", onSignOut, pad = 0.dp); Spacer(Modifier.weight(1f)); Quiet("Keep", { sure = false }) }
            }
            Words("Set in Fraunces and Inter, both under the SIL Open Font License.", Type.small, Modifier.padding(vertical = 32.dp), colors.muted)
        }
    }
}
