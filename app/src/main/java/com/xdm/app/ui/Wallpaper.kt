package com.xdm.app.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.xdm.app.Settings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Moving background for the home page: drawn stars, aurora or nebula, or a video or picture the person picked. */
@Composable
fun LiveWallpaper(modifier: Modifier = Modifier) {
    val mode = Settings.wallpaper
    val base = Color(0xFF070A11)
    Box(modifier.fillMaxSize()) {
        when (mode) {
            "none" -> Unit
            "file" -> FileWallpaper(Settings.wallpaperUri)
            else -> DrawnWallpaper(mode, base)
        }
    }
}

private class Star(val x: Float, val y: Float, val layer: Int, val phase: Float)

@Composable
private fun DrawnWallpaper(mode: String, base: Color) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        // Fewer pictures per second keeps the battery happy; 30 is smooth enough for slow drifting.
        var last = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { n ->
                if (n - last > 33_000_000L) { last = n; t = n / 1_000_000L }
            }
        }
    }
    val stars = remember { List(150) { Star(Random.nextFloat(), Random.nextFloat(), Random.nextInt(3), Random.nextFloat() * 6f) } }
    val secs = t / 1000f
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(base)
        when (mode) {
            "aurora" -> {
                val bands = listOf(Color(0xFF8FD6FF) to 0.30f, Color(0xFF78FFC8) to 0.40f, Color(0xFFB79CFF) to 0.48f)
                for ((bi, b) in bands.withIndex()) {
                    var x = 0f
                    while (x < w) {
                        val y = h * b.second + sin(x / w * 5f + secs * (0.5f + 0.2f * bi)) * h * 0.06f + sin(x / w * 11f - secs * 0.4f) * h * 0.025f
                        val len = h * (0.2f + 0.08f * sin(x / w * 7f + secs * 0.5f + bi))
                        val a = 0.16f + 0.1f * sin(x / w * 13f + secs * 0.6f)
                        drawRect(
                            Brush.verticalGradient(listOf(b.first.copy(alpha = a.coerceIn(0f, 1f)), Color.Transparent), startY = y, endY = y + len),
                            topLeft = Offset(x, y), size = androidx.compose.ui.geometry.Size(7f, len),
                        )
                        x += 5f
                    }
                }
            }
            "nebula" -> {
                val blobs = listOf(
                    Triple(Color(0xFF8FD6FF), 0.25f, 0.30f), Triple(Color(0xFFB79CFF), 0.70f, 0.40f), Triple(Color(0xFFFFC98A), 0.50f, 0.80f),
                )
                for ((i, b) in blobs.withIndex()) {
                    val cx = (b.second + sin(secs * (0.12f + 0.03f * i)) * 0.12f) * w
                    val cy = (b.third + cos(secs * (0.15f + 0.02f * i)) * 0.10f) * h
                    drawCircle(Brush.radialGradient(listOf(b.first.copy(alpha = 0.22f), Color.Transparent), center = Offset(cx, cy), radius = maxOf(w, h) * 0.55f), radius = maxOf(w, h) * 0.55f, center = Offset(cx, cy))
                }
            }
            else -> drawCircle(
                Brush.radialGradient(listOf(Color(0xFF14244A), Color.Transparent), center = Offset(w * 0.8f, -h * 0.05f), radius = h * 1.0f),
                radius = h * 1.0f, center = Offset(w * 0.8f, -h * 0.05f),
            )
        }
        // Twinkling stars sit under every mode (drifting a little faster in front layers).
        val speeds = floatArrayOf(6f, 14f, 28f)
        val radii = floatArrayOf(1.1f, 1.8f, 2.6f)
        for (s in stars) {
            val x = (((s.x * w - secs * speeds[s.layer] * 2f) % w) + w) % w
            val a = (0.35f + 0.55f * (0.5f + 0.5f * sin(secs * 1.4f + s.phase))) * (0.5f + 0.25f * s.layer)
            drawCircle(Color(0xFFCFE9FF).copy(alpha = a.coerceIn(0f, 1f)), radii[s.layer], Offset(x, s.y * h))
        }
    }
    @Suppress("UNUSED_EXPRESSION") PI
}

@Composable
private fun FileWallpaper(uriStr: String) {
    val ctx = LocalContext.current
    if (uriStr.isEmpty()) { Box(Modifier.fillMaxSize()); return }
    val uri = Uri.parse(uriStr)
    val isVideo = (ctx.contentResolver.getType(uri) ?: "").startsWith("video")
    if (isVideo) {
        AndroidView(
            modifier = Modifier.fillMaxSize().alpha(0.75f),
            factory = { c ->
                VideoView(c).apply {
                    setVideoURI(uri)
                    setOnPreparedListener { mp -> mp.isLooping = true; mp.setVolume(0f, 0f); start() }
                    setOnErrorListener { _, _, _ -> true }
                }
            },
            onRelease = { try { it.stopPlayback() } catch (_: Exception) { } },
        )
    } else {
        val bmp = remember(uriStr) {
            try { ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
        }
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().alpha(0.75f), contentScale = ContentScale.Crop)
    }
}
