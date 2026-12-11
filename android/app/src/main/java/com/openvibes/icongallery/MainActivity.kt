package com.openvibes.icongallery

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.openvibes.icongallery.ui.GalleryTheme
import com.openvibes.icongallery.ui.Root

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        // after a rotation or a return from the recents list, the intent is an old one
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) take(intent)
        setContent { GalleryTheme { Root(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onResume() {
        super.onResume()
        model.resumed()
    }

    private fun take(i: Intent) {
        shared(i).takeIf { it.isNotEmpty() }?.let(model::hang)
        if (BuildConfig.DEBUG) test(i)
    }

    @Suppress("DEPRECATION")
    private fun shared(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri)
        Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM)?.filterIsInstance<Uri>()).orEmpty()
        else -> emptyList()
    }

    /** Layout checks: adb shell am start -n …/.MainActivity --es test_server … --es test_email … --es test_password … --es test_open wall|kind:<key>|q:<words>|rooms|account|trash|item:<id>|details:<id>|preview:<id> (item, details and preview open within the wall named by test_wall). */
    private fun test(i: Intent) {
        fun go() = i.getStringExtra("test_open")?.let { where ->
            val arg = where.substringAfter(':', "")
            model.open = null
            model.testDetails = where.startsWith("details")
            model.testPreview = where.startsWith("preview")
            when (where.substringBefore(':')) {
                "kind" -> model.go(Look(kind = arg))
                "q" -> model.go(Look(q = arg))
                "trash" -> model.go(Look(trash = true))
                "rooms" -> model.screen = Screen.Rooms
                "account" -> model.screen = Screen.Account
                "item", "details", "preview" -> { i.getStringExtra("test_wall")?.let { model.go(Look(kind = it)) }; model.open = arg }
                else -> model.go(Look())
            }
        }
        val server = i.getStringExtra("test_server")
        if (server != null) model.signIn(server, i.getStringExtra("test_email").orEmpty(), i.getStringExtra("test_password").orEmpty()) { go() } else go()
    }
}
