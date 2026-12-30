/** JVM side of scripts/audit-craft-coverage.py. No user media, model calls or native edits. */
import dev.hearth.core.automation.*
import dev.hearth.feature.craft.CraftAudioFadeCurve
import dev.hearth.feature.craft.CraftTool
import dev.hearth.feature.craft.CraftVideoTransitionEffect
import dev.hearth.feature.craft.craftPickerTools
import dev.hearth.feature.craft.craftVideoGalleryEffect
import dev.hearth.feature.craft.craftVideoEffectRanges
import dev.hearth.feature.craft.photoEditLayerCommands
import dev.hearth.feature.craft.photoLiveLayerCommand
import dev.hearth.feature.craft.photoLiveLayerSpec
import dev.hearth.feature.craft.videoAudioEffects
import dev.hearth.feature.craft.videoCommands
import java.io.File
import kotlinx.serialization.json.*

private const val SECOND = 254_016_000_000L

private fun timeline(count: Int = 1, directSound: Boolean = false, graphic: Boolean = false): CraftTimeline {
    val effect = if (graphic) "graphic_text" else "opacity"
    val stack = buildJsonArray {
        addJsonObject { put("effect", effect); put("enabled", true); put("masks", if (graphic) 0 else 1) }
    }
    val length = 8 * SECOND
    val clips = List(count) { i ->
        val sound = if (graphic) null else i + 10L
        CraftTimelineClip(
            i + 1L, "Clip $i", i * length, length, 1.0, false, setOf(effect), sound,
            speedSource = if (graphic) null else CraftSpeedSource(sound, 3 * length, length, canRipple = true),
            effectStack = stack, sourceType = if (graphic) "Graphic" else "Movie",
        )
    }
    return CraftTimeline(
        1uL, SECOND, SECOND / 30, clips, sequenceId = 1uL,
        selectedClipId = if (directSound) null else 1L,
        motion = if (directSound || graphic) null else
            CraftMotionTarget(1, 0, length, SECOND / 30, 100.0, 960.0, 540.0, 1920, 1080),
        audio = if (graphic) null else CraftAudioTarget(10, directSound, "A1", 0, length, 0.0, length, length),
        audioStack = if (graphic) null else JsonArray(emptyList()),
    )
}

/** Use an in-range value for one advertised control on cards that require settings. */
private fun settings(entry: JsonObject): JsonObject = buildJsonObject {
    if ("requires_settings" !in entry) return@buildJsonObject
    val (key, item) = entry.getValue("controls").jsonObject.entries.first()
    val field = item.jsonObject
    when (field.getValue("type").jsonPrimitive.content) {
        "array" -> {
            val items = field.getValue("items").jsonObject
            val value = 50.0.coerceIn(items.getValue("minimum").jsonPrimitive.double,
                items.getValue("maximum").jsonPrimitive.double)
            putJsonArray(key) { add(value); add(value) }
        }
        "boolean" -> put(key, true)
        "string" -> put(key, field.getValue("enum").jsonArray.first())
        "integer" -> put(key, kotlin.math.ceil(field.getValue("minimum").jsonPrimitive.double).toInt())
        "number" -> put(key, field.getValue("minimum"))
        else -> error("Unrecognized field $key")
    }
}

/** Resolve one card at a time using the actual menu and its normal validation. */
private fun examine(catalog: CraftCatalog, effects: String?): JsonObject = buildJsonObject {
    val photo = catalog.backend == CraftBackend.PHOTO
    val allowed = catalog.capabilities.filter { it.journal && it.previewable }.map { it.id }.toSet()
    val tools = sortedSetOf<String>()
    val choices = sortedMapOf<String, MutableSet<String>>()
    val looks = sortedMapOf<String, String>()
    fun exercise(target: String, box: CraftAgentToolbox, sequence: CraftTimeline? = null) {
        box.tools.forEach { tools += it.commandIds }
        val menu = if (sequence == null) WorkshopNativeMenu.photo(target, box)
            else WorkshopNativeMenu.video(target, box, sequence)
        val entries = menu.snapshot().getValue("choices").jsonArray
        check(entries.isNotEmpty()) { "No choices for $target" }
        for (entry in entries) {
            val obj = entry.jsonObject
            val choice = WorkshopNativeChoice(
                obj.getValue("id").jsonPrimitive.content,
                obj.getValue("label").jsonPrimitive.content,
                if ("requires_text" in obj) "Audit title" else null,
                settings(obj),
            )
            val card = WorkshopCard.Native("Audit", photo, target, listOf(choice))
            val edits = try {
                val steps = menu.steps(card)
                if (sequence == null) steps.flatMap { it.edits } else CraftVideoTools.commands(steps, sequence)
            } catch (error: Exception) {
                throw IllegalStateException("Cannot resolve $target choice ${choice.id}", error)
            }
            check(edits.isNotEmpty()) { "Empty choice ${choice.id}" }
            for (edit in edits) {
                check(edit.commandId in box.policy.allowedCommandIds) {
                    "Choice ${choice.id} outside toolbox policy: ${edit.commandId}"
                }
                choices.getOrPut(edit.commandId) { sortedSetOf() } += "$target/${choice.id}"
                if (edit.commandId in setOf("effects.apply", "sequence.applyVideoTransition", "sequence.applyAudioTransition"))
                    edit.parameters["effect"]?.jsonPrimitive?.contentOrNull?.let { looks[it] = "$target/${choice.id}" }
            }
        }
    }
    if (photo) {
        // Synthetic context exercises policy independently of whether an empty session can edit.
        val enabled = catalog.copy(capabilities = catalog.capabilities.map {
            it.copy(enabled = it.id in allowed, disabledReason = null)
        })
        val layer = CraftPhotoAgentContext(1920, 1080, "1", "1", "audit")
        val filter = buildJsonObject {
            put("command", "filter.blur.gaussianBlur")
            putJsonObject("params") { put("radius", 3) }
            put("visible", true)
        }
        val adjustment = buildJsonObject { put("kind", "exposure") }
        for ((target, state) in listOf(
            "pixel" to layer, "selection" to layer.copy(hasSelection = true, layerCount = 2, hasLayerMask = true),
            "type" to layer.copy(activeLayerKind = "Type"),
            "shape" to layer.copy(activeLayerKind = "Shape"),
            "filter" to layer.copy(activeLayerKind = "Filter", activeFilter = filter),
            "adjustment" to layer.copy(activeLayerKind = "Adjustment", activeAdjustment = adjustment),
            "smart" to layer.copy(activeLayerKind = "SmartObject", smartFilters = JsonArray(listOf(filter))),
        )) exercise(target, CraftPhotoTools.build(enabled, state, workshopFormats = true))
    } else {
        for ((target, state) in listOf(
            "single" to timeline(), "cut" to timeline(2),
            "audio" to timeline(directSound = true), "graphic" to timeline(graphic = true),
        )) exercise(target, checkNotNull(CraftVideoTools.toolbox(allowed, state, effects)), state)
    }
    val picker = catalog.capabilities.map {
        CraftTool(it.id, it.label, it.menu.firstOrNull().orEmpty(), it.menu.joinToString(" / "),
            it.parameters, it.enabled, it.disabledReason, it.previewable)
    }
    val native = picker.map { it.id }.toSet()
    val all = craftPickerTools(picker, null, "", emptySet(), false, includeDesktopUtility = true)
    check(all.map { it.id }.toSet() == native) { "All-tools picker dropped commands" }
    putJsonArray("mobile") {
        craftPickerTools(picker, null, "", emptySet(), false).forEach { add(it.id) }
    }
    if (photo) {
        for (tool in picker.filter { photoLiveLayerCommand(it.id) && it.id !in photoEditLayerCommands }) {
            val spec = checkNotNull(photoLiveLayerSpec(tool, picker, null)) { "Missing layer form ${tool.id}" }
            check(spec.command == tool.id && spec.initialPayload() == spec.initial)
        }
    } else {
        check(native.containsAll(videoCommands.keys)) { "Unknown video forms: ${videoCommands.keys - native}" }
        for (form in videoCommands.values) for (field in form.fields) {
            if (field.initial.isNotEmpty())
                check(field.parse(field.initial) != null) { "Invalid initial value ${form.id}.${field.key}" }
        }
    }
    val outside = (tools + choices.keys) - allowed - setOf("hearth.video.styledTitle")
    check(outside.isEmpty()) { "Unavailable native command(s) in menu: $outside" }
    putJsonArray("tools") { tools.intersect(native).forEach { add(it) } }
    putJsonObject("choices") {
        for ((command, ids) in choices) if (command in native) putJsonArray(command) { ids.forEach { add(it) } }
    }
    if (!photo) putJsonObject("effects") {
        val listed = Json.parseToJsonElement(requireNotNull(effects)).jsonArray
        val names = listed.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()
        check(names.containsAll(looks.keys)) { "Unregistered effects: ${looks.keys - names}" }
        val transitions = CraftVideoTransitionEffect.entries.map { it.nativeId }.toSet()
        val fades = CraftAudioFadeCurve.entries.map { it.nativeId }.toSet()
        val unknown = (transitions + fades + videoAudioEffects.keys) - names
        check(unknown.isEmpty()) { "Unknown picker effects: $unknown" }
        for (item in listed) {
            val info = item.jsonObject
            val id = info.getValue("id").jsonPrimitive.content
            val kind = info.getValue("kind").jsonPrimitive.content
            putJsonObject(id) {
                put("picker", when (kind) {
                    "Video" -> craftVideoGalleryEffect(id, kind)
                    "Audio" -> id in videoAudioEffects
                    "VideoTransition" -> id in transitions
                    "AudioTransition" -> id in fades
                    else -> error("Unknown effect kind $kind")
                })
                put("sliders", craftVideoEffectRanges(info).size)
                put("choice", looks[id] ?: "-")
            }
        }
    }
}

fun main(args: Array<String>) {
    val host = Json.parseToJsonElement(File(args.single()).readText()).jsonObject
    println(buildJsonObject {
        for (backend in listOf(CraftBackend.PHOTO, CraftBackend.VIDEO)) {
            val name = backend.name.lowercase()
            val section = host.getValue(name).jsonObject
            val catalog = CraftCatalog.read(
                backend, "audit", "project", "session", "1", "audit", section.getValue("commands").toString(),
            )
            put(name, examine(catalog, section["effects"]?.toString()))
        }
    })
}
