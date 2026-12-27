package org.servobrowser.api

import java.net.URI
import java.net.URLEncoder

data class ResolvedAddress(
    val url: String,
    val bangUsed: String? = null,
)

object AddressResolver {
    private val localBangs: Map<String, String> = mapOf(
        "!w" to "https://en.wikipedia.org/w/index.php?search=%s",
        "!gh" to "https://github.com/search?q=%s",
        "!ddg" to "https://duckduckgo.com/?q=%s",
        "!yt" to "https://m.youtube.com/results?search_query=%s",
        "!mdn" to "https://developer.mozilla.org/en-US/search?q=%s",
        "!rs" to "https://docs.rs/releases/search?query=%s",
        "!crates" to "https://crates.io/search?q=%s",
        "!kt" to "https://kotlinlang.org/api/latest/jvm/stdlib/?q=%s",
        "!sp" to "https://www.startpage.com/sp/search?query=%s",
        "!b" to "https://search.brave.com/search?q=%s",
        "!k" to "https://kagi.com/search?q=%s",
        "!hn" to "https://hn.algolia.com/?q=%s",
        "!npm" to "https://www.npmjs.com/search?q=%s",
        "!arch" to "https://wiki.archlinux.org/index.php?search=%s",
    )

    private val knownSchemes = setOf("http", "https", "about", "data", "file")

    fun resolve(rawInput: String, defaultEngine: SearchEngine = SearchEngine.DUCKDUCKGO): ResolvedAddress {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ResolvedAddress("about:blank")
        }

        // Local offline !bangs route directly without contacting the default search engine.
        val bangMatch = matchLocalBang(trimmed)
        if (bangMatch != null) {
            val (bang, query) = bangMatch
            val template = localBangs[bang]!!
            val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
            return ResolvedAddress(url = template.replace("%s", encoded), bangUsed = bang)
        }

        if (trimmed.equals("about:blank", ignoreCase = true)) {
            return ResolvedAddress("about:blank")
        }

        val schemeSplit = trimmed.indexOf(':')
        if (schemeSplit > 0) {
            val scheme = trimmed.substring(0, schemeSplit).lowercase()
            if (scheme in knownSchemes) {
                return ResolvedAddress(trimmed)
            }
        }

        if (!trimmed.any { it.isWhitespace() } && looksLikeHost(trimmed)) {
            val scheme = if (isLocalAddress(trimmed)) "http" else "https"
            return ResolvedAddress("$scheme://$trimmed")
        }

        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        return ResolvedAddress(defaultEngine.queryTemplate.replace("%s", encoded))
    }

    // The engine takes the type of a local page from the end of its name.
    fun localPageName(displayName: String?): String {
        val base = displayName.orEmpty().substringAfterLast('/').substringBeforeLast('.').take(80)
        return base.ifBlank { "page" } + ".html"
    }

    fun formatMinimalHost(url: String): String {
        if (url.isBlank() || url == "about:blank") return ""
        return try {
            val uri = URI(url)
            if (uri.scheme == "file") return uri.path.substringAfterLast('/')
            val host = uri.host ?: return url
            val cleanHost = host.removePrefix("www.")
            if (uri.port > 0 && uri.port != 80 && uri.port != 443) {
                "$cleanHost:${uri.port}"
            } else {
                cleanHost
            }
        } catch (_: Exception) {
            url
        }
    }

    fun extractHost(url: String): String {
        return try {
            URI(url).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun detectBangPrefix(rawInput: String): String? {
        val trimmed = rawInput.trimStart()
        if (!trimmed.startsWith("!")) return null
        val token = trimmed.substringBefore(' ').lowercase()
        return if (token in localBangs) token else null
    }

    private fun matchLocalBang(input: String): Pair<String, String>? {
        val tokens = input.split(Regex("\\s+"))
        if (tokens.isEmpty()) return null
        val first = tokens.first().lowercase()
        if (first in localBangs) {
            return first to tokens.drop(1).joinToString(" ")
        }
        val last = tokens.last().lowercase()
        if (tokens.size > 1 && last in localBangs) {
            return last to tokens.dropLast(1).joinToString(" ")
        }
        return null
    }

    private fun looksLikeHost(candidate: String): Boolean {
        val authority = candidate.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPart = authority.substringBefore(':')
        if (hostPart.equals("localhost", ignoreCase = true)) return true
        if (hostPart.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) return true
        if (hostPart.startsWith("[") && hostPart.endsWith("]")) return true
        val dotIndex = hostPart.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= hostPart.length - 1) return false
        val tld = hostPart.substring(dotIndex + 1)
        return tld.length >= 2 && tld.all { it.isLetter() }
    }

    private fun isLocalAddress(candidate: String): Boolean {
        val host = candidate.substringBefore('/').substringBefore(':').lowercase()
        return host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host.startsWith("192.168.")
    }
}
