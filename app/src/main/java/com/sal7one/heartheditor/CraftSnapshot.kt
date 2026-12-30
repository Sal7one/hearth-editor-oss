package com.sal7one.heartheditor

import dev.hearth.feature.craft.*
import kotlinx.serialization.json.*
import java.security.MessageDigest

internal fun craftInspectionDigest(raw: String): String =
    MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun CraftWorkspaceState.withSnapshot(raw: String): CraftWorkspaceState {
    val view = Json.parseToJsonElement(raw).jsonObject
    fun JsonObject.number(key: String) = get(key)?.jsonPrimitive?.longOrNull ?: 0L
    fun JsonObject.flag(key: String) = get(key)?.jsonPrimitive?.booleanOrNull ?: false
    fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
    val layers = mutableListOf<CraftLayer>()
    fun walk(items: JsonArray?, depth: Int = 0) {
        items?.forEach { element ->
            val layer = element.jsonObject
            val id = layer["id"]?.jsonPrimitive?.content.orEmpty()
            val hasFx = (layer["effects"] as? JsonObject)?.let { fx ->
                (fx["items"] as? JsonArray)?.isNotEmpty() == true
            } == true || (layer["effects"] as? JsonArray)?.isNotEmpty() == true
            val opacityVal = (layer["opacity"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 1.0
            val visibleVal = (layer["visible"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: true
            val positionLocked = layer.flag("hearthPositionLocked")
            val layerName = layer.text("name")
            val isBackgroundLayer = layer.flag("background") ||
                (layerName.equals("Background", ignoreCase = true) && positionLocked)
            val isLocked = layer.flag("hearthAllLocked") || isBackgroundLayer
            val expandedVal = (layer["expanded"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: true
            val filter = layer["filterLayer"] as? JsonObject
            val adjustment = (layer["adjustment"] as? JsonObject)?.takeUnless { it.flag("unsupported") }
            layers +=
                CraftLayer(
                    id = id,
                    name = layerName,
                    type = layer.text("kind").ifBlank { layer.text("type") },
                    depth = depth,
                    selected = layer.flag("selected") || id == view["activeLayer"]?.jsonPrimitive?.content,
                    visible = visibleVal,
                    opacity = opacityVal,
                    blend = layer.text("blend").ifBlank { "Normal" },
                    hasMask = layer.flag("hasMask") || layer.flag("hasVectorMask"),
                    clipped = layer.flag("clipped"),
                    hasEffects = hasFx,
                    locked = isLocked,
                    positionLocked = positionLocked,
                    isBackground = isBackgroundLayer,
                    labelColor = layer.text("labelColor").ifBlank { "none" },
                    expanded = expandedVal,
                    active = id == view["activeLayer"]?.jsonPrimitive?.content,
                    filterId = filter?.text("command")?.ifBlank { null },
                    filterParams = (filter?.get("params") as? JsonObject)?.toString(),
                    adjustmentId = adjustment?.text("kind")?.ifBlank { null },
                    adjustmentParams = (adjustment?.get("params") as? JsonObject)?.toString(),
                )
            walk(layer["children"] as? JsonArray, depth + 1)
        }
    }
    walk(view["layers"] as? JsonArray)
    val sequence = view["sequence"] as? JsonObject
    val selected =
        (sequence?.get("selection") as? JsonArray)
            ?.map { it.jsonPrimitive.content }
            .orEmpty()
            .toSet()
    val clips = mutableListOf<CraftClip>()
    sequence?.let { seq ->
        listOf("video" to "V", "audio" to "A").forEach { (key, prefix) ->
            (seq[key] as? JsonArray)?.forEachIndexed { i, element ->
                val track = element.jsonObject
                (track["items"] as? JsonArray)?.forEach { item ->
                    val clip = item.jsonObject
                    val id = clip.getValue("clip").jsonPrimitive.content
                    clips +=
                        CraftClip(
                            id,
                            clip.text("name"),
                            "$prefix${i+1}",
                            clip.number("start"),
                            clip.number("duration"),
                            id in selected,
                            (clip["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull,
                            (clip["reverse"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
                            craftVideoOpacitySnapshot(clip["effects"] as? JsonArray),
                            craftVideoRotationSnapshot(clip["effects"] as? JsonArray),
                            craftVideoScaleSnapshot(clip["effects"] as? JsonArray),
                            craftVideoPositionSnapshot(clip["effects"] as? JsonArray),
                            (clip["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
                            (track["locked"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
                            (track["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
                            craftVideoFlipSnapshot(clip["effects"] as? JsonArray),
                            if (prefix == "A" && id in selected) craftClipGainSnapshot(seq, id) else null,
                            linkId = (clip["link"] as? JsonPrimitive)?.longOrNull,
                        )
                }
            }
        }
    }
    val size = if (photo) view else sequence?.get("settings") as? JsonObject ?: view
    return copy(
        width = size.number("width").toInt(),
        height = size.number("height").toInt(),
        revision = view.number("revision").toString(),
        timelineStrips = if (!photo && activeVideoSequenceId == sequence?.get("id")?.jsonPrimitive?.contentOrNull &&
            revision == view.number("revision").toString()) timelineStrips else emptyMap(),
        canUndo = view.flag("canUndo"),
        canRedo = view.flag("canRedo"),
        layers = layers,
        photoLayerTarget = if (photo) photoCraftLayerTarget(view) else null,
        videoEffectStackContext = if (!photo) craftVideoEffectStackContext(sequence, view.number("revision").toString()) else null,
        clipToggleContext = if (!photo) craftClipToggleContext(sequence, view.number("revision").toString()) else null,
        clipFitContext = if (!photo) craftClipFitContext(sequence, view.number("revision").toString()) else null,
        clipRenameContext = if (!photo) craftClipRenameContext(sequence, view.number("revision").toString()) else null,
        clipUnlinkContext = if (!photo) craftClipUnlinkContext(sequence, view.number("revision").toString()) else null,
        audioTrackMuteContext = if (!photo) craftAudioTrackMuteContext(sequence, view.number("revision").toString()) else null,
        audioTrackSoloContext = if (!photo) craftAudioTrackSoloContext(sequence, view.number("revision").toString()) else null,
        audioFadeContext = if (!photo) craftAudioFadeContext(sequence, view.number("revision").toString()) else null,
        photoLayerBlendTarget = if (photo) photoCraftLayerBlendTarget(view) else null,
        photoLayerTranslateContext = if (photo) photoCraftLayerTranslateContext(view) else null,
        photoLayerMaskContext = if (photo) photoCraftLayerMaskContext(view) else null,
        photoMaskPropertiesContext = if (photo) photoCraftMaskPropertiesContext(view) else null,
        photoSelectionBounds = if (photo) photoCraftCommittedSelectionBounds(view) else null,
        photoSelectionContext = if (photo) photoCraftSelectionContext(view) else null,
        photoInspectionDigest = if (photo) craftInspectionDigest(raw) else null,
        clips = clips,
        duration = sequence?.number("duration") ?: 0,
        time = sequence?.number("playhead") ?: 0,
        videoTransitionContext = if (photo) null else craftVideoTransitionContext(sequence, view.number("revision").toString()),
        transitionRemovalContext = if (photo) null else craftTransitionRemovalContext(sequence, view.number("revision").toString()),
        videoTrimContext = if (photo) null else craftVideoTrimContext(sequence, view.number("revision").toString(), allowAudioPair = true),
        videoSlipContext = if (photo) null else craftVideoSlipContext(view, view.number("revision").toString()),
        videoRollContext = if (photo) null else craftVideoRollContext(view, view.number("revision").toString(), clips),
        videoMoveContext = if (photo) null else craftVideoMoveContext(sequence, view.number("revision").toString()),
        videoSpeedImpact = if (photo) null else selected.singleOrNull()?.let { craftVideoSpeedImpactSnapshot(raw, it) },
        videoCropContext = if (photo) null else craftVideoCropContext(sequence, view.number("revision").toString()),
        videoGradeContext = if (photo) null else craftVideoGradeContext(sequence, view.number("revision").toString(), craftVideoAnimationSource(view, view.number("revision").toString())),
        activeVideoSequenceId = if (photo) null else sequence?.get("id")?.jsonPrimitive?.contentOrNull,
        videoTitleContext = if (photo) null else craftVideoTitleContext(sequence, view.number("revision").toString()),
        timelineSeekReady = true,
        sampleRate =
            if (photo) 48000 else size.number("sample_rate").toInt().takeIf { it > 0 } ?: 48000,
    )
}
