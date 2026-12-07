package com.xdm.app.engine

import okhttp3.Interceptor
import okhttp3.Request
import java.io.IOException

/**
 * Shared safety rules for every download request.
 *
 *  - A redirect from https to http is refused, so a secure link can't be downgraded in transit.
 *  - The Cookie header is sent only to the site the user chose (and its subdomains). A redirect to a
 *    different site, such as a CDN, never receives the user's cookies.
 */
object SecureHttp {
    /** Remembers the site a request chain started from. It travels with every redirect hop. */
    class Origin(val host: String, val https: Boolean)

    val guard = Interceptor { chain ->
        var req = chain.request()
        val o = req.tag(Origin::class.java)
        if (o != null) {
            if (o.https && req.url.scheme == "http") {
                throw IOException("Blocked a redirect from a secure link to an insecure one.")
            }
            if (!related(req.url.host, o.host) && req.header("Cookie") != null) {
                req = req.newBuilder().removeHeader("Cookie").build()
            }
        }
        chain.proceed(req)
    }

    /** Builds a request to [url] that started from [originUrl]. Extra [headers] are applied under the rules above. */
    fun request(url: String, headers: Map<String, String>, originUrl: String = url): Request.Builder {
        val b = Request.Builder().url(url)
        b.tag(Origin::class.java, Origin(hostOf(originUrl), originUrl.startsWith("https://", ignoreCase = true)))
        val sameSite = related(hostOf(url), hostOf(originUrl))
        headers.forEach { (k, v) ->
            if (sameSite || !k.equals("Cookie", ignoreCase = true)) b.header(k, v)
        }
        return b
    }

    fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':')
            .substringAfterLast('@').lowercase()

    /** Same host, or one is a subdomain of the other. */
    fun related(a: String, b: String): Boolean {
        val x = a.lowercase()
        val y = b.lowercase()
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }
}
