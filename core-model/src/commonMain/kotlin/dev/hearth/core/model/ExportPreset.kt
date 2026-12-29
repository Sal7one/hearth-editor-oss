package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ExportPreset(
    override val id: String,
    val name: String,
    val configuration: ExportConfiguration,
) : IdentifiedRecord {
    init {
        requireId(id)
        require(name.isNotBlank() && name.length <= 1024)
    }
}
