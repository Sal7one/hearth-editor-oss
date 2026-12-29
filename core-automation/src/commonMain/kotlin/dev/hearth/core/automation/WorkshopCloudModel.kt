package dev.hearth.core.automation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class WorkshopCloudModel(
    val provider: WorkshopProvider,
    val id: String,
    val name: String,
    val genUi: Boolean,
) {
    init {
        require(provider.isCloud && id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_./:@+\\-]{0,179}")))
        require(name.isNotBlank() && name.length <= 120 && name.none { it.isISOControl() })
    }

    companion object {
        val deepSeekDefaults =
            listOf(
                WorkshopCloudModel(
                    WorkshopProvider.DEEPSEEK,
                    "deepseek-flash",
                    "DeepSeek Flash",
                    true,
                ),
                WorkshopCloudModel(
                    WorkshopProvider.DEEPSEEK,
                    "deepseek-v4-pro",
                    "DeepSeek V4 Pro",
                    true,
                ),
            )

        fun knownDeepSeekTools(id: String) =
            deepSeekDefaults.any { it.id == id } ||
                id in setOf("deepseek-v4-flash", "deepseek-v4-flash-vision-exp")

        fun readCatalog(provider: WorkshopProvider, raw: String): List<WorkshopCloudModel> {
            val root =
                Json.parseToJsonElement(raw) as? JsonObject ?: error("Invalid model catalog.")
            val models = root["data"] as? JsonArray ?: error("Invalid model catalog.")
            return models
                .asSequence()
                .take(1000)
                .mapNotNull { item ->
                    val model = item as? JsonObject ?: return@mapNotNull null
                    val id = model.string("id") ?: return@mapNotNull null
                    val name =
                        model.string("name")?.trim()?.take(120)?.ifBlank { id.take(120) }
                            ?: id.take(120)
                    val tools =
                        if (provider == WorkshopProvider.DEEPSEEK) {
                            knownDeepSeekTools(id) || (model["supported_parameters"] as? JsonArray)?.contains(JsonPrimitive("tools")) == true
                        } else {
                            (model["supported_parameters"] as? JsonArray)?.any {
                                it == JsonPrimitive("tools")
                            } == true
                        }
                    runCatching { WorkshopCloudModel(provider, id, name, tools) }.getOrNull()
                }
                .distinctBy { it.id }
                .sortedWith(compareBy({ !it.genUi }, { it.name.lowercase() }))
                .toList()
        }

        private fun JsonObject.string(key: String) =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
