package dev.hearth.core.common

import kotlin.test.*

class MediaTimeTest {
    @Test
    fun parsingNeverUsesFloatingPointOrOverflow() {
        assertEquals(1_000_001L, MediaTime.seconds("1.000001"))
        assertNull(MediaTime.seconds("9223372036854775807"))
        assertNull(MediaTime.seconds("-1"))
        assertNull(MediaTime.seconds("NaN"))
        assertEquals("1:01.23", MediaTime.clock(61_234_567, true))
    }

    @Test
    fun pathsRejectEscapesAndNetworkLocations() {
        assertTrue(RelativeAssetPath.isSafe("assets/source.mp4"))
        listOf("../source", "https://host/image", "/tmp/a", "a//b").forEach {
            assertFalse(RelativeAssetPath.isSafe(it))
        }
    }
}
