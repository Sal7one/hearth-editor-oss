package dev.hearth.core.model

import kotlinx.serialization.Serializable

/**
 * A reusable starting configuration; it never contains copied source media or a rendered result.
 */
@Serializable
data class ProjectTemplate(
    override val id: String,
    val name: String,
    val kind: MediaProjectKind,
    val description: String = "",
    val canvas: CanvasSpec? = null,
    val steps: List<WorkflowStep> = emptyList(),
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long = createdAtEpochMs,
) : IdentifiedRecord {
    init {
        requireId(id)
        require(name.isNotBlank() && name.length <= 1024 && description.length <= 8192)
        require(createdAtEpochMs >= 0 && updatedAtEpochMs >= createdAtEpochMs)
        require(steps.size <= 64 && steps.map { it.id }.distinct().size == steps.size)
    }

    val requiredCapabilities: Set<String>
        get() = steps.flatMap { it.requiredCapabilities }.toSet()
}
