package com.xdm.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Small in-memory picture cache for news thumbnails. */
object ImageCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun get(url: String): Bitmap? = cache.get(url)

    /** Tries each address in turn and returns the first picture that loads. */
    suspend fun load(urls: List<String>): Bitmap? = withContext(Dispatchers.IO) {
        for (u in urls) {
            cache.get(u)?.let { return@withContext it }
            try {
                client.newCall(Request.Builder().url(u).build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val bytes = r.body?.bytes()
                        if (bytes != null) {
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                cache.put(u, bmp)
                                return@withContext bmp
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // try the next address
            }
        }
        null
    }
}

@Composable
fun RemoteImage(urls: List<String>, modifier: Modifier = Modifier) {
    var bmp by remember(urls) { mutableStateOf(urls.firstNotNullOfOrNull { ImageCache.get(it) }) }
    LaunchedEffect(urls) {
        if (bmp == null && urls.isNotEmpty()) bmp = ImageCache.load(urls)
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

/**
 * A site's own icon, fetched straight from that site (no third-party icon service sees what you visit).
 * Shows a coloured letter until the icon arrives, and keeps the letter if the site has none.
 */
@Composable
fun SiteIcon(url: String, title: String, size: androidx.compose.ui.unit.Dp) {
    val host = url.substringAfter("://", url).substringBefore('/').substringBefore('?')
    val urls = remember(host) {
        listOf("https://$host/apple-touch-icon.png", "https://$host/favicon.ico", "https://$host/apple-touch-icon-precomposed.png")
    }
    var bmp by remember(host) { mutableStateOf(urls.firstNotNullOfOrNull { ImageCache.get(it) }) }
    LaunchedEffect(host) { if (bmp == null && host.isNotEmpty()) bmp = ImageCache.load(urls) }
    val b = bmp
    Box(
        Modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (b != null) androidx.compose.ui.graphics.Color.White else tileColor(url)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        if (b != null) {
            Image(
                b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.size(size * 0.62f),
            )
        } else {
            androidx.compose.material3.Text(
                title.firstOrNull()?.uppercase() ?: "?",
                color = androidx.compose.ui.graphics.Color.White,
                fontSize = (size.value * 0.43f).sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
        }
    }
}
