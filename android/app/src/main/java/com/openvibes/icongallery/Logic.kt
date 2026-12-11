package com.openvibes.icongallery

import org.json.JSONArray
import org.json.JSONObject

/** Everything that doesn't need Android, so it can be tested on its own. */

data class Item(
    val id: String, val title: String, val kind: String, val platform: String, val note: String, val source: String,
    val filename: String, val ext: String, val mime: String, val size: Long, val width: Int, val height: Int,
    val created: Double, val trashed: Boolean, val alpha: Boolean, val favorite: Boolean,
    /** "#rrggbb", the most of it first. */
    val palette: List<String>, val tags: List<String>, val collections: List<String>, val v: String,
) {
    val ratio: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 1f
}

data class Kind(val key: String, val name: String, val layout: String, val count: Int)
data class Room(val id: String, val name: String, val count: Int, val covers: List<Pair<String, String>>)
data class Summary(val total: Int, val favorites: Int, val trash: Int, val bytes: Long, val kinds: List<Kind>, val rooms: List<Room>, val colors: List<String>)
data class Page(val items: List<Item>, val total: Int)

/** What the wall is showing. */
data class Look(val kind: String = "", val collection: String = "", val trash: Boolean = false, val favorite: Boolean = false, val color: String = "", val q: String = "") {
    val home get() = this == Look()
}

fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }
fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

fun itemOf(o: JSONObject): Item {
    val p = o.getJSONArray("palette")
    return Item(
        o.getString("id"), o.getString("title"), o.getString("kind"), o.getString("platform"), o.getString("note"), o.getString("source"),
        o.getString("filename"), o.getString("ext"), o.getString("mime"), o.getLong("size"), o.getInt("width"), o.getInt("height"),
        o.getDouble("created"), !o.isNull("deleted"), o.getBoolean("alpha"), o.getBoolean("favorite"),
        (0 until p.length()).map { p.getJSONArray(it).getString(0) }, o.getJSONArray("tags").strings(), o.getJSONArray("collections").strings(), o.getString("v"),
    )
}

fun pageOf(o: JSONObject) = Page(o.getJSONArray("items").map(::itemOf), o.getInt("total"))

fun summaryOf(o: JSONObject) = Summary(
    o.getInt("total"), o.getInt("favorites"), o.getInt("trash"), o.optLong("bytes"),
    o.getJSONArray("kinds").map { Kind(it.getString("key"), it.getString("name"), it.getString("layout"), it.getInt("count")) },
    o.getJSONArray("collections").map { c -> Room(c.getString("id"), c.getString("name"), c.getInt("count"), c.getJSONArray("covers").map { it.getString("id") to it.getString("v") }) },
    o.getJSONArray("colors").map { it.getString("name") },
)

/** One row of the wall: [count] pictures from [start], all [height] tall. */
data class Row(val start: Int, val count: Int, val height: Float)

/** Fills each row edge to edge at about [target] tall. A last row with too few pictures keeps the target height. */
fun justify(ratios: List<Float>, width: Float, target: Float, gap: Float): List<Row> {
    val rows = mutableListOf<Row>()
    var start = 0
    var sum = 0f
    for (i in ratios.indices) {
        sum += ratios[i]
        val n = i - start + 1
        val h = (width - gap * (n - 1)) / sum
        if (h <= target * 1.15f) {
            rows += Row(start, n, h.coerceAtMost(target * 1.6f))
            start = i + 1
            sum = 0f
        }
    }
    if (start < ratios.size) {
        val n = ratios.size - start
        val full = (width - gap * (n - 1)) / sum
        rows += Row(start, n, minOf(full, target * 1.6f))
    }
    return rows
}

/** How wide a picture's tile may be against its height: very long ones are cropped. */
fun tileRatio(i: Item): Float = i.ratio.coerceIn(.5f, 2.2f)

fun tidyServer(raw: String): String {
    var s = raw.trim().trimEnd('/')
    if (!s.contains("://")) s = "http://$s"
    val scheme = s.substringBefore("://").lowercase()
    val host = s.substringAfter("://").substringBefore('/')
    return "$scheme://" + if (scheme == "http" && !host.substringAfterLast(']').contains(':')) "$host:8870" else host
}

fun bytes(n: Long): String {
    if (n < 1000) return "$n B"
    var v = n.toDouble()
    for (u in listOf("KB", "MB", "GB")) {
        v /= 1000
        if (v < 1000) return (if (v < 10) String.format(java.util.Locale.US, "%.1f", v) else Math.round(v).toString()) + " $u"
    }
    return "${(v / 1000).toInt()} TB"
}

fun pictures(n: Int) = if (n == 1) "1 picture" else "$n pictures"

/** A name that is safe to save under, whatever the server calls the file. */
fun safeName(name: String, fallback: String): String =
    name.substringAfterLast('/').substringAfterLast('\\').filter { it >= ' ' && it !in ":*?\"<>|" }.trim().trimStart('.').take(120).ifEmpty { fallback }

fun tagsOf(text: String): List<String> = text.split(',', '\n').map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }.distinct()
