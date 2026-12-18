package com.xdm.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xdm.app.browser.AdBlocker

/**
 * User settings. Fields are Compose state, so screens update on their own.
 * After changing any field, call [save].
 */
object Settings {
    data class Engine(val id: String, val name: String, val template: String)

    /** %s is replaced with the search words. */
    val engines = listOf(
        Engine("comet", "Comet Search (Google, web results only)", "https://www.google.com/search?q=%s&udm=14"),
        Engine("google", "Google", "https://www.google.com/search?q=%s"),
        Engine("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        Engine("bing", "Bing", "https://www.bing.com/search?q=%s"),
        Engine("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
        Engine("custom", "Custom address", ""),
    )

    var engineId by mutableStateOf("comet")
    var customTemplate by mutableStateOf("")
    var suggestions by mutableStateOf(true)
    var darkPages by mutableStateOf(false)
    var httpsUpgrade by mutableStateOf(true)
    var stripTracking by mutableStateOf(true)
    var gpc by mutableStateOf(true)
    var blockThirdParty by mutableStateOf(true)
    var clearOnExit by mutableStateOf(false)
    var accent by mutableStateOf("space")
    var wallpaper by mutableStateOf("stars") // none, stars, aurora, nebula or file
    var wallpaperUri by mutableStateOf("")
    var adBlock by mutableStateOf(true)
    var cosmetic by mutableStateOf(true)
    var autoUpdateLists by mutableStateOf(true)
    var autoTune by mutableStateOf(true)
    var defaultConnections by mutableIntStateOf(16)

    // Home screen
    var newsOn by mutableStateOf(true)
    var newsFeed by mutableStateOf("top")

    // Comet AI. The key is kept in this app's private storage and sent only to the provider chosen here.
    var aiMode by mutableStateOf("local") // "local" = on this phone (no key), "online" = your own key
    var aiModelUrl by mutableStateOf("")
    var aiHfToken by mutableStateOf("")
    var aiProvider by mutableStateOf("anthropic") // "anthropic" or "openai" (any OpenAI-compatible service)
    var aiKey by mutableStateOf("")
    var aiModel by mutableStateOf("claude-haiku-5-5")
    var aiBase by mutableStateOf("https://api.openai.com/v1")

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_settings", Context.MODE_PRIVATE)
        engineId = prefs.getString("engine", "comet") ?: "comet"
        customTemplate = prefs.getString("custom", "") ?: ""
        suggestions = prefs.getBoolean("suggestions", true)
        darkPages = if (prefs.contains("dark")) prefs.getBoolean("dark", false)
            else (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        httpsUpgrade = prefs.getBoolean("https", true)
        stripTracking = prefs.getBoolean("stripTracking", true)
        gpc = prefs.getBoolean("gpc", true)
        blockThirdParty = prefs.getBoolean("blockThirdParty", true)
        clearOnExit = prefs.getBoolean("clearOnExit", false)
        accent = prefs.getString("accent", "space") ?: "space"
        wallpaper = prefs.getString("wallpaper", "stars") ?: "stars"
        wallpaperUri = prefs.getString("wallpaperUri", "") ?: ""
        adBlock = prefs.getBoolean("adblock", true)
        cosmetic = prefs.getBoolean("cosmetic", true)
        autoUpdateLists = prefs.getBoolean("autoupdate", true)
        autoTune = prefs.getBoolean("autotune", true)
        defaultConnections = prefs.getInt("connections", 16).coerceIn(1, 32)
        newsOn = prefs.getBoolean("newsOn", true)
        newsFeed = prefs.getString("newsFeed", "top") ?: "top"
        aiMode = "local"
        aiModelUrl = prefs.getString("aiModelUrl", "") ?: ""
        aiHfToken = Secrets.decrypt(prefs.getString("aiHfToken", "")) ?: ""
        aiProvider = prefs.getString("aiProvider", "anthropic") ?: "anthropic"
        val rawKey = prefs.getString("aiKey", "") ?: ""
        aiKey = if (rawKey.startsWith("e:") || rawKey.startsWith("p:")) (Secrets.decrypt(rawKey) ?: "") else rawKey
        aiModel = prefs.getString("aiModel", defaultModel(aiProvider)) ?: defaultModel(aiProvider)
        aiBase = prefs.getString("aiBase", defaultBase()) ?: defaultBase()
        push()
    }

    fun save() {
        push()
        prefs.edit()
            .putString("engine", engineId)
            .putString("custom", customTemplate)
            .putBoolean("suggestions", suggestions)
            .putBoolean("dark", darkPages)
            .putBoolean("https", httpsUpgrade)
            .putBoolean("stripTracking", stripTracking)
            .putBoolean("gpc", gpc)
            .putBoolean("blockThirdParty", blockThirdParty)
            .putBoolean("clearOnExit", clearOnExit)
            .putString("accent", accent)
            .putString("wallpaper", wallpaper)
            .putString("wallpaperUri", wallpaperUri)
            .putBoolean("adblock", adBlock)
            .putBoolean("cosmetic", cosmetic)
            .putBoolean("autoupdate", autoUpdateLists)
            .putBoolean("autotune", autoTune)
            .putInt("connections", defaultConnections)
            .putBoolean("newsOn", newsOn)
            .putString("newsFeed", newsFeed)
            .putString("aiMode", aiMode)
            .putString("aiModelUrl", aiModelUrl)
            .putString("aiHfToken", Secrets.encrypt(aiHfToken))
            .putString("aiProvider", aiProvider)
            .putString("aiKey", Secrets.encrypt(aiKey))
            .putString("aiModel", aiModel)
            .putString("aiBase", aiBase)
            .apply()
    }

    fun defaultModel(provider: String) = if (provider == "openai") "gpt-4o-mini" else "claude-haiku-5-5"

    fun defaultBase() = "https://api.openai.com/v1"

    fun aiReady() = if (aiMode == "local") com.xdm.app.ai.LocalAi.present else aiKey.isNotBlank()

    /** Switches provider and swaps the model name only if it is still the other provider's default. */
    fun setProvider(p: String) {
        if (p == aiProvider) return
        if (aiModel.isBlank() || aiModel == defaultModel(aiProvider)) aiModel = defaultModel(p)
        aiProvider = p
        save()
    }

    private fun push() {
        AdBlocker.enabled = adBlock
        AdBlocker.cosmetic = cosmetic
    }

    /** The address template of the engine in use. Falls back to Google if a custom one is unusable. */
    fun template(): String {
        val t = if (engineId == "custom") customTemplate.trim()
        else engines.firstOrNull { it.id == engineId }?.template ?: ""
        return if (t.contains("%s") && (t.startsWith("http://") || t.startsWith("https://"))) t
        else engines.first { it.id == "google" }.template
    }

    fun engineName(): String =
        if (engineId == "custom" && template() == customTemplate.trim()) "your custom engine"
        else engines.firstOrNull { it.id == engineId }?.name?.substringBefore(" (") ?: "Google"

    fun searchUrl(query: String): String = template().replace("%s", Uri.encode(query))

    /** Suggestions come from Google, so they are only offered when Google is the engine. */
    fun suggestionsOn(): Boolean = suggestions && (engineId == "google" || engineId == "comet")
}
