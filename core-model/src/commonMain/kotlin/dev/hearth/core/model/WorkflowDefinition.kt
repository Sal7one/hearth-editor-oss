package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
data class WorkflowDefinition(
    override val id: String,
    val name: String,
    val steps: List<WorkflowStep>,
    val description: String = "",
) : IdentifiedRecord {
    init {
        requireId(id)
        require(name.isNotBlank() && name.length <= 1024 && description.length <= 8192)
        require(steps.size in 1..64 && steps.map { it.id }.distinct().size == steps.size)
    }

    val requiredCapabilities: Set<String>
        get() = steps.flatMap { it.requiredCapabilities }.toSet()

    fun missingCapabilities(available: Set<String>): Set<String> = requiredCapabilities - available
}
