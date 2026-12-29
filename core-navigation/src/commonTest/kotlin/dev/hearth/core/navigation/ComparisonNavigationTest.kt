package dev.hearth.core.navigation

import kotlin.test.*

class ComparisonNavigationTest {
    @Test
    fun compareIsOwnedByItsPhotoAndRestoresWithCorrectBack() {
        val compare = Destination(Screen.PHOTO_COMPARE, "photo-a")
        val state = NavigationState().open(compare)
        assertEquals(Destination(Screen.PHOTO, "photo-a"), state.back().current)
        assertEquals(state, NavigationState.restore(state.encode()))
        assertEquals(state, state.open(compare))
        val switched = state.open(Destination(Screen.PHOTO_COMPARE, "photo-b"))
        assertEquals(Destination(Screen.PHOTO, "photo-b"), switched.back().current)
        assertFails { Destination(Screen.PHOTO_COMPARE) }
    }

    @Test
    fun compareDeepLinkOnlyNavigatesToTheOwningPhoto() {
        val id = "00000000-0000-4000-8000-000000000001"
        val parsed =
            DeepLinkParser.parse("hearth://project/$id/photo?panel=compare")
                as DeepLinkResult.Accepted
        assertEquals(Destination(Screen.PHOTO_COMPARE, id), parsed.link.destination)
        assertTrue(
            DeepLinkParser.parse("hearth://project/$id/video?panel=compare")
                is DeepLinkResult.Rejected
        )
    }
}
