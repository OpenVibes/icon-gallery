package com.openvibes.icongallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.openvibes.icongallery.*

@Composable
fun Account(m: AppModel) {
    val links = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ m.screen = Screen.Wall }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text("Account", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleLarge)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(20.dp, 8.dp)) {
        Text(m.session.email, style = MaterialTheme.typography.titleMedium)
        Text(m.session.server.substringAfter("://"), color = Ink.dim)
        Spacer(Modifier.height(20.dp))
        m.summary?.let { s ->
            Line("Pictures", "${s.total}, ${bytes(s.bytes)}") { m.go(Look()) }
            Line("Favourites", "${s.favorites}") { m.go(Look(favorite = true)) }
            Line("Trash", "${s.trash}") { m.go(Look(trash = true)) }
        }
        Line("Kinds, API keys and password", "In the browser") { try { links.openUri(m.session.server + "/app/#/account") } catch (e: Exception) { m.note = Note("There's no browser to open it in.") } }
        Line("Version", BuildConfig.VERSION_NAME)
        Spacer(Modifier.height(26.dp))
        OutlinedButton({ m.signOut() }, shape = RoundedCornerShape(8.dp)) { Text("Sign out") }
    }
}

@Composable
private fun Line(name: String, value: String, go: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (go != null) Modifier.clickable(onClick = go) else Modifier).heightIn(min = 56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(name)
        Text(value, color = Ink.dim)
    }
    HorizontalDivider(color = Ink.line)
}
