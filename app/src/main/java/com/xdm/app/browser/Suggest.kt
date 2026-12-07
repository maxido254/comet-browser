package com.xdm.app.browser

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/** Search suggestions from Google's public suggest endpoint. No server of our own needed. */
object Suggest {
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(query: String): List<String> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://suggestqueries.google.com/complete/search?client=firefox&q=" + Uri.encode(query))
                .build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@use emptyList<String>()
                val arr = JSONArray(r.body!!.string())
                val list = arr.getJSONArray(1)
                (0 until list.length()).map { list.getString(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
