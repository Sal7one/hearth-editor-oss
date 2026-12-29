package com.sal7one.heartheditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteServerPolicyTest {
    @Test
    fun savedCredentialsAreScopedToTheConfiguredBaseForReadsAndSaves() {
        val saved = "https://server.example/v1"
        assertTrue(canReuseServerKey(saved, saved))
        assertFalse(canReuseServerKey(null, saved))
        assertFalse(canReuseServerKey("", ""))
        for (changed in listOf(
            "https://other.example/v1", "http://server.example/v1",
            "https://server.example:8443/v1", "https://server.example/tenant/v1",
        )) {
            assertFalse(canReuseServerKey(saved, changed))
        }
    }

    @Test
    fun credentialsAndQueriesDoNotBelongInServerSettings() {
        for (bad in listOf(
            "https://user@server.example", "https://server.example?header=x", "https://server.example#part",
            "file:///tmp", "http://server.example:99999", "https:///missing-host",
        )) {
            assertTrue(runCatching { remoteServerBase(bad) }.isFailure)
        }
    }

    @Test
    fun layerLinksStayOnTheConfiguredServer() {
        val base = "https://server.example"
        val url = "$base/view?filename=layer%201.png"
        assertEquals(url, resolveLayerGenUrl(base, "/view?filename=layer 1.png"))
        assertEquals(url, resolveLayerGenUrl(base, url))
        for (bad in listOf(
            "https://other.example/image", "//other.example/image", "http://server.example/image",
            "https://server.example:8443/image", "https://server.example@other.example/image", "file:///tmp",
        )) {
            assertTrue(runCatching { resolveLayerGenUrl(base, bad) }.isFailure)
        }
    }

    @Test
    fun localHttpIsAvailableWithoutAutomaticRedirects() {
        val url = "http://127.0.0.1:8188"
        assertEquals("127.0.0.1", remoteServerBase(url).host)
        // Opening the handle does not perform a network request.
        val connection = openRemoteServerConnection("$url/studio/health")
        try {
            assertFalse(connection.instanceFollowRedirects)
        } finally {
            connection.disconnect()
        }
    }
}
