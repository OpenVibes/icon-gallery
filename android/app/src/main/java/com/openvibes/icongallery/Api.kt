package com.openvibes.icongallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

class ApiException(val code: Int, message: String) : IOException(message)

/** The gallery server's JSON API. */
class Api(private val http: OkHttpClient, val server: String, private val token: String?) {

    private fun url(path: String, args: Map<String, String> = emptyMap()) =
        ("$server/api/v1$path".toHttpUrlOrNull() ?: throw ApiException(0, "That server address doesn't look right."))
            .newBuilder().apply { for ((k, v) in args) addQueryParameter(k, v) }.build()

    private fun request(path: String, args: Map<String, String> = emptyMap()) =
        Request.Builder().url(url(path, args)).apply { token?.let { header("Authorization", "Bearer $it") } }

    private fun complain(code: Int, text: String): ApiException =
        ApiException(code, try { JSONObject(text).getJSONObject("error").getString("message") } catch (e: JSONException) { "The server answered $code." })

    private suspend fun <T> send(r: Request, read: (JSONObject) -> T): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).execute().use { a ->
                val text = a.body?.string().orEmpty()
                if (!a.isSuccessful) throw complain(a.code, text)
                read(JSONTokener(text).nextValue() as JSONObject)
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException(0, "Can't reach the server. Is this phone on the same private network?")
        } catch (e: JSONException) {
            throw ApiException(0, "That address answers, but it isn't an Icon Gallery server.")
        } catch (e: ClassCastException) {
            throw ApiException(0, "That address answers, but it isn't an Icon Gallery server.")
        }
    }

    private fun json(o: JSONObject) = o.toString().toRequestBody("application/json".toMediaType())

    /** Returns the session token and the account's email. */
    suspend fun login(email: String, password: String, device: String): Pair<String, String> {
        val body = JSONObject().put("email", email).put("password", password).put("device", device)
        return send(request("/auth/login").post(json(body)).build()) { it.getString("token") to it.getJSONObject("user").getString("email") }
    }

    suspend fun logout() = send(request("/auth/logout").post(json(JSONObject())).build()) { }
    suspend fun summary(): Summary = send(request("/summary").build(), ::summaryOf)
    suspend fun item(id: String): Item = send(request("/items/$id").build(), ::itemOf)

    suspend fun items(l: Look, offset: Int): Page = send(
        request("/items", buildMap {
            if (l.kind.isNotEmpty()) put("kind", l.kind)
            if (l.collection.isNotEmpty()) put("collection", l.collection)
            if (l.color.isNotEmpty()) put("color", l.color)
            if (l.q.isNotBlank()) put("q", l.q.trim())
            if (l.favorite) put("favorite", "true")
            if (l.trash) put("trash", "true")
            put("limit", "120")
            put("offset", "$offset")
        }).build(), ::pageOf,
    )

    suspend fun edit(id: String, changes: JSONObject): Item = send(request("/items/$id").patch(json(changes)).build(), ::itemOf)
    suspend fun delete(id: String) = send(request("/items/$id").delete().build()) { }

    suspend fun bulk(id: String, action: String, value: String? = null) {
        val body = JSONObject().put("ids", org.json.JSONArray(listOf(id))).put("action", action).put("value", value ?: JSONObject.NULL)
        send(request("/items/bulk").post(json(body)).build()) { }
    }

    suspend fun addRoom(name: String): String = send(request("/collections").post(json(JSONObject().put("name", name))).build()) { it.getString("id") }

    suspend fun upload(file: File, name: String, mime: String?, progress: (Float) -> Unit): Item {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", name, Counted(file, mime?.toMediaTypeOrNull(), progress)).build()
        return send(request("/items").post(body).build(), ::itemOf)
    }

    /** Fetches the original, or a PNG drawn from it for formats Android can't read. */
    suspend fun download(i: Item, to: File, png: Boolean = false) = withContext(Dispatchers.IO) {
        val r = if (png) request("/items/${i.id}/png", mapOf("longest" to "4096")) else request("/items/${i.id}/file", mapOf("download" to "true"))
        try {
            http.newCall(r.build()).execute().use { a ->
                if (!a.isSuccessful) throw complain(a.code, a.body?.string().orEmpty())
                to.parentFile?.mkdirs()
                to.outputStream().use { out -> a.body!!.byteStream().copyTo(out) }
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw ApiException(0, "The download stopped. Check the connection and try again.")
        }
    }

    fun small(id: String, v: String) = "$server/api/v1/items/$id/preview/s?v=$v"
    fun large(id: String, v: String) = "$server/api/v1/items/$id/preview/l?v=$v"

    private class Counted(val file: File, val type: MediaType?, val progress: (Float) -> Unit) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length().coerceAtLeast(1)
            val buf = ByteArray(64 * 1024)
            var sent = 0L
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    sent += n
                    progress(sent.toFloat() / total)
                }
            }
        }
    }
}
