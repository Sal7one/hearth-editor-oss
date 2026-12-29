package dev.hearth.feature.craft

import kotlinx.serialization.json.*

private const val BRIGHTNESS_CONTRAST = "brightness_contrast"
private const val PROC_AMP = "proc_amp"
private const val GAUSSIAN_BLUR = "gaussian_blur"
private const val SHARPEN = "sharpen"
private const val BLACK_WHITE = "black_white"
private const val INVERT = "invert"
private const val VIGNETTE = "vignette"
private const val NOISE = "noise"
private const val LUMETRI = "lumetri"
private const val LEVELS = "levels"
private val GRADE_EFFECTS = setOf(BRIGHTNESS_CONTRAST, PROC_AMP, GAUSSIAN_BLUR, SHARPEN, BLACK_WHITE, INVERT, VIGNETTE, NOISE, LUMETRI, LEVELS)

/** The shipped FilmCraft appends effects after the full stack, including intrinsic effects. */
fun craftVideoEffectInsertionIndex(ids: List<String>): Int = ids.size

/** One Lumetri secondary correction. Changing the center retargets the same band. */
data class CraftVideoHsl(
    val hue: Int = 0,
    val radius: Int = 30,
    val shift: Int = 0,
    val saturation: Int = 100,
    val temperature: Int = 0,
    val tint: Int = 0,
) {
    val active: Boolean get() = shift != 0 || saturation != 100 || temperature != 0 || tint != 0
    val valid: Boolean get() = hue in 0..360 && radius in 1..180 && shift in -180..180 &&
        saturation in 0..200 && temperature in -100..100 && tint in -100..100
}

data class CraftVideoGradeContext(
    val revision: String,
    val clipId: String,
    val track: String,
    val start: Long,
    val duration: Long,
    val effectIds: List<String>,
    val fade: CraftVideoFadeContext? = null,
    val blendMode: Int? = null,
    val zoom: CraftVideoZoomContext? = null,
    val pan: CraftVideoPanContext? = null,
    val rotation: CraftVideoRotationContext? = null,
)
data class CraftVideoRotationContext(val source: CraftVideoSlipContext, val degrees: Float)
data class CraftVideoFadeContext(val source: CraftVideoSlipContext, val opacity: Float)
enum class CraftVideoFade { NONE, IN, OUT }
data class CraftVideoZoomContext(val source: CraftVideoSlipContext, val scale: Double)
data class CraftVideoPanContext(val source: CraftVideoSlipContext, val position: CraftVideoPosition)
enum class CraftVideoZoom { NONE, IN, OUT }
data class CraftVideoGradeDraft(
    val clipId: String,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 100,
    val blur: Int = 0,
    val sharpen: Int = 0,
    val blackAndWhite: Boolean = false,
    val invert: Int = 0,
    val vignette: Int = 0,
    val noise: Int = 0,
    val exposureTenths: Int = 0,
    val temperature: Int = 0,
    val tint: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val whites: Int = 0,
    val blacks: Int = 0,
    val vibrance: Int = 0,
    val inputBlack: Int = 0,
    val inputWhite: Int = 255,
    val levelGamma: Int = 100,
    val outputBlack: Int = 0,
    val outputWhite: Int = 255,
    val fade: CraftVideoFade = CraftVideoFade.NONE,
    val fadeIntervals: Int = 0,
    val blendMode: CraftVideoBlendMode? = null,
    val zoom: CraftVideoZoom = CraftVideoZoom.NONE,
    val zoomAmount: Int = 0,
    val panX: Int = 0,
    val panY: Int = 0,
    val look: Int = 0,
    val lookStrength: Int = 100,
    val fadedFilm: Int = 0,
    val hsl: CraftVideoHsl? = null,
    val keyframes: List<CraftVideoGradeKeyframe> = emptyList(),
    val reviewKey: Int = -1,
)
data class CraftVideoGradeEdit(val command: String, val parameters: JsonObject)

private fun JsonObject.gradeLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.gradeFlag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** Project one selected video clip and ordered effect IDs from a complete native snapshot. */
fun craftVideoGradeContext(sequence: JsonObject?, revision: String, slip: CraftVideoSlipContext? = null): CraftVideoGradeContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    val selected = (sequence["selection"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    val clipId = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val video = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    for (entry in audio) {
        val items = (entry as? JsonObject)?.get("items") as? JsonArray ?: return null
        for (item in items) {
            val id = (item as? JsonObject)?.gradeLong("clip")?.takeIf { it > 0 } ?: return null
            if (id == clipId) return null
        }
    }
    val matches = mutableListOf<CraftVideoGradeContext>()
    video.forEachIndexed { index, value ->
        val track = value as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (entry in items) {
            val item = entry as? JsonObject ?: return null
            if (item.gradeLong("clip") != clipId) continue
            if (track.gradeFlag("locked") != false || track.gradeFlag("enabled") != true || item.gradeFlag("enabled") != true) return null
            val start = item.gradeLong("start")?.takeIf { it >= 0 } ?: return null
            val duration = item.gradeLong("duration")?.takeIf { it > 0 } ?: return null
            if (start > Long.MAX_VALUE - duration) return null
            val effects = item["effects"] as? JsonArray ?: return null
            if (effects.size > 256) return null
            val ids = effects.map { effect ->
                val id = ((effect as? JsonObject)?.get("effect") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                if (id.isBlank() || id.length > 256) return null
                id
            }
            // Preserve every prior grade, including disabled or animated instances.
            if (effects.indices.any { ids[it] in GRADE_EFFECTS &&
                    (effects[it] as JsonObject).gradeFlag("enabled") == null }) return null
            val opacity = craftVideoOpacitySnapshot(effects)
            val opacityEffect = effects.mapNotNull { it as? JsonObject }.singleOrNull {
                (it["effect"] as? JsonPrimitive)?.takeIf { value -> value.isString }?.content == "opacity"
            }
            val maskCount = (opacityEffect?.get("masks") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            val source = slip?.takeIf {
                it.trim.revision == revision && it.trim.clipId == clipId.toString() &&
                    it.trim.track == "V${index + 1}" && it.trim.start == start && it.trim.duration == duration
            }
            val fade = if (source != null && opacity != null && !opacity.animated && opacity.value > 0f && maskCount == 0)
                CraftVideoFadeContext(source, opacity.value) else null
            val motionEffect = effects.mapNotNull { it as? JsonObject }.singleOrNull {
                (it["effect"] as? JsonPrimitive)?.takeIf { value -> value.isString }?.content == "motion"
            }
            val motionMasks = (motionEffect?.get("masks") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            val scale = craftVideoScaleSnapshot(effects)
            val scaleText = (((motionEffect?.get("params") as? JsonObject)?.get("scale") as? JsonObject)?.get("value") as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
            val exactScale = scaleText?.let { Regex("""^Float\((-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)\)$""").matchEntire(it) }
                ?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }
            val zoom = if (source != null &&
                scale != null && !scale.animated && scale.uniform && exactScale != null && exactScale in 51.0..9950.0 &&
                scale.percent == exactScale.toFloat() && motionMasks == 0)
                CraftVideoZoomContext(source, exactScale) else null
            val position = craftVideoPositionSnapshot(effects)
            val pan = if (source != null &&
                position != null && !position.animated && position.point.x in -999800.0..999800.0 &&
                position.point.y in -999800.0..999800.0 && motionMasks == 0) CraftVideoPanContext(source, position.point) else null
            val rotation = if (source != null && motionMasks == 0)
                craftVideoRotationSnapshot(effects)?.takeUnless { it.animated }?.let { CraftVideoRotationContext(source, it.degrees) }
            else null
            matches += CraftVideoGradeContext(revision, clipId.toString(), "V${index + 1}", start, duration, ids, fade,
                craftVideoBlendSnapshot(effects), zoom, pan, rotation)
        }
    }
    return matches.singleOrNull()
}

/** Build only the new effect instances needed for a non-neutral, grouped draft. */
fun craftVideoGradePlan(
    context: CraftVideoGradeContext?, revision: String, clips: List<CraftClip>, time: Long, draft: CraftVideoGradeDraft,
): List<CraftVideoGradeEdit>? {
    if (context == null || context.revision != revision || context.clipId != draft.clipId ||
        context.effectIds.size > 256 || draft.fadedFilm !in 0..100 ||
        draft.hsl?.let { !it.valid || !it.active } == true) return null
    val clip = clips.singleOrNull { it.selected && it.id == draft.clipId } ?: return null
    if (clips.count { it.selected } != 1 || clip.track != context.track || clip.start != context.start ||
        clip.duration != context.duration || clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        context.start < 0 || context.duration <= 0 || context.start > Long.MAX_VALUE - context.duration ||
        time !in context.start until context.start + context.duration) return null
    if (draft.brightness !in -100..100 || draft.contrast !in -100..100 || draft.saturation !in 0..200 ||
        draft.blur !in 0..100 || draft.sharpen !in 0..100 || draft.invert !in 0..100 || draft.vignette !in -100..100 || draft.noise !in 0..100 ||
        draft.exposureTenths !in -50..50 || draft.temperature !in -100..100 || draft.tint !in -100..100 || draft.highlights !in -100..100 || draft.shadows !in -100..100 ||
        draft.whites !in -100..100 || draft.blacks !in -100..100 || draft.vibrance !in -100..100 ||
        draft.inputBlack !in 0..254 || draft.inputWhite !in 1..255 || draft.inputBlack >= draft.inputWhite ||
        draft.levelGamma !in 10..300 || draft.outputBlack !in 0..255 || draft.outputWhite !in 0..255 ||
        draft.look !in 0..8 || draft.lookStrength !in 0..200 || draft.fadeIntervals !in 0..300 || draft.zoomAmount !in 0..50 ||
        draft.panX !in -200..200 || draft.panY !in -200..200 || draft == CraftVideoGradeDraft(draft.clipId)) return null
    if (!draft.validKeys(context, revision, clips, time)) return null
    val fadeTiming = if (draft.fade == CraftVideoFade.NONE) null else
        craftVideoFadeTiming(context, revision, clips, time, draft.fade, draft.fadeIntervals) ?: return null
    if (draft.blendMode != null && (context.blendMode == null || context.blendMode !in 0..26 || draft.blendMode.nativeIndex == context.blendMode)) return null
    if (draft.zoom != CraftVideoZoom.NONE && draft.zoomAmount > 0 && !craftVideoZoomValid(context, revision, clips, time)) return null
    if ((draft.panX != 0 || draft.panY != 0) && !craftVideoPanValid(context, revision, clips, time)) return null
    val clipId = draft.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    // A string selector addresses the first matching effect. For repeated grades use
    // the newly inserted index so an old instance is never inadvertently edited.
    val insertion = craftVideoEffectInsertionIndex(context.effectIds)
    val added = mutableMapOf<String, Int>()
    fun selector(effect: String): JsonPrimitive =
        if (effect in GRADE_EFFECTS && effect in context.effectIds) JsonPrimitive(added.getValue(effect))
        else JsonPrimitive(effect)
    fun addEffect(effect: String): CraftVideoGradeEdit {
        added[effect] = insertion + added.size
        return CraftVideoGradeEdit("effects.apply", buildJsonObject {
            put("clips", buildJsonArray { add(clipId) }); put("effect", effect)
        })
    }
    fun setParameter(effect: String, name: String, value: Int) = CraftVideoGradeEdit("effects.setParam", buildJsonObject {
        put("clip", clipId); put("effect", selector(effect)); put("param", name); put("value", value)
    })
    fun setDecimal(effect: String, name: String, value: Double) = CraftVideoGradeEdit("effects.setParam", buildJsonObject {
        put("clip", clipId); put("effect", selector(effect)); put("param", name); put("value", value)
    })
    fun opacityKeyframe(time: Long, value: Float) = CraftVideoGradeEdit("effects.setParam", buildJsonObject {
        put("clip", clipId); put("effect", "opacity"); put("param", "opacity")
        put("time", time); put("value", value); put("keyframe", true)
    })
    fun motionKeyframe(time: Long, param: String, value: Double) = CraftVideoGradeEdit("effects.setParam", buildJsonObject {
        put("clip", clipId); put("effect", "motion"); put("param", param)
        put("time", time); put("value", value); put("keyframe", true)
    })
    fun positionKeyframe(time: Long, x: Double, y: Double) = CraftVideoGradeEdit("effects.setParam", buildJsonObject {
        put("clip", clipId); put("effect", "motion"); put("param", "position")
        put("time", time); put("value", buildJsonArray { add(x); add(y) }); put("keyframe", true)
    })
    val plan = buildList {
        if (draft.fade != CraftVideoFade.NONE) {
            val fade = requireNotNull(context.fade)
            val timing = requireNotNull(fadeTiming)
            val firstValue = if (draft.fade == CraftVideoFade.IN) 0f else fade.opacity
            val lastValue = if (draft.fade == CraftVideoFade.OUT) 0f else fade.opacity
            add(opacityKeyframe(timing.first, firstValue))
            add(opacityKeyframe(timing.last, lastValue))
        }
        if (draft.blendMode != null) add(setParameter("opacity", "blend", draft.blendMode.nativeIndex))
        if (draft.zoom != CraftVideoZoom.NONE && draft.zoomAmount > 0) {
            val zoom = requireNotNull(context.zoom)
            val start = zoom.source.trim.start
            val last = start + zoom.source.trim.duration - zoom.source.trim.ticksPerFrame
            val endScale = zoom.scale + if (draft.zoom == CraftVideoZoom.IN) draft.zoomAmount else -draft.zoomAmount
            add(motionKeyframe(start, "scale", zoom.scale))
            add(motionKeyframe(last, "scale", endScale))
        }
        if (draft.panX != 0 || draft.panY != 0) {
            val pan = requireNotNull(context.pan)
            val start = pan.source.trim.start
            val last = start + pan.source.trim.duration - pan.source.trim.ticksPerFrame
            add(positionKeyframe(start, pan.position.x, pan.position.y))
            add(positionKeyframe(last, pan.position.x + draft.panX, pan.position.y + draft.panY))
        }
        if (draft.keyframes.isNotEmpty()) {
            val trim = requireNotNull(context.keyframeSource).trim
            val scale = context.zoom?.scale?.takeIf { draft.keyframes.any { key -> key.zoom != 0 } }
            val point = context.pan?.position?.takeIf { draft.keyframes.any { key -> key.x != 0 || key.y != 0 } }
            val rotation = context.rotation?.degrees?.takeIf { draft.keyframes.any { key -> key.rotation != 0 } }
            val opacity = context.fade?.opacity?.takeIf { draft.keyframes.any { key -> key.opacity != 100 } }
            for (key in draft.keyframes) {
                val tick = trim.start + key.frame * trim.ticksPerFrame
                if (scale != null) add(motionKeyframe(tick, "scale", scale + key.zoom))
                if (point != null) add(positionKeyframe(tick, point.x + key.x, point.y + key.y))
                if (rotation != null) add(motionKeyframe(tick, "rotation", rotation.toDouble() + key.rotation))
                if (opacity != null) add(opacityKeyframe(tick, opacity * (key.opacity / 100f)))
            }
        }
        if (draft.brightness != 0 || draft.contrast != 0) {
            add(addEffect(BRIGHTNESS_CONTRAST))
            add(setParameter(BRIGHTNESS_CONTRAST, "brightness", draft.brightness))
            add(setParameter(BRIGHTNESS_CONTRAST, "contrast", draft.contrast))
        }
        if (draft.saturation != 100) {
            add(addEffect(PROC_AMP))
            add(setParameter(PROC_AMP, "saturation", draft.saturation))
        }
        if (draft.blur != 0) {
            add(addEffect(GAUSSIAN_BLUR))
            add(setParameter(GAUSSIAN_BLUR, "blurriness", draft.blur))
        }
        if (draft.sharpen != 0) {
            add(addEffect(SHARPEN))
            add(setParameter(SHARPEN, "amount", draft.sharpen))
        }
        if (draft.blackAndWhite) add(addEffect(BLACK_WHITE))
        if (draft.invert != 0) {
            add(addEffect(INVERT))
            // FilmCraft's blend is the *original* amount, so 100 means no inversion.
            add(setParameter(INVERT, "blend", 100 - draft.invert))
        }
        if (draft.vignette != 0) {
            add(addEffect(VIGNETTE))
            // Native default is -50; the explicit amount makes Hearth's draft start neutral.
            add(setParameter(VIGNETTE, "amount", draft.vignette))
        }
        if (draft.noise != 0) {
            add(addEffect(NOISE))
            add(setParameter(NOISE, "amount", draft.noise))
        }
        if (draft.inputBlack != 0 || draft.inputWhite != 255 || draft.levelGamma != 100 || draft.outputBlack != 0 || draft.outputWhite != 255) {
            add(addEffect(LEVELS))
            if (draft.inputBlack != 0) add(setParameter(LEVELS, "in_black", draft.inputBlack))
            if (draft.inputWhite != 255) add(setParameter(LEVELS, "in_white", draft.inputWhite))
            if (draft.levelGamma != 100) add(setParameter(LEVELS, "gamma", draft.levelGamma))
            if (draft.outputBlack != 0) add(setParameter(LEVELS, "out_black", draft.outputBlack))
            if (draft.outputWhite != 255) add(setParameter(LEVELS, "out_white", draft.outputWhite))
        }
        if (draft.exposureTenths != 0 || draft.temperature != 0 || draft.tint != 0 || draft.highlights != 0 || draft.shadows != 0 ||
            draft.whites != 0 || draft.blacks != 0 || draft.vibrance != 0 || draft.fadedFilm != 0 || draft.hsl != null ||
            (draft.look != 0 && draft.lookStrength != 0)) {
            add(addEffect(LUMETRI))
            if (draft.exposureTenths != 0) add(setDecimal(LUMETRI, "exposure", draft.exposureTenths / 10.0))
            if (draft.temperature != 0) add(setParameter(LUMETRI, "temperature", draft.temperature))
            if (draft.tint != 0) add(setParameter(LUMETRI, "tint", draft.tint))
            if (draft.highlights != 0) add(setParameter(LUMETRI, "highlights", draft.highlights))
            if (draft.shadows != 0) add(setParameter(LUMETRI, "shadows", draft.shadows))
            if (draft.whites != 0) add(setParameter(LUMETRI, "whites", draft.whites))
            if (draft.blacks != 0) add(setParameter(LUMETRI, "blacks", draft.blacks))
            if (draft.vibrance != 0) add(setParameter(LUMETRI, "vibrance", draft.vibrance))
            if (draft.fadedFilm != 0) add(setParameter(LUMETRI, "faded_film", draft.fadedFilm))
            draft.hsl?.let { band ->
                add(CraftVideoGradeEdit("effects.setParam", buildJsonObject {
                    put("clip", clipId); put("effect", selector(LUMETRI)); put("param", "hsl_on"); put("value", true)
                }))
                add(setParameter(LUMETRI, "hsl_hue", band.hue))
                add(setParameter(LUMETRI, "hsl_hue_range", band.radius))
                if (band.shift != 0) add(setParameter(LUMETRI, "hsl_hue_shift", band.shift))
                if (band.saturation != 100) add(setParameter(LUMETRI, "hsl_sat", band.saturation))
                if (band.temperature != 0) add(setParameter(LUMETRI, "hsl_temp", band.temperature))
                if (band.tint != 0) add(setParameter(LUMETRI, "hsl_tint", band.tint))
            }
            if (draft.look != 0 && draft.lookStrength != 0) {
                add(setParameter(LUMETRI, "look", draft.look))
                add(setParameter(LUMETRI, "look_intensity", draft.lookStrength))
            }
        }
    }
    return plan.takeIf { context.effectIds.size + added.size <= 256 }
}
