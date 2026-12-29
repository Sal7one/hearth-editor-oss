package dev.hearth.core.navigation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Bounded, serializable navigation. Platform back and app back use the same transition. */
@Serializable
data class NavigationState(
    val stack: List<Destination> = listOf(Destination(Screen.HOME)),
    val schemaVersion: Int = 1,
) {
    init {
        require(schemaVersion == 1) { "Unsupported navigation schema" }
        require(stack.isNotEmpty() && stack.size <= 32 && stack.first() == Destination(Screen.HOME))
    }

    val current: Destination
        get() = stack.last()

    val canGoBack: Boolean
        get() = stack.size > 1

    /** Both entry points enforce ownership; callers cannot push an orphan inspector. */
    fun push(destination: Destination): NavigationState = open(destination)

    private fun append(destination: Destination): NavigationState {
        if (destination == current) return this
        val extended = stack + destination
        if (extended.size <= 32) return copy(stack = extended)
        // Keep Home and the newest journey. If eviction cuts off a panel's owner,
        // discard that orphaned panel as well so Back remains meaningful.
        val recent = extended.drop(1).takeLast(31).dropWhile { it.screen in ownedPanels }
        return copy(stack = listOf(Destination(Screen.HOME)) + recent)
    }

    fun open(destination: Destination): NavigationState {
        // P06 is launched from P05's real action. Keep that sheet as the exact Back origin.
        // A direct P06 entry still gets PHOTO as its owner through the rule below.
        if (
            current.screen == Screen.PHOTO_EXPORT &&
                destination.screen == Screen.PHOTO_TO_VIDEO &&
                current.projectId == destination.projectId
        )
            return append(destination)
        // Selection and a currently visible job focus are state within an owner. A fresh job
        // notification over another screen must keep that screen as its exact Back origin.
        val existing =
            if (destination.screen == Screen.JOBS) {
                if (current.screen == Screen.JOBS) stack.lastIndex else -1
            } else {
                stack.indexOfLast {
                    if (destination.screen in editorScreens) it.sameEditor(destination)
                    else it == destination
                }
            }
        if (existing >= 0) return copy(stack = stack.take(existing) + destination)
        val owner =
            when (destination.screen) {
                Screen.PHOTO_CROP,
                Screen.PHOTO_LAYERS,
                Screen.PHOTO_EXPORT,
                Screen.PHOTO_COMPARE,
                Screen.PHOTO_TO_VIDEO -> Destination(Screen.PHOTO, destination.projectId)
                Screen.AUDIO_SELECTED,
                Screen.OVERLAY_SELECTED,
                Screen.TEXT_SELECTED,
                Screen.ADD_MEDIA,
                Screen.VIDEO_CLIP_AUDIO,
                Screen.EXPORT -> Destination(Screen.VIDEO, destination.projectId)
                else -> null
            }
        if (owner != null) {
            val ownerIndex = stack.indexOfLast { it.sameEditor(owner) }
            if (ownerIndex >= 0) return copy(stack = stack.take(ownerIndex + 1)).append(destination)
            return append(owner).append(destination)
        }
        return append(destination)
    }

    fun back(): NavigationState = if (canGoBack) copy(stack = stack.dropLast(1)) else this

    fun root(screen: Screen): NavigationState {
        require(screen in setOf(Screen.HOME, Screen.AGENTIC_STUDIO, Screen.LIBRARY, Screen.JOBS))
        return NavigationState(
            if (screen == Screen.HOME) listOf(Destination(screen))
            else listOf(Destination(Screen.HOME), Destination(screen))
        )
    }

    fun encode(): String = snapshotJson.encodeToString(serializer(), this)

    companion object {
        private val snapshotJson = Json { encodeDefaults = true }
        private const val maxSnapshotCharacters = 65_536
        private val editorScreens = setOf(Screen.PHOTO, Screen.VIDEO)

        private fun Destination.sameEditor(other: Destination) =
            screen == other.screen && projectId == other.projectId

        private val ownedPanels =
            setOf(
                Screen.PHOTO_CROP,
                Screen.PHOTO_LAYERS,
                Screen.PHOTO_EXPORT,
                Screen.PHOTO_TO_VIDEO,
                Screen.PHOTO_COMPARE,
                Screen.AUDIO_SELECTED,
                Screen.OVERLAY_SELECTED,
                Screen.TEXT_SELECTED,
                Screen.ADD_MEDIA,
                Screen.VIDEO_CLIP_AUDIO,
                Screen.EXPORT,
            )

        fun restore(value: String): NavigationState =
            runCatching {
                    require(value.length <= maxSnapshotCharacters) {
                        "Navigation snapshot is too large"
                    }
                    // A legacy snapshot without schemaVersion decodes as version 1.
                    val decoded = snapshotJson.decodeFromString(serializer(), value)
                    // Rebuild through the same owner-aware transition used for new navigation.
                    // Old or malformed snapshots cannot leave an orphan panel on Back.
                    decoded.stack.drop(1).fold(NavigationState()) { state, destination ->
                        state.open(destination)
                    }
                }
                .getOrDefault(NavigationState())
    }
}
