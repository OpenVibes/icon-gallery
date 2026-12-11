package com.openvibes.icongallery

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The server and the sign-in (encrypted with a key that never leaves Android's Keystore). */
class Session(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("icon-gallery", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", "").orEmpty()
        set(v) = prefs.edit().putString("server", v).apply()

    var email: String
        get() = prefs.getString("email", "").orEmpty()
        set(v) = prefs.edit().putString("email", v).apply()

    /** Kept in memory too: every picture on a wall needs it, and the Keystore is slow. */
    @Volatile private var known: String? = null

    var token: String?
        get() = known ?: prefs.getString("token", null)?.let(::decrypt)?.also { known = it }
        set(v) {
            known = v
            prefs.edit().apply { if (v == null) remove("token") else putString("token", encrypt(v)) }.apply()
        }

    /** Is this one of our own server's addresses? The sign-in is never sent anywhere else. */
    fun owns(url: HttpUrl): Boolean = server.toHttpUrlOrNull()?.let { it.scheme == url.scheme && it.host == url.host && it.port == url.port } == true

    fun api(http: OkHttpClient): Api? = token?.takeIf { server.isNotEmpty() }?.let { Api(http, server, it) }

    fun signOut() {
        token = null
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build()
            )
            generateKey()
        }
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = try {
        val raw = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(c.doFinal(raw, 12, raw.size - 12))
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val ALIAS = "icon-gallery-session"
    }
}
