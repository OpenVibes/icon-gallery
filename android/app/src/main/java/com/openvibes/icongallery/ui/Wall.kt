package com.openvibes.icongallery.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.openvibes.icongallery.*

fun hex(s: String?): Color = try { Color(android.graphics.Color.parseColor(s)) } catch (e: Exception) { Ink.panel2 }

val COLORS = mapOf(
    "red" to Color(0xFFD64533), "orange" to Color(0xFFE8913A), "yellow" to Color(0xFFF2D04B), "green" to Color(0xFF5CAF5F), "teal" to Color(0xFF4CA6A3),
    "blue" to Color(0xFF4470DE), "purple" to Color(0xFF8A58D0), "pink" to Color(0xFFDB6BA5), "black" to Color(0xFF0A0A0A), "white" to Color(0xFFF5F5F5),
)

@Composable
fun Gallery(m: AppModel) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        when (m.screen) {
            Screen.Account -> Account(m)
            else -> {
                TopBar(m)
                Tabs(m)
                HorizontalDivider(color = Ink.line)
                Box(Modifier.weight(1f)) {
                    if (m.screen == Screen.Rooms) Rooms(m) else Wall(m)
                    Column(Modifier.align(Alignment.BottomEnd).fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalAlignment = Alignment.End) {
                        Hangings(m)
                        if (!m.look.trash) AddButton(m)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(m: AppModel) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (m.searching) {
            var words by remember { mutableStateOf(m.look.q) }
            val focus = remember { FocusRequester() }
            val keys = LocalSoftwareKeyboardController.current
            LaunchedEffect(Unit) { if (m.look.q.isEmpty()) focus.requestFocus() }
            IconButton({ m.searching = false; m.go(m.look.copy(q = "")) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Stop searching") }
            BasicTextField(
                words, { words = it; m.search(it) }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.text, fontSize = 18.sp), cursorBrush = SolidColor(Ink.gilt),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keys?.hide() }),
                decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (words.isEmpty()) Text("Search words and tags", color = Ink.dim, fontSize = 18.sp); inner() } },
            )
            if (words.isNotEmpty()) IconButton({ words = ""; m.search("") }) { Icon(Icons.Rounded.Close, "Clear") }
        } else {
            Mark(36)
            Text("Icon Gallery", Modifier.weight(1f).padding(start = 11.dp), style = MaterialTheme.typography.titleLarge)
            IconButton({ m.screen = Screen.Wall; m.searching = true }) { Icon(Icons.Rounded.Search, "Search") }
            IconButton({ m.screen = Screen.Account }) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Ink.panel2).border(1.dp, Ink.line, CircleShape), Alignment.Center) {
                    Text(m.session.email.take(1).uppercase(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun Tabs(m: AppModel) {
    val s = m.summary
    val along = rememberScrollState()
    val which = if (m.screen == Screen.Rooms || m.look.collection.isNotEmpty()) 99 else (s?.kinds?.indexOfFirst { it.key == m.look.kind } ?: -1) + 1
    // brings the chosen tab into view
    LaunchedEffect(which, along.maxValue) { val n = s?.kinds?.size ?: return@LaunchedEffect; along.animateScrollTo(along.maxValue * which.coerceAtMost(n + 1) / (n + 1)) }
    Row(Modifier.fillMaxWidth().horizontalScroll(along).padding(horizontal = 6.dp)) {
        val wall = m.screen == Screen.Wall
        Tab("Everything", s?.total, wall && m.look.kind.isEmpty() && m.look.collection.isEmpty() && !m.look.trash) { m.go(Look(q = m.look.q)) }
        s?.kinds?.forEach { k -> Tab(k.name, k.count, wall && m.look.kind == k.key) { m.go(Look(kind = k.key, q = m.look.q)) } }
        Tab("Collections", s?.rooms?.size, m.screen == Screen.Rooms || m.look.collection.isNotEmpty()) { m.screen = Screen.Rooms }
    }
}

@Composable
private fun Tab(name: String, count: Int?, on: Boolean, go: () -> Unit) {
    Row(
        Modifier.clickable(role = Role.Tab, onClick = go).semantics { selected = on }.drawBehind {
            if (on) drawRect(Ink.gilt, Offset(10.dp.toPx(), size.height - 3.dp.toPx()), Size(size.width - 20.dp.toPx(), 3.dp.toPx()))
        }.padding(horizontal = 10.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(name, color = if (on) Ink.text else Ink.dim, fontWeight = FontWeight.Medium)
        if (count != null) Text("$count", color = Ink.dim, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Wall(m: AppModel) {
    val api = m.api ?: return
    val kind = m.summary?.kinds?.firstOrNull { it.key == m.look.kind }
    val layouts = m.summary?.kinds?.associate { it.key to it.layout }.orEmpty()
    val seen = remember(m.look) { mutableSetOf<String>() }
    PullToRefreshBox(m.loading && m.items.isNotEmpty(), { m.load() }, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gap = 8.dp
            val inner = maxWidth - 24.dp
            val icons = kind?.layout == "icons"
            val target = when (kind?.layout) { "wide" -> 210.dp; "frames" -> 200.dp; else -> 168.dp }
            val across = (inner / 86.dp).toInt().coerceAtLeast(3)
            val rows = remember(m.items, inner, icons, target) {
                if (icons) m.items.indices.chunked(across).map { Row(it.first(), it.size, 0f) }
                else justify(m.items.map(::tileRatio), inner.value, target.value, gap.value)
            }
            val state = remember(m.look.copy(q = "")) { androidx.compose.foundation.lazy.LazyListState() }
            val nearEnd by remember(state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 5 } }
            LaunchedEffect(nearEnd, m.items.size) { if (nearEnd && m.items.isNotEmpty()) m.more() }
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 130.dp), verticalArrangement = Arrangement.spacedBy(if (icons) 18.dp else gap)) {
                item { Filters(m) }
                if (m.items.isEmpty()) item { Nothing(m) }
                items(rows, key = { m.items.getOrNull(it.start)?.id ?: "row${it.start}" }) { r ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (icons) 14.dp else gap)) {
                        for (at in r.start until r.start + r.count) {
                            val i = m.items.getOrNull(at) ?: continue
                            val fresh = remember(i.id) { seen.add(i.id) }
                            val n = at - r.start + 3
                            val size = if (icons) Modifier.weight(1f) else Modifier.width((tileRatio(i) * r.height).dp).height(r.height.dp)
                            key(i.id) {
                                if (icons) IconTile(i, api, size.hung(n, fresh)) { m.open = i.id }
                                else Tile(i, api, layouts[i.kind], size.hung(n, fresh)) { m.open = i.id }
                            }
                        }
                        if (icons) repeat(across - r.count) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Filters(m: AppModel) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        val l = m.look
        val room = m.summary?.rooms?.firstOrNull { it.id == l.collection }
        if (room != null) Chip(room.name, true, Icons.Rounded.Close) { m.go(Look()) }
        if (l.trash) { Chip("Trash", true, Icons.Rounded.Close) { m.go(Look()) }; return@Row }
        Chip("Favourites", l.favorite, Icons.Rounded.FavoriteBorder) { m.go(l.copy(favorite = !l.favorite)) }
        Spacer(Modifier.width(4.dp))
        for (c in m.summary?.colors.orEmpty()) {
            val on = l.color == c
            Box(Modifier.size(38.dp).clip(CircleShape).clickable { m.go(l.copy(color = if (on) "" else c)) }.semantics { contentDescription = c; selected = on }, Alignment.Center) {
                if (on) Box(Modifier.size(26.dp).border(2.dp, Ink.gilt, CircleShape))
                Box(Modifier.size(18.dp).clip(CircleShape).background(COLORS[c] ?: Ink.dim).border(1.dp, Color(0x33FFFFFF), CircleShape))
            }
        }
    }
}

@Composable
fun Chip(text: String, on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, go: () -> Unit) {
    val ink = if (on) Ink.bg else Ink.dim
    Row(
        Modifier.height(36.dp).clip(CircleShape).background(if (on) Ink.text else Color.Transparent).border(1.dp, if (on) Ink.text else Ink.line, CircleShape)
            .clickable(onClick = go).semantics { selected = on }.padding(horizontal = 13.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), ink)
        Text(text, color = ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
private fun Tile(i: Item, api: Api, layout: String?, modifier: Modifier, open: () -> Unit) {
    val plain = layout == "frames" || layout == "icons" || i.alpha
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (layout == "frames") Ink.frame else if (plain) Ink.panel else hex(i.palette.firstOrNull()).copy(alpha = .45f))
            .clickable(remember { MutableInteractionSource() }, null, onClick = open),
        Alignment.Center,
    ) {
        val fit = when (layout) {
            "icons" -> Modifier.fillMaxSize(.66f).clip(RoundedCornerShape(percent = 22))
            "frames" -> Modifier.fillMaxSize().padding(12.dp)
            else -> Modifier.fillMaxSize()
        }
        AsyncImage(api.small(i.id, i.v), i.title, fit, contentScale = if (plain) ContentScale.Fit else ContentScale.Crop)
        if (i.favorite) Icon(Icons.Rounded.Favorite, "Favourite", Modifier.align(Alignment.TopEnd).padding(8.dp).size(17.dp), Ink.gilt)
    }
}

@Composable
private fun IconTile(i: Item, api: Api, modifier: Modifier, open: () -> Unit) {
    Column(modifier.clickable(remember { MutableInteractionSource() }, null, onClick = open), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            AsyncImage(api.small(i.id, i.v), i.title, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(percent = 22)), contentScale = ContentScale.Fit)
            if (i.favorite) Icon(Icons.Rounded.Favorite, "Favourite", Modifier.align(Alignment.TopEnd).padding(7.dp).size(14.dp), Ink.gilt)
        }
        Text(i.title, Modifier.padding(top = 7.dp), color = Ink.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Nothing(m: AppModel) {
    Column(Modifier.fillMaxWidth().padding(24.dp, 90.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        val l = m.look
        when {
            m.problem != null -> {
                Text(m.problem.orEmpty(), color = Ink.dim, textAlign = TextAlign.Center)
                OutlinedButton({ m.load() }, shape = RoundedCornerShape(8.dp)) { Text("Try again") }
            }
            m.loading || m.summary == null -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            l.trash -> Text("The trash is empty.", color = Ink.dim)
            l.q.isNotBlank() || l.color.isNotEmpty() || l.favorite -> {
                Text("Nothing here matches.", style = MaterialTheme.typography.titleMedium)
                OutlinedButton({ m.go(Look(kind = l.kind, collection = l.collection)) }, shape = RoundedCornerShape(8.dp)) { Text("Clear the filters") }
            }
            else -> {
                Mark(76)
                Text("An empty wall", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleLarge)
                Text("Add a picture here, or share one to Icon Gallery from any app.", color = Ink.dim, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun AddButton(m: AppModel) {
    var menu by remember { mutableStateOf(false) }
    val take = { uris: List<Uri> -> if (uris.isNotEmpty()) m.hang(uris) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60), take)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), take)
    Box {
        ExtendedFloatingActionButton({ menu = true }, shape = RoundedCornerShape(14.dp), containerColor = Ink.gilt, contentColor = Ink.onGilt) {
            Icon(Icons.Rounded.Add, null)
            Text("Add", Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
        }
        DropdownMenu(menu, { menu = false }, containerColor = Ink.panel2) {
            DropdownMenuItem({ Text("From Photos") }, { menu = false; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, leadingIcon = { Icon(Icons.Rounded.Photo, null) })
            DropdownMenuItem({ Text("From Files") }, { menu = false; files.launch(arrayOf("image/*")) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) })
        }
    }
}

/** Pictures on their way to the server. */
@Composable
private fun Hangings(m: AppModel) {
    if (m.hanging.isEmpty()) return
    val bad = m.hanging.filter { it.error != null }
    val now = m.hanging.firstOrNull { it.error == null }
    Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().widthIn(max = 420.dp).clip(RoundedCornerShape(12.dp)).background(Ink.panel2).border(1.dp, Ink.line, RoundedCornerShape(12.dp)).padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
        if (now != null) {
            val left = m.hanging.size - bad.size
            Text(if (left == 1) "Hanging ${now.name}" else "Hanging $left pictures", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            LinearProgressIndicator({ now.progress }, Modifier.fillMaxWidth(), trackColor = Ink.line, drawStopIndicator = {})
        }
        for (b in bad.take(3)) Text("${b.name}: ${b.error}", color = Ink.bad, style = MaterialTheme.typography.bodySmall)
        if (bad.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.End) {
            TextButton({ m.hanging.removeAll(bad) }) { Text("Dismiss") }
            TextButton({ m.hanging.removeAll(bad); m.hang(bad.map { it.uri }) }) { Text("Try again") }
        }
    }
}

@Composable
private fun Rooms(m: AppModel) {
    val rooms = m.summary?.rooms.orEmpty()
    val api = m.api ?: return
    if (rooms.isEmpty()) {
        Text("No collections yet. Open a picture and tap Details to start one.", Modifier.fillMaxWidth().padding(40.dp, 90.dp), color = Ink.dim, textAlign = TextAlign.Center)
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(156.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 18.dp, 16.dp, 130.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(rooms, key = { it.id }) { r ->
            Column(Modifier.hung(rooms.indexOf(r), true).clickable(remember { MutableInteractionSource() }, null) { m.go(Look(collection = r.id)) }) {
                Covers(r, api)
                Text(r.name, Modifier.padding(top = 9.dp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pictures(r.count), color = Ink.dim, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Covers(r: Room, api: Api) {
    @Composable fun pic(at: Int, mod: Modifier) = AsyncImage(api.small(r.covers[at].first, r.covers[at].second), null, mod, contentScale = ContentScale.Crop)
    Row(Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(8.dp)).background(Ink.panel), Arrangement.spacedBy(3.dp)) {
        val n = r.covers.size
        if (n == 0) return@Row
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            pic(0, Modifier.weight(1f).fillMaxWidth())
            if (n == 4) pic(2, Modifier.weight(1f).fillMaxWidth())
        }
        if (n > 1) Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            pic(1, Modifier.weight(1f).fillMaxWidth())
            if (n > 2) pic(n - 1, Modifier.weight(1f).fillMaxWidth())
        }
    }
}
