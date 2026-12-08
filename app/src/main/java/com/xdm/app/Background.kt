package com.xdm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Many phones stop apps in the background to save battery, which pauses downloads. Android lets an app
 * ask the user to exempt it. We ask once, when the first download starts.
 */
object Background {
    var askNow by mutableStateOf(false)

    fun maybeAsk(ctx: Context) {
        val prefs = ctx.getSharedPreferences("comet_bg", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) return
        askNow = true
    }

    /** Downloads were stopped by the phone: ask again, even if the question was dismissed before. */
    fun nudge(ctx: Context) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) askNow = true
    }

    fun markAsked(ctx: Context) {
        ctx.getSharedPreferences("comet_bg", Context.MODE_PRIVATE).edit().putBoolean("asked", true).apply()
        askNow = false
    }

    fun openExemption(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            try {
                ctx.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
        }
    }
}

/** Set when the app is opened from the "Comet AI" home-screen icon. */
object Launch {
    const val OPEN_AI = "com.xdm.app.OPEN_AI"
    var openAi by mutableStateOf(false)
}
