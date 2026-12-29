package dev.hearth.core.navigation

import kotlin.test.*

class NavigationPolicyTest {
    @Test
    fun everyDirtyToolExitRequiresAChoiceIncludingItsParent() {
        val current = Destination(Screen.PHOTO_CROP, "a")
        assertTrue(
            NavigationPolicy.requiresDiscard(current, Destination(Screen.PHOTO_EXPORT, "a"), true)
        )
        assertTrue(NavigationPolicy.requiresDiscard(current, Destination(Screen.PHOTO, "a"), true))
        assertFalse(NavigationPolicy.requiresDiscard(current, current, true))
        assertTrue(NavigationPolicy.requiresDiscard(current, Destination(Screen.HOME), true))
        assertTrue(NavigationPolicy.requiresDiscard(current, Destination(Screen.VIDEO, "b"), true))
        assertFalse(NavigationPolicy.requiresDiscard(current, Destination(Screen.HOME), false))
        assertFalse(NavigationPolicy.requiresDiscard(Destination(Screen.HOME), current, true))
    }
}
