package com.sal7one.heartheditor

import androidx.compose.runtime.saveable.Saver

/**
 * Only stable route names and project IDs enter saved state, never bitmaps or document snapshots.
 */
internal sealed interface EditorRoute {
    data object Home : EditorRoute

    data object Library : EditorRoute

    data object Jobs : EditorRoute

    data object Link : EditorRoute

    data class Photo(val id: String) : EditorRoute

    data class Video(val id: String) : EditorRoute

    val projectId: String?
        get() =
            when (this) {
                is Photo -> id
                is Video -> id
                else -> null
            }

    val savedValue: String
        get() =
            when (this) {
                Home -> "home"
                Library -> "library"
                Jobs -> "jobs"
                Link -> "link"
                is Photo -> "photo/$id"
                is Video -> "video/$id"
            }

    fun homeSection(): EditorRoute =
        when (this) {
            Library -> Library
            Jobs -> Jobs
            else -> Home
        }

    companion object {
        private val projectIdPattern =
            Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

        fun restore(value: String): EditorRoute =
            when (value) {
                "home" -> Home
                "library" -> Library
                "jobs" -> Jobs
                "link" -> Link
                else -> {
                    val id = value.substringAfter('/', "")
                    if (!projectIdPattern.matches(id)) Home
                    else
                        when (value.substringBefore('/')) {
                            "photo" -> Photo(id)
                            "video" -> Video(id)
                            else -> Home
                        }
                }
            }

        val saver = Saver<EditorRoute, String>(save = { it.savedValue }, restore = { restore(it) })
    }
}
