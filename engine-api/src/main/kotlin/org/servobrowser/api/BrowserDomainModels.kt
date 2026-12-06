package org.servobrowser.api

enum class SessionMode {
    NORMAL,
    PRIVATE,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class RefreshRateMode(val label: String, val targetHz: Float) {
    AUTO("Auto (up to 120Hz)", 120f),
    HZ_60("60Hz", 60f),
    HZ_120("120Hz", 120f),
}

enum class LoadStage(val code: Int, val fraction: Float) {
    IDLE(-1, 0f),
    STARTED(0, 0.25f),
    HEAD_PARSED(1, 0.72f),
    COMPLETE(2, 1f),
    STOPPED(3, 0f);

    companion object {
        fun fromCode(code: Int): LoadStage =
            entries.firstOrNull { it.code == code } ?: IDLE
    }
}

enum class SearchEngine(val id: String, val label: String, val queryTemplate: String) {
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    KAGI("kagi", "Kagi", "https://kagi.com/search?q=%s"),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s"),
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
    QWANT("qwant", "Qwant", "https://www.qwant.com/?q=%s");

    companion object {
        fun fromId(id: String): SearchEngine =
            entries.firstOrNull { it.id == id } ?: DUCKDUCKGO
    }
}

data class TabRecord(
    val id: Long,
    val sessionMode: SessionMode,
    val url: String = "",
    val title: String = "New tab",
    val loadStage: LoadStage = LoadStage.IDLE,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isFullscreen: Boolean = false,
    val blockedHttpCount: Int = 0,
    val blockedWebSocketCount: Int = 0,
    val lastCrashReason: String? = null,
) {
    val isNewTabPage: Boolean
        get() = url.isBlank() || url == "about:blank"

    val totalBlockedCount: Int
        get() = blockedHttpCount + blockedWebSocketCount
}

data class BookmarkEntry(
    val id: Long = 0,
    val url: String,
    val title: String,
    val createdAtMs: Long,
)

data class HistoryEntry(
    val id: Long = 0,
    val url: String,
    val title: String,
    val visitedAtMs: Long,
)

sealed interface EngineConnectionState {
    data object Disconnected : EngineConnectionState
    data object Connecting : EngineConnectionState
    data class Connected(val pid: Int, val variant: String, val configDir: String) : EngineConnectionState
    data class Crashed(val reason: String) : EngineConnectionState
}
