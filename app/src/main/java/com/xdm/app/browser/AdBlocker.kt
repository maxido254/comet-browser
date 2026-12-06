package com.xdm.app.browser

/** Blocks requests to well-known ad and tracking hosts. A small list, not a full filter set. */
object AdBlocker {
    @Volatile
    var enabled = true

    private val hosts = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "2mdn.net", "adnxs.com", "taboola.com", "outbrain.com",
        "criteo.com", "criteo.net", "scorecardresearch.com", "hotjar.com", "popads.net",
        "propellerads.com", "adsterra.com", "exoclick.com", "mgid.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "amazon-adsystem.com", "moatads.com", "adform.net",
        "smartadserver.com", "advertising.com", "yieldmo.com", "revcontent.com", "zedo.com",
        "juicyads.com", "trafficjunky.net", "onclickads.net", "adcash.com", "hilltopads.net",
    )

    fun shouldBlock(host: String?): Boolean {
        if (!enabled || host == null) return false
        var h = host.lowercase()
        while (h.contains('.')) {
            if (h in hosts) return true
            h = h.substringAfter('.')
        }
        return false
    }
}
