package com.openvibes.icongallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.openvibes.icongallery.AppModel
import com.openvibes.icongallery.Look
import com.openvibes.icongallery.R
import com.openvibes.icongallery.Screen

@Composable
fun Root(m: AppModel) {
    val bar = remember { SnackbarHostState() }
    LaunchedEffect(m.note) {
        val n = m.note ?: return@LaunchedEffect
        val done = bar.showSnackbar(n.text, n.action, duration = if (n.action != null) SnackbarDuration.Long else SnackbarDuration.Short)
        if (done == SnackbarResult.ActionPerformed) n.run()
        if (m.note === n) m.note = null
    }
    Surface(Modifier.fillMaxSize(), color = Ink.bg) {
        Box {
            if (m.api == null) SignIn(m) else {
                BackHandler(m.open == null && (m.screen != Screen.Wall || !m.look.home || m.searching)) {
                    if (m.screen != Screen.Wall) m.screen = Screen.Wall else m.go(Look())
                }
                Gallery(m)
                AnimatedVisibility(m.open != null, enter = fadeIn(), exit = fadeOut()) { Viewer(m) }
            }
            SnackbarHost(bar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = if (m.open != null) 150.dp else 72.dp)) {
                Snackbar(it, containerColor = Ink.panel2, contentColor = Ink.text, actionColor = Ink.gilt, shape = RoundedCornerShape(8.dp))
            }
        }
    }
}

@Composable
fun Mark(size: Int, modifier: Modifier = Modifier) {
    // the launcher icon's drawing sits in the middle 60% of its canvas
    Box(modifier.size(size.dp).clip(RoundedCornerShape(percent = 23)).background(Ink.panel), Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize((size * 1.5).dp))
    }
}

@Composable
private fun SignIn(m: AppModel) {
    var server by rememberSaveable { mutableStateOf(m.session.server) }
    var email by rememberSaveable { mutableStateOf(m.session.email) }
    var password by remember { mutableStateOf("") }
    val ready = server.isNotBlank() && email.isNotBlank() && password.isNotEmpty() && !m.signingIn
    fun go() { if (ready) m.signIn(server, email, password) }
    val turn = remember { androidx.compose.animation.core.Animatable(9f) }
    LaunchedEffect(Unit) { turn.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = .12f, stiffness = 60f)) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp), Arrangement.Center) {
        Mark(84, Modifier.graphicsLayer { rotationZ = turn.value; transformOrigin = TransformOrigin(.5f, .1f) })
        Spacer(Modifier.height(26.dp))
        Text("Hang what you love.", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text("Sign in to your Icon Gallery server.", color = Ink.dim)
        Spacer(Modifier.height(26.dp))
        val field = Modifier.fillMaxWidth().widthIn(max = 460.dp)
        OutlinedTextField(server, { server = it }, field, label = { Text("Server address") }, placeholder = { Text("my-server:8870") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(email, { email = it }, field, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(password, { password = it }, field, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }))
        m.signInProblem?.let { Text(it, Modifier.padding(top = 14.dp), color = Ink.bad) }
        Spacer(Modifier.height(20.dp))
        Button(::go, field.height(50.dp), enabled = ready, shape = RoundedCornerShape(8.dp)) {
            if (m.signingIn) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Sign in", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(14.dp))
        Text("No account yet? Open the same address in a browser to make one.", color = Ink.dim, style = MaterialTheme.typography.bodySmall)
    }
}
