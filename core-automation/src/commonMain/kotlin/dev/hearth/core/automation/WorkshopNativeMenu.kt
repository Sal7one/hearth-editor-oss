package dev.hearth.core.automation

import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.MediaProjectKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Durable cards store menu choices. Native commands and document identifiers stay on the device. */
@Serializable
data class WorkshopNativeChoice(
    val id: String,
    val label: String,
    val text: String? = null,
    val settings: JsonObject = JsonObject(emptyMap()),
) {
    val reviewLabel: String
        get() = if (settings.isEmpty()) label else
            "$label · " + settings.entries.joinToString { (key, value) -> "$key ${(value as? JsonPrimitive)?.content ?: value}" }
}

internal fun WorkshopCard.Native.validSelection() =
    target.length in 1..128 && choices.size in 1..4 &&
        choices.map { it.id }.distinct().size == choices.size &&
        choices.all {
            it.id.length in 1..124 && it.label.length in 1..160 &&
                it.settings.size <= 24 && it.settings.all { (key, value) ->
                    key.length in 1..48 && when (value) {
                        is JsonArray -> value.validPoint()
                        is JsonPrimitive -> value !is JsonNull && value.content.length in 1..64
                        else -> false
                    }
                } &&
                (it.text == null || (it.text.isNotBlank() && it.text.length <= 100 && it.text.none(Char::isISOControl)))
        }

/** Bind a short-lived menu to a specific native selection. Rebuild and compare before rendering. */
class WorkshopNativeMenu private constructor(
    private val photo: Boolean,
    private val target: String,
    private val entries: List<Entry>,
    private val recipeTools: Set<String>,
    private val timeline: CraftTimeline? = null,
    private val options: Map<String, List<String>> = emptyMap(),
) {
    private class Entry(
        val id: String, val group: String, val label: String, val family: String,
        val title: Boolean, val alone: Boolean, val controls: JsonObject = JsonObject(emptyMap()),
        val requiresSettings: Boolean = false,
        val resolve: (WorkshopNativeChoice) -> CraftAgentStep,
    )

    /** Local metadata. The provider only sees the public projection in list_edits. */
    fun snapshot() = buildJsonObject {
        put("target", target)
        putJsonArray("recipes") { recipeTools.forEach { add(it) } }
        putJsonObject("options") {
            options.forEach { (tool, allowed) -> putJsonArray(tool) { allowed.forEach { add(it) } } }
        }
        putJsonArray("choices") {
            entries.forEach { entry ->
                addJsonObject {
                    put("id", entry.id)
                    put("group", entry.group)
                    put("label", entry.label)
                    put("family", entry.family)
                    if (entry.requiresSettings) put("requires_settings", true)
                    if (entry.controls.isNotEmpty()) put("controls", entry.controls)
                    if (entry.title) put("requires_text", true)
                    if (entry.alone) put("standalone", true)
                }
            }
        }
    }

    fun steps(card: WorkshopCard.Native): List<CraftAgentStep> {
        val error = "The selection or document changed. Ask for a fresh preview."
        check(card.photo == photo && card.target == target && card.validSelection()) { error }
        val resolved = card.choices.map { choice ->
            entries.singleOrNull { it.id == choice.id && it.label == choice.label && it.title == (choice.text != null) }
                ?: error(error)
        }
        check(resolved.map { it.family }.distinct().size == resolved.size &&
            (resolved.size == 1 || resolved.none { it.alone })) { "Preview these changes separately." }
        val steps = resolved.mapIndexed { index, entry ->
            val choice = card.choices[index]
            check(validControls(entry.controls, choice.settings)) { error }
            entry.resolve(choice)
        }
        if (timeline != null) check(CraftVideoTools.commands(steps, timeline).size in 1..128) {
            "These choices can't be combined. Preview them separately."
        }
        return steps
    }

    companion object {
        private fun liveEntries(toolbox: CraftAgentToolbox) = toolbox.registry.map { option ->
            Entry(option.id, option.group, option.label, option.id, false, option.standalone, option.controls, option.requiresSettings) {
                option.step(it.settings)
            }
        }

        fun video(target: String, toolbox: CraftAgentToolbox, timeline: CraftTimeline): WorkshopNativeMenu {
            val palette = CraftVideoPalette(timeline, toolbox)
            val choices = VideoEditGroup.entries.flatMap { group ->
                palette.options(group).map { option ->
                    val family = when (group) {
                        VideoEditGroup.TITLES -> "titles"
                        VideoEditGroup.SPEED -> "speed"
                        VideoEditGroup.STACKS -> "creative_effect"
                        else -> option.toolId
                    }
                    Entry(option.id, group.name.lowercase(), option.label.take(160), family,
                        group == VideoEditGroup.TITLES, group == VideoEditGroup.SPEED ||
                            group == VideoEditGroup.TRIM || group == VideoEditGroup.TIMELINE ||
                            option.toolId == CraftAudioCrossfades.TOOL) { choice ->
                        palette.step(group, option.id, choice.text.orEmpty())
                    }
                }
            }
            val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: timeline.clips.singleOrNull()
            val recipes = if (clip == null || timeline.soundOnlySelection) emptySet() else
                toolbox.tools.filter { it.ranged != null && (clip.gainTarget != null || it.id !in setOf("volume", "mute")) }
                    .mapTo(mutableSetOf()) { it.id }
            return WorkshopNativeMenu(false, target, choices + liveEntries(toolbox), recipes, timeline)
        }

        fun photo(target: String, toolbox: CraftAgentToolbox): WorkshopNativeMenu {
            val recipes = CraftRecipeTool.entries.filter { it.kind == MediaProjectKind.PHOTO }
                .map { it.wireId }.toSet()
            val choices = buildList {
                for (tool in toolbox.tools) {
                    if (tool.id.startsWith("live_") || tool.text || tool.targets.isNotEmpty() || tool.id == "vectorize") continue
                    fun addOption(option: String, edits: List<CraftProposedEdit>) {
                        // Compound edits need the recipe editor so users cannot disable setup commands separately.
                        if (edits.size != 1 || edits.any { it.shared }) return
                        val label = (edits.first().label ?: tool.description).take(160)
                        val id = if (tool.id.startsWith("cmd.")) "filter.$size" else "${tool.id}.$option"
                        if (id.length > 124 || label.isBlank()) return
                        if (label in tool.commandIds) return
                        val family = if (tool.family.startsWith("cmd.")) id else tool.family
                        add(Entry(id, tool.group, label, family, false, tool.standalone) {
                            CraftAgentStep(tool.id, label, 1.0, true, edits)
                        })
                    }
                    when (val parameter = tool.parameter) {
                        is CraftAgentParameter.Choice -> parameter.options.forEach { addOption(it.id, it.edits) }
                        is CraftAgentParameter.Amount -> parameter.levels.forEachIndexed { i, level ->
                            addOption(i.toString(), parameter.edits(level.value))
                        }
                        null -> addOption("apply", tool.edits)
                    }
                }
            }
            return WorkshopNativeMenu(true, target, (choices + liveEntries(toolbox)).distinctBy { it.id },
                toolbox.tools.map { it.id }.intersect(recipes),
                options = toolbox.tools.mapNotNull { tool ->
                    val param = tool.parameter as? CraftAgentParameter.Choice ?: return@mapNotNull null
                    tool.id to param.options.map { it.id }
                }.toMap())
        }
    }
}
