package com.openvibes.icongallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.openvibes.icongallery.*
import kotlinx.coroutines.launch

@Composable
fun Viewer(m: AppModel) {
    val api = m.api ?: return
    // the last picture stays in view while the room fades out
    var shown by remember { mutableStateOf(m.open) }
    LaunchedEffect(m.open) { m.open?.let { shown = it } }
    val at = m.items.indexOfFirst { it.id == shown }
    val item = m.items.getOrNull(at)
    if (m.open != null) BackHandler { m.open = null }
    if (item == null) {
        LaunchedEffect(m.loading, m.items.isEmpty()) { if (!m.loading && m.items.isEmpty() && m.summary != null) m.open = null }
        Box(Modifier.fillMaxSize().background(Ink.bg))
        return
    }

    val layout = m.summary?.kinds?.firstOrNull { it.key == item.kind }?.layout
    var details by remember { mutableStateOf(m.testDetails) }
    var preview by remember { mutableStateOf(m.testPreview) }
    var hangAs by remember { mutableStateOf(false) }
    val tint by animateColorAsState(lerp(Ink.bg, hex(item.palette.firstOrNull()), if (item.palette.isEmpty()) 0f else .16f), label = "tint")
    val ctx = LocalContext.current

    if (preview) {
        BackHandler { preview = false }
        LaunchedEffect(Unit) { m.fetchProps() }
        OnAPhone(m, api, item, layout == "icons") { preview = false }
        return
    }

    Column(Modifier.fillMaxSize().background(tint).clickable(remember { MutableInteractionSource() }, null) {}.systemBarsPadding().displayCutoutPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ m.open = null }) { Icon(Icons.Rounded.Close, "Close") }
            Spacer(Modifier.weight(1f))
            Text("${at + 1} of ${m.total.coerceAtLeast(m.items.size)}", color = Ink.dim, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            if (item.trashed) Spacer(Modifier.width(48.dp)) else IconButton({ m.favorite(item) }) {
                Icon(if (item.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (item.favorite) "Remove from favourites" else "Favourite", tint = if (item.favorite) Ink.gilt else Ink.text)
            }
        }

        Pages(m, at, Modifier.weight(1f)) { i, zoomed -> Picture(i, api, m.summary?.kinds?.firstOrNull { it.key == i.kind }?.layout, zoomed) }

        Column(Modifier.fillMaxWidth().padding(20.dp, 14.dp, 20.dp, 10.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${item.ext.uppercase()}, ${item.width} × ${item.height}, ${bytes(item.size)}", Modifier.padding(top = 2.dp), color = Ink.dim, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            if (item.trashed) Button({ m.restore(item) }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp)) { Text("Put it back on the wall") }
            else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Act(Icons.Rounded.Download, "Save") { m.save(item) }
                Act(Icons.Rounded.Share, "Share") { m.share(item) { try { ctx.startActivity(it) } catch (e: Exception) { m.note = Note("There's no app to share it with.") } } }
                if (layout != "frames") Act(Icons.Rounded.Smartphone, "On a phone") { preview = true }
                if (layout != "icons" && layout != "frames") Act(Icons.Rounded.Wallpaper, "Wallpaper") { hangAs = true }
                Act(Icons.Rounded.Tune, "Details") { details = true }
            }
        }
    }
    m.busy?.let {
        Box(Modifier.fillMaxSize().padding(bottom = 150.dp), Alignment.BottomCenter) {
            Row(Modifier.navigationBarsPadding().clip(CircleShape).background(Ink.panel2).padding(16.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(it)
            }
        }
    }
    if (hangAs) HangAs({ hangAs = false }) { home, lock -> hangAs = false; m.wallpaper(item, home, lock) }
    if (details) Details(m, item) { details = false; m.testDetails = false }
}

@Composable
private fun Act(icon: ImageVector, name: String, go: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = go).widthIn(min = 64.dp).padding(6.dp, 8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(23.dp), Ink.text)
        Text(name, color = Ink.dim, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pages(m: AppModel, at: Int, modifier: Modifier, page: @Composable (Item, (Boolean) -> Unit) -> Unit) {
    val pager = rememberPagerState(at.coerceAtLeast(0)) { m.items.size }
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(m.open, m.items) {
        val want = m.items.indexOfFirst { it.id == m.open }
        if (want >= 0 && want != pager.currentPage && !pager.isScrollInProgress) pager.scrollToPage(want)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p ->
            zoomed = false
            if (m.open != null) m.items.getOrNull(p)?.let { m.open = it.id }
            if (p >= m.items.size - 4) m.more()
        }
    }
    HorizontalPager(pager, modifier.fillMaxWidth(), userScrollEnabled = !zoomed, key = { m.items.getOrNull(it)?.id ?: "page$it" }, pageSpacing = 16.dp) { p ->
        m.items.getOrNull(p)?.let { page(it) { z -> if (p == pager.settledPage) zoomed = z } }
    }
}

/** A picture that can be pinched, dragged and double-tapped. */
@Composable
private fun Picture(i: Item, api: Api, layout: String?, onZoom: (Boolean) -> Unit) {
    val scale = remember { Animatable(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    fun keep(o: Offset, s: Float) = Offset(o.x.coerceIn(-size.width * (s - 1) / 2, size.width * (s - 1) / 2), o.y.coerceIn(-size.height * (s - 1) / 2, size.height * (s - 1) / 2))
    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { spot ->
                val to = if (scale.value > 1f) 1f else 2.5f
                val away = Offset(size.width / 2f - spot.x, size.height / 2f - spot.y) * (to - 1)
                onZoom(to > 1f)
                scope.launch { scale.animateTo(to) { move = if (to == 1f) keep(move, value) else keep(away * ((value - 1) / (to - 1)), value) } }
            })
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } > 1 || scale.value > 1f) {
                        val s = (scale.value * e.calculateZoom()).coerceIn(1f, 8f)
                        move = keep(move + e.calculatePan(), s)
                        scope.launch { scale.snapTo(s) }
                        onZoom(s > 1f)
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (e.changes.any { it.pressed })
            }
        },
        Alignment.Center,
    ) {
        val fit = when (layout) {
            "icons" -> Modifier.padding(44.dp).aspectRatio(1f).clip(RoundedCornerShape(percent = 22))
            else -> Modifier.padding(horizontal = 14.dp).fillMaxSize()
        }
        Box(Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value; translationX = move.x; translationY = move.y }, Alignment.Center) {
            AsyncImage(api.small(i.id, i.v), null, fit, contentScale = ContentScale.Fit)
            AsyncImage(api.large(i.id, i.v), i.title, fit, contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun HangAs(close: () -> Unit, go: (Boolean, Boolean) -> Unit) {
    AlertDialog(close, containerColor = Ink.panel2, shape = RoundedCornerShape(14.dp), title = { Text("Set as wallpaper") }, text = {
        Column {
            for ((name, home, lock) in listOf(Triple("Home screen", true, false), Triple("Lock screen", false, true), Triple("Both", true, true)))
                Text(name, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { go(home, lock) }.padding(8.dp, 15.dp), color = Ink.text, fontSize = 16.sp)
        }
    }, confirmButton = { TextButton(close) { Text("Cancel") } })
}

/** The picture where it would live: an icon on a home screen, anything else as the lock screen. */
@Composable
private fun OnAPhone(m: AppModel, api: Api, i: Item, icon: Boolean, close: () -> Unit) {
    val shadow = TextStyle(color = Color.White, shadow = Shadow(Color(0x99000000), Offset(0f, 2f), 8f))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(hex(i.palette.getOrNull(1) ?: i.palette.firstOrNull()), Ink.bg))).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = close)) {
        val (icons, walls) = m.props ?: (emptyList<Item>() to emptyList())
        val behind = if (icon) walls.filter { it.ratio < 1f }.ifEmpty { walls }.firstOrNull() else i
        if (behind != null) AsyncImage(api.large(behind.id, behind.v), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (icon) {
            val all = (listOf(i) + icons.filter { it.id != i.id }).take(20)
            Column(Modifier.systemBarsPadding().padding(18.dp, 34.dp), Arrangement.spacedBy(20.dp)) {
                for (row in all.chunked(4)) Row(Modifier.fillMaxWidth()) {
                    for (x in row) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(api.small(x.id, x.v), x.title, Modifier.size(60.dp).clip(if (i.platform == "android") CircleShape else RoundedCornerShape(percent = 23)), contentScale = ContentScale.Crop)
                        Text(x.title, Modifier.padding(horizontal = 4.dp, vertical = 6.dp), style = shadow, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else Column(Modifier.fillMaxWidth().systemBarsPadding().padding(top = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Friday 9 October", style = shadow, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text("9:41", style = shadow, fontSize = 92.sp, fontWeight = FontWeight.Medium, letterSpacing = (-3).sp, lineHeight = 100.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Details(m: AppModel, i: Item, close: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    var title by remember(i.id) { mutableStateOf(i.title) }
    var tags by remember(i.id) { mutableStateOf(i.tags.joinToString(", ")) }
    var note by remember(i.id) { mutableStateOf(i.note) }
    var source by remember(i.id) { mutableStateOf(i.source) }
    var newRoom by remember { mutableStateOf(false) }
    val done = {
        val changes = buildList {
            if (title.isNotBlank() && title.trim() != i.title) add("title" to title.trim())
            if (tagsOf(tags) != i.tags) add("tags" to tagsOf(tags))
            if (note.trim() != i.note) add("note" to note.trim())
            if (source.trim() != i.source) add("source" to source.trim())
        }
        if (changes.isNotEmpty()) m.edit(i, *changes.toTypedArray())
        close()
    }
    ModalBottomSheet(done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.panel, contentColor = Ink.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 24.dp), Arrangement.spacedBy(18.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(8.dp))) {
                for (c in i.palette) Box(Modifier.weight(1f).fillMaxHeight().background(hex(c)).clickable {
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE).let { it as ClipboardManager }.setPrimaryClip(ClipData.newPlainText("Colour", c.uppercase()))
                    if (Build.VERSION.SDK_INT < 33) m.note = Note("Copied ${c.uppercase()}")
                }.semantics { contentDescription = "Copy ${c.uppercase()}" })
            }
            val next = KeyboardOptions(imeAction = ImeAction.Next)
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true, keyboardOptions = next)
            Group("Kind") { for (k in m.summary?.kinds.orEmpty()) Chip(k.name, i.kind == k.key) { if (i.kind != k.key) m.edit(i, "kind" to k.key) } }
            if (m.summary?.kinds?.firstOrNull { it.key == i.kind }?.layout == "icons") Group("Platform") {
                for ((key, name) in listOf("ios" to "iOS", "android" to "Android", "mac" to "Mac", "web" to "Web")) Chip(name, i.platform == key) { m.edit(i, "platform" to if (i.platform == key) "" else key) }
            }
            Group("Collections") {
                for (r in m.summary?.rooms.orEmpty()) { val on = r.id in i.collections; Chip(r.name, on) { m.room(i, r.id, !on) } }
                Chip("New", false, Icons.Rounded.Add) { newRoom = true }
            }
            OutlinedTextField(tags, { tags = it }, Modifier.fillMaxWidth(), label = { Text("Tags, with commas between") }, singleLine = true, keyboardOptions = next)
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note") }, minLines = 2)
            OutlinedTextField(source, { source = it }, Modifier.fillMaxWidth(), label = { Text("From") }, placeholder = { Text("A link, or who made it") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                TextButton({ close(); m.trash(i) }, colors = ButtonDefaults.textButtonColors(contentColor = Ink.bad)) { Text("Move to trash") }
                Button(done, shape = RoundedCornerShape(8.dp)) { Text("Done", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
    if (newRoom) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ newRoom = false }, containerColor = Ink.panel2, shape = RoundedCornerShape(14.dp), title = { Text("New collection") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ newRoom = false; m.newRoom(i, name) }, enabled = name.isNotBlank()) { Text("Make it") } },
            dismissButton = { TextButton({ newRoom = false }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(name: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
}
