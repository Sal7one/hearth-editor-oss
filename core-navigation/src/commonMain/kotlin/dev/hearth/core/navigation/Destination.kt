package dev.hearth.core.navigation

import kotlinx.serialization.Serializable

@Serializable
enum class Screen {
    HOME,
    AGENTIC_STUDIO,
    LIBRARY,
    JOBS,
    LINK_INTAKE,
    EXISTING_COPY,
    DOWNLOAD,
    READY,
    LINK_ERROR,
    PHOTO,
    PHOTO_CROP,
    PHOTO_LAYERS,
    PHOTO_EXPORT,
    PHOTO_TO_VIDEO,
    PHOTO_COMPARE,
    VIDEO,
    AUDIO_SELECTED,
    OVERLAY_SELECTED,
    TEXT_SELECTED,
    ADD_MEDIA,
    VIDEO_CLIP_AUDIO,
    EXPORT,
    RECOVERY,
    SETTINGS,
    TEMPLATES,
    WORKFLOWS,
    WORKFLOW_DETAIL,
    AUTOMATION_REVIEW,
}

@Serializable
data class Destination(
    val screen: Screen,
    val projectId: String? = null,
    val jobId: String? = null,
    val intakeId: String? = null,
    val workflowId: String? = null,
    val clipId: String? = null,
    val trackId: String? = null,
) {
    init {
        require(
            listOf(projectId, jobId, intakeId, workflowId, clipId, trackId).all {
                it == null || it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl)
            }
        )
        require(clipId == null || projectId != null)
        require(trackId == null || projectId != null)
        require(clipId == null && trackId == null || screen in documentScreens) {
            "Selection needs a document destination"
        }
        if (screen in documentScreens) {
            require(projectId != null) { "$screen needs a project" }
            require(jobId == null && intakeId == null && workflowId == null) {
                "$screen cannot own unrelated records"
            }
        }
        if (screen == Screen.LINK_INTAKE) {
            require(projectId == null && jobId == null && workflowId == null) {
                "Link intake owns only an intake record"
            }
        }
        if (screen in applicationScreens) {
            require(
                projectId == null &&
                    intakeId == null &&
                    workflowId == null &&
                    (screen == Screen.JOBS || jobId == null)
            ) {
                "$screen has an invalid application identifier"
            }
        }
        if (screen == Screen.WORKFLOW_DETAIL) {
            require(workflowId != null) { "Workflow detail needs a workflow" }
            require(projectId == null && jobId == null && intakeId == null) {
                "Workflow detail cannot own unrelated records"
            }
        }
    }

    companion object {
        private val applicationScreens =
            setOf(
                Screen.HOME,
                Screen.AGENTIC_STUDIO,
                Screen.LIBRARY,
                Screen.JOBS,
                Screen.SETTINGS,
                Screen.TEMPLATES,
                Screen.WORKFLOWS,
            )
        val documentScreens =
            setOf(
                Screen.PHOTO,
                Screen.PHOTO_CROP,
                Screen.PHOTO_LAYERS,
                Screen.PHOTO_EXPORT,
                Screen.PHOTO_TO_VIDEO,
                Screen.PHOTO_COMPARE,
                Screen.VIDEO,
                Screen.AUDIO_SELECTED,
                Screen.OVERLAY_SELECTED,
                Screen.TEXT_SELECTED,
                Screen.ADD_MEDIA,
                Screen.VIDEO_CLIP_AUDIO,
                Screen.EXPORT,
            )
    }
}
