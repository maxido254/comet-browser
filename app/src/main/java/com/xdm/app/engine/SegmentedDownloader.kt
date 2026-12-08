package com.xdm.app.engine

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-connection HTTP downloader.
 *
 * How it gets close to line speed:
 *  - The file is cut into chunks held in a queue. Each worker pulls the next chunk as soon as it
 *    finishes one, so fast connections do more work and slow ones never hold the download back.
 *    Chunk size scales with the file (0.5 to 8 MB) so even a small file keeps every worker busy.
 *  - Auto-tune: it starts with a few connections and keeps adding more while total speed is still
 *    rising, then stops at the plateau. This avoids hammering servers that cap connections per IP,
 *    and finds the sweet spot on those that don't. The slider is the ceiling.
 *  - Redirects are resolved once, then every chunk goes straight to the final host (no redirect
 *    round trip per chunk). If that URL stops working it falls back to the original link.
 *  - HTTP/1.1 only, so every worker gets its own TCP connection. HTTP/2 would multiplex all
 *    workers onto one connection and defeat per-connection throttling.
 *  - Positional writes into a preallocated file, no merge step at the end.
 *  - Completed chunks are saved to a sidecar file, so a killed download resumes.
 *  - 429 and 503 replies make a worker back off instead of retrying straight away.
 *
 * The real limit is always your link and the server.
 */
class SegmentedDownloader {
    data class Progress(val done: Long, val total: Long, val bytesPerSec: Long)

    /** What the server told us about the file, used to pick a proper name. [head] is the first bytes. */
    class Meta(
        val finalUrl: String, val length: Long, val mime: String?,
        val disposition: String?, val head: ByteArray,
    )

    private class Info(val length: Long, val rangeable: Boolean, val finalUrl: String, val meta: Meta)
    private class HttpError(val code: Int) : IOException("HTTP $code")

    private val client = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .dispatcher(Dispatcher().apply { maxRequests = 128; maxRequestsPerHost = 64 })
        .connectionPool(ConnectionPool(64, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addNetworkInterceptor(SecureHttp.guard)
        .build()

    /** Depends only on the file size, so a resume with different settings still lines up. */
    private fun pickChunk(total: Long): Long {
        val unit = 64L * 1024
        val target = (total / 64).coerceIn(512L * 1024, 8L * 1024 * 1024)
        return (target / unit) * unit
    }

    suspend fun download(
        url: String,
        destFor: (Meta) -> File,
        connections: Int = 16,
        headers: Map<String, String> = emptyMap(),
        autoTune: Boolean = true,
        onProgress: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val info = probe(url, headers)
        val dest = destFor(info.meta)
        dest.parentFile?.mkdirs()
        if (!info.rangeable || info.length <= 0) {
            singleStream(info.finalUrl, url, headers, dest, onProgress)
            return@withContext
        }

        val total = info.length
        val chunk = pickChunk(total)
        val chunkCount = ((total + chunk - 1) / chunk).toInt()
        val stateFile = File(dest.path + ".maxx")
        val done = loadState(stateFile, total, chunk, chunkCount, dest)

        val counter = AtomicLong(0)
        for (i in 0 until chunkCount) if (done[i]) counter.addAndGet(chunkLength(i, chunk, total))

        val queue = Channel<Int>(Channel.UNLIMITED)
        for (i in 0 until chunkCount) if (!done[i]) queue.trySend(i)
        queue.close()

        val cap = minOf(connections.coerceAtLeast(1), chunkCount).coerceAtLeast(1)
        val initial = if (autoTune) minOf(4, cap) else cap

        RandomAccessFile(dest, "rw").use { raf ->
            if (raf.length() != total) raf.setLength(total)
            val ch = raf.channel

            coroutineScope {
                val ticker = launch {
                    var last = counter.get()
                    var lastT = System.nanoTime()
                    while (isActive) {
                        delay(500)
                        val now = counter.get()
                        val t = System.nanoTime()
                        val speed = ((now - last) * 1_000_000_000.0 / (t - lastT)).toLong()
                        last = now; lastT = t
                        onProgress(Progress(now, total, speed))
                    }
                }

                // Workers, plus the auto-tune controller. This scope ends when all of them do.
                coroutineScope {
                    val active = AtomicInteger(0)
                    val spawn: () -> Unit = {
                        active.incrementAndGet()
                        launch {
                            for (index in queue) {
                                fetchChunk(info.finalUrl, url, headers, ch, index, chunk, total, counter)
                                synchronized(done) { done[index] = true; saveState(stateFile, total, chunk, done) }
                            }
                        }
                    }
                    repeat(initial) { spawn() }

                    if (autoTune && cap > initial) {
                        launch {
                            var best = 0.0
                            var lastBytes = counter.get()
                            while (isActive && active.get() < cap && counter.get() < total) {
                                delay(2000)
                                val nowBytes = counter.get()
                                val rate = (nowBytes - lastBytes) / 2.0
                                lastBytes = nowBytes
                                if (best == 0.0 || rate > best * 1.10) {
                                    best = maxOf(best, rate)
                                    repeat(minOf(3, cap - active.get())) { spawn() }
                                } else {
                                    break // adding connections no longer helps
                                }
                            }
                        }
                    }
                }
                ticker.cancel()
            }
        }
        stateFile.delete()
        onProgress(Progress(total, total, 0))
    }

    /**
     * Range probe: more reliable than HEAD, which many servers handle badly. Also resolves redirects,
     * and reads the type, the file name header and the first bytes so the file can be named correctly.
     */
    private fun probe(url: String, headers: Map<String, String>): Info {
        val req = SecureHttp.request(url, headers).header("Range", "bytes=0-1023").build()
        client.newCall(req).execute().use { r ->
            val finalUrl = r.request.url.toString()
            val mime = r.header("Content-Type")
            val disp = r.header("Content-Disposition")
            if (!r.isSuccessful) throw HttpError(r.code)
            val head = try {
                val src = r.body!!.source()
                val out = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(1024)
                while (out.size() < 1024) {
                    val n = src.read(tmp, 0, 1024 - out.size())
                    if (n < 0) break
                    out.write(tmp, 0, n)
                }
                out.toByteArray()
            } catch (_: IOException) {
                ByteArray(0)
            }
            if (r.code == 206) {
                val total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                return Info(total, total > 0, finalUrl, Meta(finalUrl, total, mime, disp, head))
            }
            val len = r.header("Content-Length")?.toLongOrNull() ?: -1L
            return Info(len, false, finalUrl, Meta(finalUrl, len, mime, disp, head))
        }
    }

    private fun chunkLength(index: Int, chunk: Long, total: Long): Long =
        minOf(chunk, total - index * chunk)

    private suspend fun fetchChunk(
        finalUrl: String, originalUrl: String, headers: Map<String, String>, ch: FileChannel,
        index: Int, chunk: Long, total: Long, counter: AtomicLong,
    ) {
        val start = index * chunk
        val end = minOf(start + chunk, total) - 1
        var pos = start
        var attempt = 0
        val buf = ByteArray(256 * 1024)
        while (pos <= end) {
            currentCoroutineContext().ensureActive()
            // A resolved link can expire; after two failures go back through the original one.
            val target = if (attempt >= 2) originalUrl else finalUrl
            val call = client.newCall(
                SecureHttp.request(target, headers, originalUrl).header("Range", "bytes=$pos-$end").build()
            )
            val cancelHook = currentCoroutineContext()[Job]!!.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { resp ->
                    if (resp.code != 206) throw HttpError(resp.code)
                    val src = resp.body!!.source()
                    while (pos <= end) {
                        val want = minOf(buf.size.toLong(), end - pos + 1).toInt()
                        val n = src.read(buf, 0, want)
                        if (n < 0) throw IOException("stream ended early")
                        ch.write(ByteBuffer.wrap(buf, 0, n), pos)
                        pos += n
                        counter.addAndGet(n.toLong())
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (++attempt > 6) throw e
                val throttled = e is HttpError && (e.code == 429 || e.code == 503)
                delay(if (throttled) 2000L * attempt else 300L * attempt)
            } finally {
                cancelHook.dispose()
            }
        }
    }

    private suspend fun singleStream(
        url: String, originalUrl: String, headers: Map<String, String>, dest: File, onProgress: (Progress) -> Unit,
    ) {
        val call = client.newCall(SecureHttp.request(url, headers, originalUrl).build())
        val hook = currentCoroutineContext()[Job]!!.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw HttpError(r.code)
                val total = r.body!!.contentLength()
                val src = r.body!!.source()
                var done = 0L
                var last = 0L
                var lastT = System.nanoTime()
                dest.outputStream().buffered(256 * 1024).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val t = System.nanoTime()
                        if (t - lastT > 500_000_000L) {
                            onProgress(Progress(done, total, ((done - last) * 1e9 / (t - lastT)).toLong()))
                            last = done; lastT = t
                        }
                    }
                }
                onProgress(Progress(done, done, 0))
            }
        } finally {
            hook.dispose()
        }
    }

    /** State file: total size, chunk size, then one 0/1 per chunk. A mismatch means start fresh. */
    private fun loadState(f: File, total: Long, chunk: Long, chunkCount: Int, dest: File): BooleanArray {
        val fresh = BooleanArray(chunkCount)
        try {
            if (!f.exists() || !dest.exists()) return fresh
            val lines = f.readLines()
            if (lines.size < 3 || lines[0].toLongOrNull() != total || lines[1].toLongOrNull() != chunk ||
                lines[2].length != chunkCount
            ) return fresh
            return BooleanArray(chunkCount) { lines[2][it] == '1' }
        } catch (_: Exception) {
            return fresh
        }
    }

    private fun saveState(f: File, total: Long, chunk: Long, done: BooleanArray) {
        try {
            f.writeText("$total\n$chunk\n" + done.joinToString("") { if (it) "1" else "0" })
        } catch (_: IOException) { /* progress file is best effort */ }
    }
}
