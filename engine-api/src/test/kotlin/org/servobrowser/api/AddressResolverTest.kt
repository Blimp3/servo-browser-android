package org.servobrowser.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressResolverTest {
    @Test
    fun resolvesBareDomainToHttps() {
        val res = AddressResolver.resolve("example.com/path?a=1")
        assertEquals("https://example.com/path?a=1", res.url)
        assertNull(res.bangUsed)
    }

    @Test
    fun resolvesLocalAddressesToHttp() {
        assertEquals("http://127.0.0.1:8080/test", AddressResolver.resolve("127.0.0.1:8080/test").url)
        assertEquals("http://localhost:3000", AddressResolver.resolve("localhost:3000").url)
        assertEquals("http://192.168.1.100", AddressResolver.resolve("192.168.1.100").url)
    }

    @Test
    fun resolvesLeadingAndTrailingLocalBangsWithoutDefaultSearchEngine() {
        val leading = AddressResolver.resolve("!gh servo android", SearchEngine.DUCKDUCKGO)
        assertEquals("https://github.com/search?q=servo+android", leading.url)
        assertEquals("!gh", leading.bangUsed)

        val trailing = AddressResolver.resolve("servo engine !w", SearchEngine.KAGI)
        assertEquals("https://en.wikipedia.org/w/index.php?search=servo+engine", trailing.url)
        assertEquals("!w", trailing.bangUsed)

        val yt = AddressResolver.resolve("!yt music", SearchEngine.DUCKDUCKGO)
        assertEquals("https://m.youtube.com/results?search_query=music", yt.url)
        assertEquals("!yt", yt.bangUsed)
    }

    @Test
    fun detectsBangPrefixOnlyForKnownBangs() {
        assertEquals("!gh", AddressResolver.detectBangPrefix("!gh servo"))
        assertEquals("!w", AddressResolver.detectBangPrefix("  !W rust"))
        assertNull(AddressResolver.detectBangPrefix("!nonexistent test"))
        assertNull(AddressResolver.detectBangPrefix("example.com"))
    }

    @Test
    fun resolvesPlainQueryWithConfiguredSearchEngine() {
        assertEquals(
            "https://duckduckgo.com/?q=helium+browser",
            AddressResolver.resolve("helium browser", SearchEngine.DUCKDUCKGO).url,
        )
        assertEquals(
            "https://search.brave.com/search?q=servo+gpu",
            AddressResolver.resolve("servo gpu", SearchEngine.BRAVE).url,
        )
    }

    @Test
    fun preservesExplicitSchemesAndAboutBlank() {
        assertEquals("about:blank", AddressResolver.resolve("").url)
        assertEquals("about:blank", AddressResolver.resolve("about:blank").url)
        assertEquals("https://servo.org", AddressResolver.resolve("https://servo.org").url)
        assertEquals("http://example.com", AddressResolver.resolve("http://example.com").url)
    }

    @Test
    fun formatsMinimalHostAndExtractsHostCleanly() {
        assertEquals("servo.org", AddressResolver.formatMinimalHost("https://www.servo.org/blog/2026"))
        assertEquals("127.0.0.1:8080", AddressResolver.formatMinimalHost("http://127.0.0.1:8080/page"))
        assertEquals("", AddressResolver.formatMinimalHost("about:blank"))
        assertEquals("m.youtube.com", AddressResolver.extractHost("https://m.youtube.com/watch?v=123"))
    }
    @Test
    fun showsOnlyTheNameOfALocalPage() {
        val url = "file:///data/user/0/org.servobrowser.browser/cache/opened/storm%20preview.html"
        assertEquals("storm preview.html", AddressResolver.formatMinimalHost(url))
        assertEquals(url, AddressResolver.resolve(url).url)
    }

    @Test
    fun namesALocalPageSoThatItStaysInItsFolderAndEndsWithHtml() {
        assertEquals("storm.preview.html", AddressResolver.localPageName("storm.preview.htm"))
        assertEquals("storm.html", AddressResolver.localPageName("../../databases/storm"))
        assertEquals("page.html", AddressResolver.localPageName(null))
        assertEquals("page.html", AddressResolver.localPageName(".html"))
        assertEquals(85, AddressResolver.localPageName("x".repeat(400)).length)
    }
}
