package com.openvibes.icongallery

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class App : Application(), ImageLoaderFactory {
    val session by lazy { Session(this) }
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }

    /** Pictures come from the user's own server, so they need the sign-in too. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).crossfade(180).okHttpClient {
        http.newBuilder().addInterceptor { chain ->
            val r = chain.request()
            val token = session.token
            chain.proceed(if (token != null && session.owns(r.url)) r.newBuilder().header("Authorization", "Bearer $token").build() else r)
        }.build()
    }.build()
}
