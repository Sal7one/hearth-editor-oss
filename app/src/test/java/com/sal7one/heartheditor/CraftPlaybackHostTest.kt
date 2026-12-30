package com.sal7one.heartheditor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftPlaybackHostTest {
    @Test fun configurationChangePreservesPlaybackAndPendingSeek() {
        val host = CraftPlaybackHost()
        host.onStart()
        val request = host.session
        host.onStop(changingConfigurations = true)
        assertTrue(host.canPlay())
        host.onStart()
        assertTrue(host.canPlay(request))
    }

    @Test fun backgroundingPausesAndInvalidatesAnUnfinishedPlayRequest() {
        val host = CraftPlaybackHost()
        host.onStart()
        val request = host.session
        host.onStop(changingConfigurations = false)
        assertFalse(host.canPlay())
        assertFalse(host.canPlay(request))
        host.onStart()
        assertFalse(host.canPlay(request))
        assertTrue(host.canPlay())
    }

    @Test fun seekWithoutVisibleHostCannotStartPlaybackLater() {
        val host = CraftPlaybackHost()
        assertFalse(host.canPlay())
        val request = host.session
        host.onStart()
        assertFalse(host.canPlay(request))
    }
}
