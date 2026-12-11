package com.openvibes.icongallery

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

enum class Screen { Wall, Rooms, Account }

class Hanging(val uri: Uri) {
    var progress by mutableFloatStateOf(0f)
    var name by mutableStateOf("Picture")
    var error by mutableStateOf<String?>(null)
}

class Note(val text: String, val action: String? = null, val run: () -> Unit = {})

class AppModel(app: Application) : AndroidViewModel(app) {
    val session = (app as App).session
    private val http = (app as App).http
    var api by mutableStateOf(session.api(http))
        private set

    var screen by mutableStateOf(Screen.Wall)
    var look by mutableStateOf(Look())
        private set
    var searching by mutableStateOf(false)
    var summary by mutableStateOf<Summary?>(null)
        private set
    var items by mutableStateOf<List<Item>>(emptyList())
        private set
    var total by mutableStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var signingIn by mutableStateOf(false)
        private set
    var signInProblem by mutableStateOf<String?>(null)

    /** The picture in the viewing room. */
    var open by mutableStateOf<String?>(null)
    var note by mutableStateOf<Note?>(null)
    /** What the phone is busy with: "Saving", "Hanging it as your wallpaper"… */
    var busy by mutableStateOf<String?>(null)
        private set
    val hanging = mutableStateListOf<Hanging>()

    /** Layout checks, see MainActivity.test. */
    var testDetails by mutableStateOf(false)
    var testPreview by mutableStateOf(false)

    private var loadJob: Job? = null
    private val oneAtATime = Mutex()

    init { if (api != null) load() }

    private fun fail(e: Exception): String {
        if (e is ApiException && e.code == 401 && api != null) {
            forget()
            signInProblem = "You've been signed out. Sign in again."
        }
        return e.message ?: "Something went wrong."
    }

    /** Runs [f] and turns a failure into a message at the bottom of the screen. */
    private fun doing(what: String? = null, f: suspend (Api) -> Unit) {
        val a = api ?: return
        viewModelScope.launch {
            if (what != null) busy = what
            try {
                f(a)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = Note(fail(e))
            } finally {
                if (what != null) busy = null
            }
        }
    }

    // ---------------------------------------------------------------- signing in

    fun signIn(server: String, email: String, password: String, then: () -> Unit = {}) {
        if (signingIn) return
        signingIn = true
        signInProblem = null
        viewModelScope.launch {
            try {
                val base = tidyServer(server)
                val (token, who) = Api(http, base, null).login(email.trim(), password, Build.MODEL)
                session.server = base
                session.email = who
                session.token = token
                api = session.api(http)
                load()
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                signInProblem = e.message
            } finally {
                signingIn = false
            }
        }
    }

    private fun forget() {
        loadJob?.cancel()
        session.signOut()
        api = null
        open = null
        items = emptyList()
        summary = null
        props = null
        look = Look()
        screen = Screen.Wall
        val loader = getApplication<App>().imageLoader
        loader.memoryCache?.clear()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { @OptIn(coil.annotation.ExperimentalCoilApi::class) loader.diskCache?.clear() }
    }

    fun signOut() {
        val a = api
        forget()
        if (a != null) viewModelScope.launch { try { a.logout() } catch (e: ApiException) { } }
    }

    // ---------------------------------------------------------------- the wall

    fun go(l: Look) {
        screen = Screen.Wall
        if (!searching || l.q.isEmpty()) searching = l.q.isNotEmpty()
        look = l
        load()
    }

    fun search(words: String) {
        if (words == look.q) return
        look = look.copy(q = words)
        load(wait = 300)
    }

    fun load(wait: Long = 0, quiet: Boolean = false) {
        val a = api ?: return
        val l = look
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loading = !quiet
            problem = null
            try {
                if (wait > 0) delay(wait)
                val p = a.items(l, 0)
                items = p.items
                total = p.total
                summary = a.summary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val said = fail(e)
                if (quiet || items.isNotEmpty()) note = Note(said) else problem = said
            }
            loading = false
        }
    }

    fun more() {
        val a = api ?: return
        if (loadJob?.isActive == true || items.size >= total) return
        val l = look
        loadJob = viewModelScope.launch {
            try {
                val p = a.items(l, items.size)
                val have = items.mapTo(HashSet()) { it.id }
                items = items + p.items.filter { it.id !in have }
                total = if (p.items.isEmpty()) items.size else p.total
            } catch (e: ApiException) {
                note = Note(fail(e))
            }
        }
    }

    /** Back from another app: look again, quietly, unless something is being read or searched. */
    fun resumed() {
        if (api != null && open == null && loadJob?.isActive != true && items.size <= 120 && summary != null) load(quiet = true)
    }

    // ---------------------------------------------------------------- one picture

    private fun put(i: Item) { items = items.map { if (it.id == i.id) i else it } }
    private fun counts() = doing { summary = it.summary() }


    fun edit(i: Item, vararg changes: Pair<String, Any>) = doing { a ->
        val o = JSONObject()
        for ((k, v) in changes) o.put(k, if (v is List<*>) org.json.JSONArray(v) else v)
        put(a.edit(i.id, o))
        counts()
    }

    fun favorite(i: Item) {
        put(i.copy(favorite = !i.favorite))
        edit(i, "favorite" to !i.favorite)
    }

    fun room(i: Item, id: String, inIt: Boolean) = doing { a ->
        a.bulk(i.id, if (inIt) "collect" else "uncollect", id)
        put(a.item(i.id))
        counts()
    }

    fun newRoom(i: Item, name: String) = doing { a ->
        val id = a.addRoom(name.trim())
        a.bulk(i.id, "collect", id)
        put(a.item(i.id))
        counts()
    }

    private fun remove(i: Item) {
        val at = items.indexOfFirst { it.id == i.id }
        if (at < 0) return
        items = items.filter { it.id != i.id }
        total = (total - 1).coerceAtLeast(0)
        if (open == i.id) open = items.getOrNull(at)?.id ?: items.lastOrNull()?.id
    }

    fun trash(i: Item) = doing { a ->
        a.delete(i.id)
        remove(i)
        counts()
        note = Note("Moved to the trash", "Undo") { doing { it.bulk(i.id, "restore"); load(quiet = true) } }
    }

    fun restore(i: Item) = doing { a ->
        a.bulk(i.id, "restore")
        remove(i)
        counts()
        note = Note("Back on the wall")
    }

    fun save(i: Item) = doing("Saving") { a -> note = Note("Saved to " + Phone.save(getApplication(), a, i) + " / Icon Gallery") }

    fun wallpaper(i: Item, home: Boolean, lock: Boolean) = doing("Hanging it") { a ->
        Phone.wallpaper(getApplication(), a, i, home, lock)
        note = Note(if (home && lock) "That's your wallpaper now" else if (home) "That's on your home screen now" else "That's on your lock screen now")
    }

    fun share(i: Item, start: (Intent) -> Unit) = doing("Fetching it") { a -> start(Phone.share(getApplication(), a, i)) }

    /** Some of the gallery's own icons and wallpapers, for trying a picture on a phone. */
    var props by mutableStateOf<Pair<List<Item>, List<Item>>?>(null)
        private set

    fun fetchProps() {
        if (props == null) doing { a ->
            val kinds = a.summary().kinds
            suspend fun some(layout: String) = kinds.firstOrNull { it.layout == layout }?.let { a.items(Look(kind = it.key), 0).items.take(24) }.orEmpty()
            props = some("icons") to some("wide")
        }
    }

    // ---------------------------------------------------------------- adding

    fun hang(uris: List<Uri>) {
        val a = api ?: run { signInProblem = "Sign in first, then share the picture again."; return }
        val batch = uris.map(::Hanging)
        hanging.removeAll { it.error != null }
        hanging += batch
        viewModelScope.launch {
            oneAtATime.withLock {
                var added = 0
                for (h in batch) {
                    try {
                        val f = Phone.bring(getApplication(), h.uri)
                        h.name = f.name
                        try { a.upload(f.file, f.name, f.mime) { h.progress = it } } finally { f.file.delete() }
                        hanging.remove(h)
                        added++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SecurityException) {
                        h.error = "That picture can't be opened."
                    } catch (e: Exception) {
                        h.error = fail(e)
                    }
                }
                if (added > 0) {
                    note = Note(if (added == 1) "Hung in your gallery" else "Hung $added pictures in your gallery")
                    load(quiet = true)
                }
            }
        }
    }
}
