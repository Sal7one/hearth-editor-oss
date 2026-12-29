package dev.hearth.core.navigation

object NavigationPolicy {
    /** A dirty workspace draft cannot be left by Back, another panel, or another project. */
    fun requiresDiscard(current: Destination, next: Destination, dirty: Boolean): Boolean =
        dirty && current.projectId != null && current != next
}
