package dev.hearth.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Typed, declarative steps. None is a script, engine command string, or permission to execute. */
@Serializable
sealed class WorkflowStep {
    abstract val id: String
    abstract val requiredCapabilities: Set<String>

    @Serializable
    @SerialName("resize_photo")
    data class ResizePhoto(
        override val id: String,
        val dimensions: CanvasSpec,
    ) : WorkflowStep() {
        init {
            requireId(id)
        }

        override val requiredCapabilities: Set<String>
            get() = setOf("photo.resize")
    }

    @Serializable
    @SerialName("trim_video")
    data class TrimVideo(
        override val id: String,
        val inUs: Long,
        val outUs: Long,
    ) : WorkflowStep() {
        init {
            requireId(id)
            require(inUs >= 0 && outUs > inUs)
        }

        override val requiredCapabilities: Set<String>
            get() = setOf("video.trim")
    }

    @Serializable
    @SerialName("export_media")
    data class ExportMedia(
        override val id: String,
        val configuration: ExportConfiguration,
    ) : WorkflowStep() {
        init {
            requireId(id)
        }

        override val requiredCapabilities: Set<String>
            get() = setOf(configuration.requiredCapability)
    }

    @Serializable
    @SerialName("analyze")
    data class Analyze(
        override val id: String,
        val analysis: AnalysisKind,
        val modelId: String? = null,
    ) : WorkflowStep() {
        init {
            requireId(id)
            modelId?.let(::requireId)
        }

        override val requiredCapabilities: Set<String>
            get() = setOf("analysis.${analysis.name.lowercase()}")
    }
}
