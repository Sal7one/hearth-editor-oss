package dev.hearth.core.navigation

/** Safe route context for diagnostics. Never includes media paths, source URLs or draft text. */
data class NavigationDescriptor(
    val screenId: String,
    val documentId: String?,
    val selectionId: String?,
)

fun Destination.descriptor() = NavigationDescriptor(screen.name.lowercase(), projectId, clipId)
