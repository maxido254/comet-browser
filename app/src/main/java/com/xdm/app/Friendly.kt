package com.xdm.app

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Turns a technical failure into something a person can understand and act on. */
object Friendly {
    fun explain(e: Throwable): String {
        val raw = e.message.orEmpty()
        val code = Regex("HTTP (\\d{3})").find(raw)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            e is UnknownHostException -> "Comet can\u2019t reach that site. Check your connection."
            e is SocketTimeoutException -> "The site took too long to answer. Try again in a moment."
            e is SSLException -> "Comet couldn\u2019t make a secure connection to the site."
            raw.contains("ENOSPC", true) || raw.contains("No space", true) -> "Your phone is out of space. Free some up, then resume."
            code == 401 || code == 403 -> "The site won\u2019t let Comet download this. You may need to be signed in."
            code == 404 || code == 410 -> "That file isn\u2019t there any more."
            code == 429 -> "The site is busy right now. Wait a little, then resume."
            code != null && code >= 500 -> "The site is having trouble. Try again later."
            raw.contains("ended early", true) || raw.contains("unexpected end", true) || raw.contains("reset", true) ->
                "The connection dropped. Tap Resume to carry on where it stopped."
            raw.isBlank() || raw.startsWith("java.") || raw.startsWith("android.") || e !is IOException && raw.length < 4 ->
                "Something went wrong. Tap Resume to try again."
            else -> raw
        }
    }
}
