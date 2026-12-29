package dev.hearth.core.navigation

import kotlin.test.*

class DeepLinkTest {
    private val id = "05f38811-e499-43c8-930f-cafb39ffdd82"

    @Test
    fun everyProjectPanelHasARealOwnerAndReversibleBackStack() {
        val panels =
            mapOf(
                "photo" to listOf("crop", "layers", "export", "video"),
                "video" to listOf("audio", "overlay", "text", "add-media", "clip-audio", "export"),
            )
        for ((kind, values) in panels) for (panel in values) {
            val result =
                assertIs<DeepLinkResult.Accepted>(
                    DeepLinkParser.parse("hearth://project/$id/$kind?panel=$panel")
                )
            val state = NavigationState().open(result.link.destination)
            assertEquals(3, state.stack.size)
            assertEquals(
                if (kind == "photo") Screen.PHOTO else Screen.VIDEO,
                state.back().current.screen,
            )
            assertEquals(Screen.HOME, state.back().back().current.screen)
            assertEquals(state, NavigationState.restore(state.encode()))
            assertEquals(state, state.open(result.link.destination))
        }
    }

    @Test
    fun hostileOrAmbiguousArgumentsAreRejected() {
        listOf(
                "hearth://project/../photo",
                "hearth://project/$id/photo?panel=crop&panel=export",
                "hearth://project/$id/photo?run=export",
                "hearth://home#fragment",
                "hearth://home?x=y",
                "hearth://intake?url=file%3A%2F%2Fetc%2Fpasswd",
                "hearth://intake?url=https%3A%2F%2Fu%40host%2F",
                "hearth://intake?url=%C0%AF",
                "hearth://intake?url=https%3A%2F%2Fa%2F%0A",
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.parse(it), it) }
    }

    @Test
    fun intakeOnlyPrefillsAndPreservesEncodedQuery() {
        val result =
            assertIs<DeepLinkResult.Accepted>(
                DeepLinkParser.parse(
                    "hearth://intake?url=https%3A%2F%2Fexample.com%2Fwatch%3Fv%3D123%26t%3D5"
                )
            )
        assertEquals("https://example.com/watch?v=123&t=5", result.link.intakeUrl)
        assertEquals(Screen.LINK_INTAKE, result.link.destination.screen)
    }

    @Test
    fun openingAnExistingProjectsPanelRestoresItsOwnerBeforePanel() {
        val state =
            NavigationState()
                .open(Destination(Screen.PHOTO, "a"))
                .open(Destination(Screen.VIDEO, "b"))
                .open(Destination(Screen.PHOTO_CROP, "a"))
        assertEquals(Destination(Screen.PHOTO, "a"), state.back().current)
        assertEquals(Screen.HOME, state.back().back().current.screen)
    }

    @Test
    fun malformedWebAuthoritiesAreRejected() {
        listOf(
                "https://:",
                "https://host:abc",
                "https://host:70000",
                "https://a..b",
                "https://host/path%zz",
            )
            .forEach {
                assertIs<DeepLinkResult.Rejected>(DeepLinkParser.sharedUrl(it))
            }
    }

    @Test
    fun capacityNeverEvictsHomeOrCreatesAnOrphanPanel() {
        var state = NavigationState()
        repeat(31) { state = state.push(Destination(Screen.VIDEO, "project-$it")) }
        state = state.open(Destination(Screen.PHOTO_CROP, "new-project"))
        assertEquals(Destination(Screen.PHOTO_CROP, "new-project"), state.current)
        assertEquals(Destination(Screen.PHOTO, "new-project"), state.back().current)
        assertTrue(state.stack.size <= 32)
        while (state.canGoBack) state = state.back()
        assertEquals(Screen.HOME, state.current.screen)
    }
}
