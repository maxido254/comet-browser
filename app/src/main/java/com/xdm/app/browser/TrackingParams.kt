package com.xdm.app.browser

import android.net.Uri

/** Removes tracking tags such as utm_ and fbclid from a link. Returns null when there is nothing to remove. */
object TrackingParams {
    private val tracking = Regex(
        "^(utm_[a-z0-9_]+|fbclid|gclid|gclsrc|dclid|msclkid|yclid|twclid|igshid|mc_eid|mc_cid|_hsenc|_hsmi|mkt_tok|ref_src|spm|vero_id|oly_enc_id|oly_anon_id)$",
        RegexOption.IGNORE_CASE,
    )

    fun clean(uri: Uri): Uri? {
        if (!uri.isHierarchical) return null
        val names = uri.queryParameterNames
        if (names.none { tracking.matches(it) }) return null
        val b = uri.buildUpon().clearQuery()
        for (n in names) if (!tracking.matches(n)) for (v in uri.getQueryParameters(n)) b.appendQueryParameter(n, v)
        return b.build()
    }
}
