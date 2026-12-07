package com.xdm.app.engine

import android.webkit.MimeTypeMap
import java.net.URLDecoder
import java.util.Locale

/**
 * Works out what a download really is, so it is saved as "clip.mp4" and never as "downloadfile.bin".
 *
 * Many sites (video downloaders especially) send the file as application/octet-stream, with no
 * extension in the link and no file name in the headers. The browser then guesses ".bin". Here the
 * name comes from, in order: the Content-Disposition header, the link, the Content-Type, and finally
 * the first bytes of the file itself.
 */
object FileTypes {
    private val mimeToExt = mapOf(
        "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov",
        "video/x-matroska" to "mkv", "video/mpeg" to "mpg", "video/3gpp" to "3gp",
        "video/3gpp2" to "3gp", "video/x-flv" to "flv", "video/x-msvideo" to "avi",
        "video/mp2t" to "ts", "video/ogg" to "ogv",
        "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mp4" to "m4a", "audio/x-m4a" to "m4a",
        "audio/aac" to "aac", "audio/ogg" to "ogg", "audio/opus" to "opus", "audio/wav" to "wav",
        "audio/x-wav" to "wav", "audio/flac" to "flac", "audio/webm" to "weba",
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp",
        "image/avif" to "avif", "image/heic" to "heic",
        "application/pdf" to "pdf", "application/zip" to "zip", "application/x-zip-compressed" to "zip",
        "application/vnd.android.package-archive" to "apk", "application/x-rar-compressed" to "rar",
        "application/vnd.rar" to "rar", "application/x-7z-compressed" to "7z",
        "application/gzip" to "gz", "application/x-gzip" to "gz", "application/x-bittorrent" to "torrent",
        "application/vnd.apple.mpegurl" to "m3u8", "application/x-mpegurl" to "m3u8",
        "audio/mpegurl" to "m3u8", "audio/x-mpegurl" to "m3u8",
        "text/html" to "html", "text/plain" to "txt",
        "application/x-msi" to "msi", "application/x-ole-storage" to "msi",
        "application/x-msdownload" to "exe", "application/x-dosexec" to "exe",
        "application/vnd.microsoft.portable-executable" to "exe", "application/x-msdos-program" to "exe",
        "application/x-iso9660-image" to "iso", "application/x-apple-diskimage" to "dmg",
        "application/x-tar" to "tar", "application/x-xz" to "xz", "application/x-bzip2" to "bz2",
        "application/msword" to "doc", "application/vnd.ms-excel" to "xls", "application/vnd.ms-powerpoint" to "ppt",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "application/vnd.ms-cab-compressed" to "cab", "application/java-archive" to "jar",
    )

    private val mimeIsGeneric = setOf(
        "", "application/octet-stream", "binary/octet-stream", "application/force-download",
        "application/download", "application/x-download", "application/unknown",
    )

    /** Extensions that say nothing about the content. */
    private val genericExt = setOf(
        "", "bin", "dat", "download", "tmp", "unknown", "file", "php", "asp", "aspx", "jsp", "cgi", "do", "action",
    )

    private val knownExt: Set<String> = (mimeToExt.values + listOf(
        "m4v", "wmv", "iso", "exe", "msi", "dmg", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv",
        "json", "xml", "srt", "vtt", "epub", "jpeg", "svg", "tar", "xz", "bz2", "jar", "mpeg", "xapk", "apks",
    )).toSet()

    private val risky = setOf(
        "apk", "xapk", "apks", "exe", "msi", "bat", "cmd", "sh", "jar", "dex", "scr", "com", "vbs", "ps1", "lnk",
    )

    private val genericBases = setOf(
        "downloadfile", "download", "file", "index", "get", "stream", "videoplayback", "unknown",
    )

    private val extShape = Regex("[a-z0-9]{1,5}")

    fun isRisky(ext: String) = ext.lowercase(Locale.ROOT) in risky

    fun extOf(name: String): String {
        val n = name.substringAfterLast('/').substringBefore('?')
        val i = n.lastIndexOf('.')
        if (i < 1 || i >= n.length - 1) return ""
        val e = n.substring(i + 1).lowercase(Locale.ROOT)
        return if (extShape.matches(e)) e else ""
    }

    fun extFromMime(mime: String?): String? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (m in mimeIsGeneric) return null
        return mimeToExt[m] ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(m)
    }

    /** The MIME type Android should store for a file. A wrong one makes MediaStore add its own ".bin". */
    fun mimeFromExt(ext: String): String? = when (ext.lowercase(Locale.ROOT)) {
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mkv" -> "video/x-matroska"
        "ts" -> "video/mp2t"
        "torrent" -> "application/x-bittorrent"
        "apk" -> "application/vnd.android.package-archive"
        "msi" -> "application/x-msi"
        "exe" -> "application/vnd.microsoft.portable-executable"
        "iso" -> "application/x-iso9660-image"
        "7z" -> "application/x-7z-compressed"
        "rar" -> "application/vnd.rar"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT))
    }

    /** Recognises common formats from the first bytes of a file. Returns the extension, or null if unsure. */
    fun sniff(b: ByteArray, n: Int = b.size): String? {
        val len = minOf(n, b.size)
        if (len < 4) return null
        fun u(i: Int): Int = if (i < len) (b[i].toInt() and 0xFF) else -1
        fun at(i: Int, s: String): Boolean {
            if (i + s.length > len) return false
            for (k in s.indices) if (u(i + k) != s[k].code) return false
            return true
        }

        if (at(4, "ftyp")) {
            val brand = if (len >= 12) String(b, 8, 4, Charsets.ISO_8859_1) else ""
            return when {
                brand.startsWith("qt") -> "mov"
                brand == "M4A " || brand == "M4B " -> "m4a"
                brand == "M4V " -> "m4v"
                brand.startsWith("3g") -> "3gp"
                brand.startsWith("heic") || brand.startsWith("heix") || brand == "mif1" -> "heic"
                brand == "avif" -> "avif"
                else -> "mp4"
            }
        }
        if (u(0) == 0x1A && u(1) == 0x45 && u(2) == 0xDF && u(3) == 0xA3) {
            val head = String(b, 0, minOf(len, 64), Charsets.ISO_8859_1)
            return if (head.contains("webm")) "webm" else "mkv"
        }
        if (at(0, "FLV") && u(3) == 1) return "flv"
        if (at(0, "RIFF") && len >= 12) {
            if (at(8, "AVI ")) return "avi"
            if (at(8, "WAVE")) return "wav"
            if (at(8, "WEBP")) return "webp"
        }
        if (at(0, "OggS")) return "ogg"
        if (at(0, "fLaC")) return "flac"
        if (at(0, "ID3")) return "mp3"
        if (u(0) == 0xFF && (u(1) and 0xE0) == 0xE0) return if ((u(1) and 0xF6) == 0xF0) "aac" else "mp3"
        if (u(0) == 0x47 && len > 376 && u(188) == 0x47 && u(376) == 0x47) return "ts"
        if (at(0, "#EXTM3U")) return "m3u8"
        if (u(0) == 0xFF && u(1) == 0xD8 && u(2) == 0xFF) return "jpg"
        if (u(0) == 0x89 && at(1, "PNG")) return "png"
        if (at(0, "GIF8")) return "gif"
        if (at(0, "%PDF")) return "pdf"
        if (u(0) == 0x50 && u(1) == 0x4B && (u(2) == 3 || u(2) == 5) && (u(3) == 4 || u(3) == 6)) return "zip"
        if (u(0) == 0xD0 && u(1) == 0xCF && u(2) == 0x11 && u(3) == 0xE0) return "ole"
        if (u(0) == 0x4D && u(1) == 0x5A) return "exe"
        if (at(0, "MSCF")) return "cab"
        if (at(0, "Rar!")) return "rar"
        if (u(0) == 0x37 && u(1) == 0x7A && u(2) == 0xBC && u(3) == 0xAF) return "7z"
        if (u(0) == 0x1F && u(1) == 0x8B) return "gz"
        if (at(0, "BZh")) return "bz2"
        if (u(0) == 0xFD && at(1, "7zXZ")) return "xz"
        val text = String(b, 0, minOf(len, 256), Charsets.ISO_8859_1).trimStart().lowercase(Locale.ROOT)
        if (text.startsWith("<!doctype html") || text.startsWith("<html")) return "html"
        return null
    }

    /** True when an extension and a sniffed type are the same kind of file, so no rename is needed. */
    private fun compatible(ext: String, sniffed: String): Boolean {
        if (ext == sniffed) return true
        fun group(e: String): String = when (e) {
            "zip", "apk", "jar", "docx", "xlsx", "pptx", "epub", "odt", "ods", "xapk", "apks" -> "zip"
            "mp4", "m4v", "mov", "m4a", "3gp", "heic", "avif" -> "mp4"
            "mkv", "webm" -> "mkv"
            "jpg", "jpeg" -> "jpg"
            "gz", "tgz" -> "gz"
            "mpg", "mpeg" -> "mpg"
            "ogg", "oga", "ogv", "opus" -> "ogg"
            "mp3", "aac" -> "audio"
            "msi", "doc", "xls", "ppt", "msg" -> "ole"
            else -> e
        }
        return group(ext) == group(sniffed)
    }

    /** Reads the file name out of a Content-Disposition header. */
    fun dispositionName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        Regex("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let { m ->
            val charset = m.groupValues[1].ifBlank { "UTF-8" }
            val raw = m.groupValues[2].trim().trim('"').replace("+", "%2B")
            try { return URLDecoder.decode(raw, charset) } catch (_: Exception) { }
        }
        Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(header)?.let { return it.groupValues[1] }
        Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let { return it.groupValues[1].trim() }
        return null
    }

    /** Some links keep the file name in the query: ?file=setup.msi or ?response-content-disposition=... */
    private fun queryName(url: String): String? {
        val q = url.substringAfter('?', "").substringBefore('#')
        if (q.isEmpty()) return null
        for (pair in q.split('&')) {
            val k = pair.substringBefore('=').lowercase(Locale.ROOT)
            val raw = pair.substringAfter('=', "")
            val v = try { URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { continue }
            if (k == "response-content-disposition") dispositionName(v)?.let { n -> sanitize(n).takeIf { extOf(it).isNotEmpty() }?.let { return it } }
            if (k in setOf("filename", "file", "name", "fn", "download", "title")) {
                val n = sanitize(v)
                val e = extOf(n)
                if (e.isNotEmpty() && e !in genericExt && (e in knownExt || e.length <= 4)) return n
            }
        }
        return null
    }

    /** Makes a name safe to save: no folders, no control characters, no leading dots, sensible length. */
    fun sanitize(raw: String): String {
        var n = raw.substringAfterLast('/').substringAfterLast('\\')
        n = n.filter { it.code >= 32 && it !in "<>:\"|?*" }
        n = n.replace(Regex("\\s+"), " ").trim().trim('.').trim()
        if (n.length > 120) {
            val e = extOf(n)
            n = n.substring(0, 110).trimEnd() + (if (e.isNotEmpty()) ".$e" else "")
        }
        return n
    }

    /**
     * Picks the final file name.
     * @param suggested what the browser or the caller proposed, if anything
     * @param head the first bytes of the file, if they were read
     */
    fun resolveName(
        suggested: String?,
        url: String,
        mime: String?,
        disposition: String?,
        head: ByteArray?,
    ): String {
        val fromHeader = dispositionName(disposition)?.let { sanitize(it) }?.takeIf { it.isNotEmpty() }
        val fromSuggestion = suggested?.let { sanitize(it) }?.takeIf { it.isNotEmpty() }
        val fromUrl = try {
            sanitize(URLDecoder.decode(url.substringBefore('?').substringBefore('#').substringAfterLast('/'), "UTF-8"))
        } catch (_: Exception) {
            ""
        }

        val fromQuery = queryName(url)
        var name = fromHeader ?: fromSuggestion ?: fromUrl.ifEmpty { "download" }
        if (fromHeader == null && extOf(name) in genericExt && fromQuery != null) name = fromQuery
        // A browser's placeholder like "downloadfile.bin": prefer the link's own name when it is a real one.
        val baseNow = name.removeSuffix("." + extOf(name)).lowercase(Locale.ROOT)
        if (fromHeader == null && baseNow in genericBases && fromUrl.isNotEmpty() && fromUrl.length <= 60) {
            val urlBase = fromUrl.removeSuffix("." + extOf(fromUrl))
            if (urlBase.lowercase(Locale.ROOT) !in genericBases) name = fromUrl
        }

        val oldExt = extOf(name)
        val sniffed = if (head != null) sniff(head) else null
        val byMime = extFromMime(mime)
        val useless = oldExt in genericExt

        val newExt: String = when {
            // The bytes say it is a web page: it is not the file the link promised.
            sniffed == "html" && oldExt != "html" && oldExt != "htm" -> "html"
            useless -> (if (sniffed == "ole") (byMime ?: "msi") else sniffed) ?: byMime ?: oldExt.ifEmpty { "bin" }
            sniffed != null && sniffed != "exe" && !compatible(oldExt, sniffed) -> sniffed
            else -> oldExt
        }
        if (newExt == oldExt) return name
        val stem = if (oldExt.isNotEmpty() && name.lowercase(Locale.ROOT).endsWith(".$oldExt")) {
            name.dropLast(oldExt.length + 1)
        } else {
            name
        }
        return sanitize(stem.ifEmpty { "download" }) + "." + newExt
    }
}
