package com.xdm.app.engine

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-connection HTTP downloader.
 *
 * How it gets close to line speed:
 *  - The file is cut into small chunks held in a queue. Each worker pulls the next chunk
 *    as soon as it finishes one, so fast connections do more work and slow ones never
 *    hold the download back (work stealing, no idle tail).
 *  - HTTP/1.1 only, so every worker gets its own TCP connection. HTTP/2 would multiplex
 *    all workers onto a single connection and defeat per-connection throttling.
 *  - Positional writes into a preallocated file, no merge step at the end.
 *  - Completed chunks are saved to a sidecar file, so a killed download resumes.
 *
 * The real limit is always your link and the server. Many servers cap connections per IP.
 */
class SegmentedDownloader(
    private val chunkSize: Long = 4L * 1024 * 1024,
) {
    data class Progress(val done: Long, val total: Long, val bytesPerSec: Long)

    private class Info(val length: Long, val rangeable: Boolean)

    private val client = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .dispatcher(Dispatcher().apply { maxRequests = 128; maxRequestsPerHost = 64 })
        .connectionPool(ConnectionPool(64, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun download(
        url: String,
        dest: File,
        connections: Int = 16,
        headers: Map<String, String> = emptyMap(),
        onProgress: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val info = probe(url, headers)
        if (!info.rangeable || info.length <= 0) {
            singleStream(url, headers, dest, onProgress)
            return@withContext
        }

        val total = info.length
        val chunkCount = ((total + chunkSize - 1) / chunkSize).toInt()
        val stateFile = File(dest.path + ".maxx")
        val done = loadState(stateFile, total, chunkCount, dest)

        val counter = AtomicLong(0)
        for (i in 0 until chunkCount) if (done[i]) counter.addAndGet(chunkLength(i, total))

        val queue = Channel<Int>(Channel.UNLIMITED)
        for (i in 0 until chunkCount) if (!done[i]) queue.trySend(i)
        queue.close()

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
                val workers = (1..minOf(connections, chunkCount).coerceAtLeast(1)).map {
                    launch {
                        for (index in queue) {
                            fetchChunk(url, headers, ch, index, total, counter)
                            synchronized(done) { done[index] = true; saveState(stateFile, total, done) }
                        }
                    }
                }
                workers.joinAll()
                ticker.cancel()
            }
        }
        stateFile.delete()
        onProgress(Progress(total, total, 0))
    }

    /** Range probe: more reliable than HEAD, which many servers handle badly. */
    private fun probe(url: String, headers: Map<String, String>): Info {
        val req = Request.Builder().url(url).withHeaders(headers).header("Range", "bytes=0-0").build()
        client.newCall(req).execute().use { r ->
            if (r.code == 206) {
                val total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                return Info(total, total > 0)
            }
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return Info(r.header("Content-Length")?.toLongOrNull() ?: -1L, false)
        }
    }

    /** Sends the browser's cookies, referer and user agent so logged-in downloads work. */
    private fun Request.Builder.withHeaders(h: Map<String, String>): Request.Builder {
        h.forEach { (k, v) -> header(k, v) }
        return this
    }

    private fun chunkLength(index: Int, total: Long): Long =
        minOf(chunkSize, total - index * chunkSize)

    private suspend fun fetchChunk(
        url: String, headers: Map<String, String>, ch: FileChannel, index: Int, total: Long, counter: AtomicLong,
    ) {
        val start = index * chunkSize
        val end = minOf(start + chunkSize, total) - 1
        var pos = start
        var attempt = 0
        val buf = ByteArray(64 * 1024)
        while (pos <= end) {
            currentCoroutineContext().ensureActive()
            val call = client.newCall(
                Request.Builder().url(url).withHeaders(headers).header("Range", "bytes=$pos-$end").build()
            )
            val cancelHook = currentCoroutineContext()[Job]!!.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { resp ->
                    if (resp.code != 206) throw IOException("HTTP ${resp.code}")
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
                delay(300L * attempt)
            } finally {
                cancelHook.dispose()
            }
        }
    }

    private suspend fun singleStream(url: String, headers: Map<String, String>, dest: File, onProgress: (Progress) -> Unit) {
        val call = client.newCall(Request.Builder().url(url).withHeaders(headers).build())
        val hook = currentCoroutineContext()[Job]!!.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val total = r.body!!.contentLength()
                val src = r.body!!.source()
                var done = 0L
                var last = 0L
                var lastT = System.nanoTime()
                dest.outputStream().buffered(256 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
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

    private fun loadState(f: File, total: Long, chunkCount: Int, dest: File): BooleanArray {
        val fresh = BooleanArray(chunkCount)
        try {
            if (!f.exists() || !dest.exists()) return fresh
            val lines = f.readLines()
            if (lines.size < 2 || lines[0].toLongOrNull() != total || lines[1].length != chunkCount) return fresh
            return BooleanArray(chunkCount) { lines[1][it] == '1' }
        } catch (_: Exception) {
            return fresh
        }
    }

    private fun saveState(f: File, total: Long, done: BooleanArray) {
        try {
            f.writeText("$total\n" + done.joinToString("") { if (it) "1" else "0" })
        } catch (_: IOException) { /* progress file is best effort */ }
    }
}
