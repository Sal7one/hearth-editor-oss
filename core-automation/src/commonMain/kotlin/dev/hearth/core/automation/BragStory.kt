package dev.hearth.core.automation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Only copy and a presentation choice cross the model boundary. FilmCraft owns every cut. */
@Serializable
data class BragStory(val beats: List<String>, val style: String) {
    fun valid() = style in styles && beats.size == 5 && beats.all { line ->
        line.isNotBlank() && line == line.trim() && line.length <= 48 &&
            line.none { it.isISOControl() || it in "|\u2028\u2029" }
    }

    fun request(project: String, revision: ULong, request: String) = DecisionRequest(
        requestId = request, projectId = project, baseRevision = revision.toString(),
        instruction = "Choose a launch video direction to match this five-scene story. " + beats.joinToString(" / "),
        context = buildJsonObject { put("task", "Choose pacing, type and motion for a product launch") },
        candidates = listOf(
            DecisionCandidate("polished", "Clean, practical and confident. Mint accents, restrained zoom, balanced rhythm."),
            DecisionCandidate("cinematic", "Dramatic, premium, emotional storytelling. Warm gold, quiet movement, longer reveal."),
            DecisionCandidate("app-store", "Playful, quick mobile feature demo. Punchy type, fast opening and energetic motion."),
            DecisionCandidate("keep_current", "No direction fits this story. Let the editor choose."),
        ),
    ).validate()

    fun edit(sequence: ULong): CraftProposedEdit {
        require(valid() && sequence > 0u)
        return CraftProposedEdit("hearth.video.brag", buildJsonObject {
            put("sequence", Json.parseToJsonElement(sequence.toString()))
            put("style", style)
            put("beats", buildJsonArray { beats.forEach { add(it) } })
        })
    }

    companion object {
        val styles = listOf("polished", "cinematic", "app-store")

        fun fromCommand(text: String): BragStory? {
            if (!text.startsWith("/brag ")) return null
            return BragStory(text.removePrefix("/brag ").split('|').map(String::trim), "polished")
                .takeIf { it.valid() }
        }

        fun read(data: JsonObject): BragStory? {
            if (data.keys != setOf("title", "beats", "style")) return null
            fun word(value: JsonElement?) = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            val beats = (data["beats"] as? JsonArray)?.map { word(it) ?: return null } ?: return null
            return BragStory(beats, word(data["style"]) ?: return null).takeIf { it.valid() }
        }
    }
}
