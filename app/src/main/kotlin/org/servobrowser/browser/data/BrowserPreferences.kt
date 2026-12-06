package org.servobrowser.browser.data

import android.content.Context
import org.servobrowser.api.RefreshRateMode
import org.servobrowser.api.SearchEngine
import org.servobrowser.api.ThemeMode

data class BrowserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.AUTO,
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val adblockEnabled: Boolean = true,
    val minimalUrlBar: Boolean = true,
    val clearHistoryOnExit: Boolean = false,
)

class BrowserPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("servo_browser_prefs", Context.MODE_PRIVATE)

    fun load(): BrowserSettings {
        val theme = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)

        val refresh = runCatching {
            RefreshRateMode.valueOf(
                prefs.getString(KEY_REFRESH_RATE, RefreshRateMode.AUTO.name) ?: RefreshRateMode.AUTO.name,
            )
        }.getOrDefault(RefreshRateMode.AUTO)

        val engine = SearchEngine.fromId(
            prefs.getString(KEY_SEARCH_ENGINE, SearchEngine.DUCKDUCKGO.id) ?: SearchEngine.DUCKDUCKGO.id,
        )

        return BrowserSettings(
            themeMode = theme,
            refreshRateMode = refresh,
            searchEngine = engine,
            adblockEnabled = prefs.getBoolean(KEY_ADBLOCK, true),
            minimalUrlBar = prefs.getBoolean(KEY_MINIMAL_URL, true),
            clearHistoryOnExit = prefs.getBoolean(KEY_CLEAR_ON_EXIT, false),
        )
    }

    fun save(settings: BrowserSettings) {
        prefs.edit()
            .putString(KEY_THEME, settings.themeMode.name)
            .putString(KEY_REFRESH_RATE, settings.refreshRateMode.name)
            .putString(KEY_SEARCH_ENGINE, settings.searchEngine.id)
            .putBoolean(KEY_ADBLOCK, settings.adblockEnabled)
            .putBoolean(KEY_MINIMAL_URL, settings.minimalUrlBar)
            .putBoolean(KEY_CLEAR_ON_EXIT, settings.clearHistoryOnExit)
            .apply()
    }

    companion object {
        private const val KEY_THEME = "theme_mode"
        private const val KEY_REFRESH_RATE = "refresh_rate_mode"
        private const val KEY_SEARCH_ENGINE = "search_engine"
        private const val KEY_ADBLOCK = "adblock_enabled"
        private const val KEY_MINIMAL_URL = "minimal_url_bar"
        private const val KEY_CLEAR_ON_EXIT = "clear_history_on_exit"
    }
}
