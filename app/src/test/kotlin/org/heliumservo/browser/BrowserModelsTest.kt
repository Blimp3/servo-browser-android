package org.heliumservo.browser

import org.heliumservo.api.LoadStage
import org.heliumservo.api.RefreshRateMode
import org.heliumservo.api.SearchEngine
import org.heliumservo.api.SessionMode
import org.heliumservo.api.TabRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserModelsTest {
    @Test
    fun tabRecordTracksBlockedCountsAndNewTabState() {
        val ntp = TabRecord(id = 1L, sessionMode = SessionMode.NORMAL)
        assertTrue(ntp.isNewTabPage)
        assertEquals(0, ntp.totalBlockedCount)

        val loaded = ntp.copy(
            url = "https://example.com",
            blockedHttpCount = 4,
            blockedWebSocketCount = 2,
        )
        assertFalse(loaded.isNewTabPage)
        assertEquals(6, loaded.totalBlockedCount)
    }

    @Test
    fun refreshRateModesExposeExactTargets() {
        assertEquals(60f, RefreshRateMode.HZ_60.targetHz, 0.01f)
        assertEquals(120f, RefreshRateMode.HZ_120.targetHz, 0.01f)
        assertEquals(120f, RefreshRateMode.AUTO.targetHz, 0.01f)
    }

    @Test
    fun loadStageMapsServoCodesAccurately() {
        assertEquals(LoadStage.STARTED, LoadStage.fromCode(0))
        assertEquals(LoadStage.HEAD_PARSED, LoadStage.fromCode(1))
        assertEquals(LoadStage.COMPLETE, LoadStage.fromCode(2))
        assertEquals(LoadStage.STOPPED, LoadStage.fromCode(3))
        assertEquals(LoadStage.IDLE, LoadStage.fromCode(99))
    }

    @Test
    fun searchEngineDefaultsToDuckDuckGo() {
        assertEquals(SearchEngine.DUCKDUCKGO, SearchEngine.fromId("unknown"))
        assertEquals(SearchEngine.KAGI, SearchEngine.fromId("kagi"))
    }
}
