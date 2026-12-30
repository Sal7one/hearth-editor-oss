package dev.hearth.feature.craft

import kotlinx.serialization.json.*

private const val TICKS_PER_SECOND = 254_016_000_000L
const val CRAFT_VIDEO_TRANSITION_COMMAND = "sequence.applyVideoTransition"

enum class CraftVideoTransitionFamily { DISSOLVE, WIPE, SLIDE, ANIMATION, GRUNGE, IMMERSIVE, LIGHTS, SMART, TEXT, TRANSFORMERS, LEGACY, OBSOLETE }

/** FilmCraft 0.21.1 project::vtransition. Only entries declaring DIR_OPTS accept a direction. */
enum class CraftVideoTransitionEffect(
    val nativeId: String,
    val displayName: String,
    val family: CraftVideoTransitionFamily,
    val supportsDirection: Boolean = false,
) {
    CROSS_DISSOLVE("cross_dissolve", "Cross Dissolve", CraftVideoTransitionFamily.DISSOLVE),
    DIP_TO_BLACK("dip_to_black", "Dip to Black", CraftVideoTransitionFamily.DISSOLVE),
    DIP_TO_WHITE("dip_to_white", "Dip to White", CraftVideoTransitionFamily.DISSOLVE),
    DIP_TO_COLOR("dip_to_color", "Dip to Color", CraftVideoTransitionFamily.DISSOLVE),
    FILM_DISSOLVE("film_dissolve", "Film Dissolve", CraftVideoTransitionFamily.DISSOLVE),
    ADDITIVE_DISSOLVE("additive_dissolve", "Additive Dissolve", CraftVideoTransitionFamily.DISSOLVE),
    BLUR_DISSOLVE("blur_dissolve", "Blur Dissolve", CraftVideoTransitionFamily.DISSOLVE),
    BURN_ALPHA("burn_alpha", "Burn Alpha", CraftVideoTransitionFamily.DISSOLVE),
    LUMA_FADE("luma_fade", "Luma Fade", CraftVideoTransitionFamily.DISSOLVE),
    MORPH_CUT("morph_cut", "Morph Cut", CraftVideoTransitionFamily.DISSOLVE),
    MOSAIC_TRANSITION("mosaic_transition", "Mosaic", CraftVideoTransitionFamily.DISSOLVE),
    LINEAR_WIPE("linear_wipe", "Linear Wipe", CraftVideoTransitionFamily.WIPE),
    SOFT_WIPE("soft_wipe", "Soft Wipe", CraftVideoTransitionFamily.WIPE),
    CLOCK_WIPE("clock_wipe", "Clock Wipe", CraftVideoTransitionFamily.WIPE),
    RADIAL_WIPE("radial_wipe", "Radial Wipe", CraftVideoTransitionFamily.WIPE),
    IRIS_ROUND("iris_round", "Iris Round", CraftVideoTransitionFamily.WIPE),
    IRIS_BOX("iris_box", "Iris Box", CraftVideoTransitionFamily.WIPE),
    IRIS_DIAMOND("iris_diamond", "Iris Diamond", CraftVideoTransitionFamily.WIPE),
    NEON_WIPE("neon_wipe", "Neon Wipe", CraftVideoTransitionFamily.WIPE),
    PANEL_WIPE("panel_wipe", "Panel Wipe", CraftVideoTransitionFamily.WIPE, true),
    PLATEAU_WIPE("plateau_wipe", "Plateau Wipe", CraftVideoTransitionFamily.WIPE),
    STAR_WIPE("star_wipe", "Star Wipe", CraftVideoTransitionFamily.WIPE),
    STRETCH_WIPE("stretch_wipe", "Stretch Wipe", CraftVideoTransitionFamily.WIPE, true),
    IRIS_CROSS("iris_cross", "Iris Cross", CraftVideoTransitionFamily.WIPE),
    PUSH("push", "Push", CraftVideoTransitionFamily.SLIDE, true),
    SLIDE("slide", "Slide", CraftVideoTransitionFamily.SLIDE, true),
    ROLL_3D("roll_3d", "3D Roll", CraftVideoTransitionFamily.SLIDE, true),
    FILM_ROLL("film_roll", "Film Roll", CraftVideoTransitionFamily.SLIDE, true),
    ROLL("roll", "Roll", CraftVideoTransitionFamily.SLIDE, true),
    SPLIT("split", "Split", CraftVideoTransitionFamily.SLIDE),
    STRETCH("stretch", "Stretch", CraftVideoTransitionFamily.SLIDE, true),
    WHIP("whip", "Whip", CraftVideoTransitionFamily.SLIDE, true),
    BLOCK_MOTION("block_motion", "Block Motion", CraftVideoTransitionFamily.ANIMATION, true),
    FLIP_MOTION("flip_motion", "Flip Motion", CraftVideoTransitionFamily.ANIMATION, true),
    FOLD_MOTION("fold_motion", "Fold Motion", CraftVideoTransitionFamily.ANIMATION, true),
    POP_MOTION("pop_motion", "Pop Motion", CraftVideoTransitionFamily.ANIMATION),
    PULL_MOTION("pull_motion", "Pull Motion", CraftVideoTransitionFamily.ANIMATION, true),
    SPIN_MOTION("spin_motion", "Spin Motion", CraftVideoTransitionFamily.ANIMATION),
    SPRING_MOTION("spring_motion", "Spring Motion", CraftVideoTransitionFamily.ANIMATION, true),
    TRAVEL_MOTION("travel_motion", "Travel Motion", CraftVideoTransitionFamily.ANIMATION, true),
    CHAOS("chaos", "Chaos", CraftVideoTransitionFamily.GRUNGE),
    EARTHQUAKE("earthquake", "Earthquake", CraftVideoTransitionFamily.GRUNGE),
    FLICKER("flicker", "Flicker", CraftVideoTransitionFamily.GRUNGE),
    GLASS("glass", "Glass", CraftVideoTransitionFamily.GRUNGE),
    GLITCH("glitch", "Glitch", CraftVideoTransitionFamily.GRUNGE),
    GRUNGE("grunge", "Grunge", CraftVideoTransitionFamily.GRUNGE),
    KALEIDOSCOPE("kaleidoscope", "Kaleidoscope", CraftVideoTransitionFamily.GRUNGE),
    LIQUID_DISTORTION("liquid_distortion", "Liquid Distortion", CraftVideoTransitionFamily.GRUNGE),
    TV_POWER("tv_power", "TV Power", CraftVideoTransitionFamily.GRUNGE),
    VHS_DAMAGE("vhs_damage", "VHS Damage", CraftVideoTransitionFamily.GRUNGE),
    VR_CHROMA_LEAKS("vr_chroma_leaks", "VR Chroma Leaks", CraftVideoTransitionFamily.IMMERSIVE),
    VR_GRADIENT_WIPE("vr_gradient_wipe", "VR Gradient Wipe", CraftVideoTransitionFamily.IMMERSIVE),
    VR_IRIS_WIPE("vr_iris_wipe", "VR Iris Wipe", CraftVideoTransitionFamily.IMMERSIVE),
    VR_LIGHT_LEAKS("vr_light_leaks", "VR Light Leaks", CraftVideoTransitionFamily.IMMERSIVE),
    VR_LIGHT_RAYS("vr_light_rays", "VR Light Rays", CraftVideoTransitionFamily.IMMERSIVE),
    VR_MOBIUS_ZOOM("vr_mobius_zoom", "VR Mobius Zoom", CraftVideoTransitionFamily.IMMERSIVE),
    VR_RANDOM_BLOCKS("vr_random_blocks", "VR Random Blocks", CraftVideoTransitionFamily.IMMERSIVE),
    VR_SPHERICAL_BLUR("vr_spherical_blur", "VR Spherical Blur", CraftVideoTransitionFamily.IMMERSIVE),
    BURN_CHROMA("burn_chroma", "Burn Chroma", CraftVideoTransitionFamily.LIGHTS),
    CHROMA_LEAK("chroma_leak", "Chroma Leak", CraftVideoTransitionFamily.LIGHTS),
    CROSS_ZOOM("cross_zoom", "Cross Zoom", CraftVideoTransitionFamily.LIGHTS),
    DIRECTIONAL_BLUR_TRANSITION("directional_blur_transition", "Directional Blur", CraftVideoTransitionFamily.LIGHTS),
    FLARE("flare", "Flare", CraftVideoTransitionFamily.LIGHTS),
    FLASH("flash", "Flash", CraftVideoTransitionFamily.LIGHTS),
    GLOW("glow", "Glow", CraftVideoTransitionFamily.LIGHTS),
    LENS_BLUR("lens_blur", "Lens Blur", CraftVideoTransitionFamily.LIGHTS),
    LIGHT_LEAK("light_leak", "Light Leak", CraftVideoTransitionFamily.LIGHTS),
    LIGHT_SWEEP("light_sweep", "Light Sweep", CraftVideoTransitionFamily.LIGHTS),
    PHOSPHOR("phosphor", "Phosphor", CraftVideoTransitionFamily.LIGHTS),
    RADIAL_BLUR("radial_blur", "Radial Blur", CraftVideoTransitionFamily.LIGHTS),
    RAY("ray", "Ray", CraftVideoTransitionFamily.LIGHTS),
    SOLARIZE("solarize", "Solarize", CraftVideoTransitionFamily.LIGHTS),
    STRIPE("stripe", "Stripe", CraftVideoTransitionFamily.LIGHTS),
    ZOOM_BLUR("zoom_blur", "Zoom Blur", CraftVideoTransitionFamily.LIGHTS),
    MOTION_CAMERA("motion_camera", "Motion Camera", CraftVideoTransitionFamily.SMART),
    MOTION_TWEEN("motion_tween", "Motion Tween", CraftVideoTransitionFamily.SMART),
    SHAPE_DISSOLVE("shape_dissolve", "Shape Dissolve", CraftVideoTransitionFamily.SMART),
    SHAPE_FLOW("shape_flow", "Shape Flow", CraftVideoTransitionFamily.SMART, true),
    TEXT_ANIMATOR("text_animator", "Text Animator", CraftVideoTransitionFamily.TEXT),
    TYPEWRITER("typewriter", "Typewriter", CraftVideoTransitionFamily.TEXT),
    SPIN_3D("spin_3d", "3D Spin", CraftVideoTransitionFamily.TRANSFORMERS, true),
    SPINBACK_3D("spinback_3d", "3D Spinback", CraftVideoTransitionFamily.TRANSFORMERS, true),
    FRAME("frame", "Frame", CraftVideoTransitionFamily.TRANSFORMERS),
    LOUVER("louver", "Louver", CraftVideoTransitionFamily.TRANSFORMERS),
    MIRROR_TRANSITION("mirror_transition", "Mirror", CraftVideoTransitionFamily.TRANSFORMERS, true),
    PAGE_PEEL("page_peel", "Page Peel", CraftVideoTransitionFamily.TRANSFORMERS),
    SLICE("slice", "Slice", CraftVideoTransitionFamily.TRANSFORMERS),
    WAVE("wave", "Wave", CraftVideoTransitionFamily.TRANSFORMERS, true),
    ADDITIVE_DISSOLVE_LEGACY("additive_dissolve_legacy", "Additive Dissolve (Legacy)", CraftVideoTransitionFamily.LEGACY),
    BARN_DOORS("barn_doors", "Barn Doors", CraftVideoTransitionFamily.LEGACY),
    CENTER_SPLIT("center_split", "Center Split", CraftVideoTransitionFamily.LEGACY),
    CLOCK_WIPE_LEGACY("clock_wipe_legacy", "Clock Wipe (Legacy)", CraftVideoTransitionFamily.LEGACY),
    CROSS_DISSOLVE_LEGACY("cross_dissolve_legacy", "Cross Dissolve (Legacy)", CraftVideoTransitionFamily.LEGACY),
    CROSS_ZOOM_LEGACY("cross_zoom_legacy", "Cross Zoom (Legacy)", CraftVideoTransitionFamily.LEGACY),
    DIP_TO_BLACK_LEGACY("dip_to_black_legacy", "Dip to Black (Legacy)", CraftVideoTransitionFamily.LEGACY),
    DIP_TO_WHITE_LEGACY("dip_to_white_legacy", "Dip to White (Legacy)", CraftVideoTransitionFamily.LEGACY),
    FILM_DISSOLVE_LEGACY("film_dissolve_legacy", "Film Dissolve (Legacy)", CraftVideoTransitionFamily.LEGACY),
    INSET("inset", "Inset", CraftVideoTransitionFamily.LEGACY),
    NON_ADDITIVE_DISSOLVE("non_additive_dissolve", "Non-Additive Dissolve", CraftVideoTransitionFamily.LEGACY),
    PUSH_LEGACY("push_legacy", "Push (Legacy)", CraftVideoTransitionFamily.LEGACY, true),
    RADIAL_WIPE_LEGACY("radial_wipe_legacy", "Radial Wipe (Legacy)", CraftVideoTransitionFamily.LEGACY),
    SLIDE_LEGACY("slide_legacy", "Slide (Legacy)", CraftVideoTransitionFamily.LEGACY, true),
    SPLIT_LEGACY("split_legacy", "Split (Legacy)", CraftVideoTransitionFamily.LEGACY),
    WHIP_LEGACY("whip_legacy", "Whip (Legacy)", CraftVideoTransitionFamily.LEGACY, true),
    WIPE("wipe", "Wipe", CraftVideoTransitionFamily.LEGACY, true),
    BAND_SLIDE("band_slide", "Band Slide", CraftVideoTransitionFamily.OBSOLETE),
    CHECKER_WIPE("checker_wipe", "Checker Wipe", CraftVideoTransitionFamily.OBSOLETE),
    CUBE_SPIN("cube_spin", "Cube Spin", CraftVideoTransitionFamily.OBSOLETE),
    FLIP_OVER("flip_over", "Flip Over", CraftVideoTransitionFamily.OBSOLETE),
    GRADIENT_WIPE("gradient_wipe", "Gradient Wipe", CraftVideoTransitionFamily.OBSOLETE),
    PAGE_TURN("page_turn", "Page Turn", CraftVideoTransitionFamily.OBSOLETE),
    VENETIAN_BLINDS("venetian_blinds", "Venetian Blinds", CraftVideoTransitionFamily.OBSOLETE),
}

enum class CraftVideoTransitionEdge(val nativeId: String) { IN("in"), OUT("out") }

enum class CraftVideoTransitionColor(val hex: String) {
    RED("#D93333"), AMBER("#FFB02E"), BLUE("#3A86FF"), PURPLE("#A855F7"),
}

data class CraftVideoTransitionRecord(val start: Long, val duration: Long)
data class CraftVideoTransitionContext(
    val revision: String,
    val ticksPerFrame: Long,
    val tracks: Map<String, List<CraftVideoTransitionRecord>>,
)
data class CraftVideoTransitionPlan(
    val clipId: String,
    /** Null when FilmCraft fades a single edge against the layer below. */
    val neighborId: String?,
    val edge: CraftVideoTransitionEdge,
    val frames: Int,
    val cut: Long,
)
data class CraftVideoTransitionDraft(
    val clipId: String,
    val edge: CraftVideoTransitionEdge,
    val effect: CraftVideoTransitionEffect,
    val frames: Int,
    val color: CraftVideoTransitionColor? = null,
    val reverse: Boolean = false,
    /** FilmCraft's incoming side, in DIR_OPTS order. Absence preserves the native default. */
    val direction: Int? = null,
    val wipe: CraftVideoTransitionWipe? = null,
)

data class CraftVideoTransitionWipe(val angle: Int, val feather: Int)

internal val CraftVideoTransitionEffect.wipeDefaults: CraftVideoTransitionWipe?
    get() = when (this) {
        CraftVideoTransitionEffect.LINEAR_WIPE -> CraftVideoTransitionWipe(90, 0)
        CraftVideoTransitionEffect.SOFT_WIPE -> CraftVideoTransitionWipe(90, 300)
        else -> null
    }

internal val CraftVideoTransitionEffect.reversible: Boolean
    get() = family != CraftVideoTransitionFamily.DISSOLVE

/** Keep reviewed settings on timing edits. Never carry fields into a different native schema. */
internal fun CraftVideoTransitionDraft.withEffect(
    next: CraftVideoTransitionEffect,
    dipColor: CraftVideoTransitionColor,
): CraftVideoTransitionDraft = copy(
    effect = next,
    color = dipColor.takeIf { next == CraftVideoTransitionEffect.DIP_TO_COLOR },
    reverse = reverse && next.reversible,
    direction = direction.takeIf { next.supportsDirection },
    wipe = wipe.takeIf { next == effect },
)

private fun JsonObject.strictLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/** Inspect exactly FilmCraft's sequence snapshot; unknown rates or track lists fail closed. */
fun craftVideoTransitionContext(sequence: JsonObject?, revision: String): CraftVideoTransitionContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    val settings = sequence["settings"] as? JsonObject ?: return null
    val rate = settings["frame_rate"] as? JsonObject ?: return null
    val num = rate.strictLong("num")?.takeIf { it in 1L..2_400_000L } ?: return null
    val den = rate.strictLong("den")?.takeIf { it in 1L..10_000L } ?: return null
    if (num < den || num > 240 * den) return null
    val numerator = TICKS_PER_SECOND * den
    // For exotic rates with fractional tick boundaries, defer to a native planning adapter.
    if (numerator % num != 0L) return null
    val frame = numerator / num
    val video = sequence["video"] as? JsonArray ?: return null
    val tracks = linkedMapOf<String, List<CraftVideoTransitionRecord>>()
    video.forEachIndexed { index, element ->
        val track = element as? JsonObject ?: return null
        val transitions = track["transitions"] as? JsonArray ?: return null
        val records = transitions.map { item ->
            val transition = item as? JsonObject ?: return null
            val start = transition.strictLong("start")?.takeIf { it >= 0 } ?: return null
            val duration = transition.strictLong("duration")?.takeIf { it > 0 } ?: return null
            if (start > Long.MAX_VALUE - duration) return null
            CraftVideoTransitionRecord(start, duration)
        }
        tracks["V${index + 1}"] = records
    }
    return CraftVideoTransitionContext(revision, frame, tracks)
}

private fun clipEnd(clip: CraftClip): Long? =
    if (clip.start < 0 || clip.duration <= 0 || clip.start > Long.MAX_VALUE - clip.duration) null
    else clip.start + clip.duration

/** Match FilmCraft's explicit clip + edge lookup. An open edge never borrows another clip across a gap. */
fun craftVideoTransitionPlan(
    context: CraftVideoTransitionContext?,
    revision: String,
    clips: List<CraftClip>,
    selectedId: String,
    edge: CraftVideoTransitionEdge,
    frames: Int,
): CraftVideoTransitionPlan? {
    if (context == null || context.revision != revision || context.ticksPerFrame <= 0 || frames !in 2..120) return null
    val selected = clips.singleOrNull { it.selected && it.id == selectedId } ?: return null
    if (clips.count { it.selected } != 1 || selected.id.toLongOrNull()?.let { it > 0 } != true ||
        !selected.track.startsWith("V") || selected.enabled != true ||
        selected.trackLocked != false || selected.trackEnabled != true) return null
    // FilmCraft chooses neighbors from track.items order. Refuse inconsistent snapshots rather
    // than sorting into a different adjacency than the engine will use.
    val track = clips.filter { it.track == selected.track }
    if (track.any { clipEnd(it) == null } || track.map { it.id }.toSet().size != track.size) return null
    if (track.zipWithNext().any { (a, b) -> clipEnd(a)!! > b.start }) return null
    val index = track.indexOfFirst { it.id == selectedId }
    val otherIndex = if (edge == CraftVideoTransitionEdge.OUT) index + 1 else index - 1
    if (index < 0) return null
    val outgoing = edge == CraftVideoTransitionEdge.OUT
    val cut = if (outgoing) clipEnd(selected) ?: return null else selected.start
    val frame = context.ticksPerFrame
    if (cut % frame != 0L || frame > Long.MAX_VALUE / frames) return null
    val adjacent = track.getOrNull(otherIndex)
    val otherEdge = adjacent?.let { if (outgoing) it.start else clipEnd(it) }
    if (otherEdge != null && otherEdge % frame != 0L) return null
    val neighbor = adjacent?.takeIf { otherEdge == cut }
    if (neighbor != null && (neighbor.id.toLongOrNull()?.let { it > 0 } != true || neighbor.enabled != true ||
            neighbor.trackLocked != false || neighbor.trackEnabled != true)) return null
    // preview_transition clamps a centered duration to twice the shorter clip *before*
    // snapping its start. Never promise a longer span even if the rounded endpoints fit.
    val duration = frame * frames
    if (neighbor != null && duration / 2 + duration % 2 > minOf(selected.duration, neighbor.duration)) return null
    val plan = CraftVideoTransitionPlan(selectedId, neighbor?.id, edge, frames, cut)
    val start = plan.spanStart(frame) ?: return null
    val end = start + duration
    val left = if (outgoing) selected else neighbor
    val right = if (outgoing) neighbor else selected
    if (start < (left?.start ?: cut) || end > (right?.let(::clipEnd) ?: cut)) return null
    val existing = context.tracks[selected.track] ?: return null
    if (existing.any { it.start < 0 || it.duration <= 0 || it.start > Long.MAX_VALUE - it.duration }) return null
    if (existing.any { it.start < end && start < it.start + it.duration }) return null
    return plan
}

/** Native preview_transition places a fade inside the clip and snaps centered cuts down. */
private fun CraftVideoTransitionPlan.spanStart(frame: Long): Long? {
    val limit = Long.MAX_VALUE / 4
    if (frame <= 0 || frames !in 2..120 || cut !in 0..limit || cut % frame != 0L || frame > limit / frames) return null
    val duration = frame * frames
    val lead = when {
        neighborId != null -> duration / 2
        edge == CraftVideoTransitionEdge.IN -> 0L
        else -> duration
    }
    if (cut < lead) return null
    val start = ((cut - lead) / frame) * frame
    return start.takeIf { it <= limit - duration }
}

/** Sample the actual transition span independently of the committed playhead. */
fun craftVideoTransitionReviewFrame(plan: CraftVideoTransitionPlan, frame: Long, step: Int): Long? {
    if (step !in 0..4) return null
    val start = plan.spanStart(frame) ?: return null
    return start + ((plan.frames - 1).toLong() * step / 4) * frame
}

/** A phone shortcut should work even on a shot too short for the default half-second. */
internal fun craftTransitionChoices(
    context: CraftVideoTransitionContext?, revision: String, clips: List<CraftClip>, selectedId: String,
): Map<CraftVideoTransitionEdge, List<CraftVideoTransitionPlan>> {
    val frame = context?.ticksPerFrame?.takeIf { it > 0 } ?: return emptyMap()
    val fps = TICKS_PER_SECOND.toDouble() / frame
    val durations = (listOf(2, 4, 8, 12, 24, 48) + listOf(.25, .5, 1.0, 2.0).map {
        (fps * it + .5).toInt().coerceIn(2, 120)
    }).distinct().sorted()
    return CraftVideoTransitionEdge.entries.associateWith { side ->
        durations.mapNotNull { count -> craftVideoTransitionPlan(context, revision, clips, selectedId, side, count) }
    }
}

private fun CraftVideoTransitionDraft.command(): JsonObject? {
    val clip = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (frames !in 2..120 || (effect == CraftVideoTransitionEffect.DIP_TO_COLOR) != (color != null)) return null
    if (reverse && !effect.reversible) return null
    if (direction != null && (!effect.supportsDirection || direction !in 0..3)) return null
    if (wipe != null && (effect.wipeDefaults == null || wipe.angle !in -180..180 || wipe.feather !in 0..500)) return null
    return buildJsonObject {
        put("clip", clip)
        put("edge", edge.nativeId)
        put("effect", effect.nativeId)
        put("frames", frames)
        if (reverse) put("reverse", true)
        color?.let { putJsonObject("params") { put("color", it.hex) } }
        direction?.let { putJsonObject("params") { put("direction", it) } }
        wipe?.let {
            putJsonObject("params") {
                put("angle", it.angle)
                put("feather", it.feather)
            }
        }
    }
}

fun craftVideoTransitionParams(draft: CraftVideoTransitionDraft): String? = draft.command()?.toString()

fun craftVideoTransitionDraft(raw: String?, clipId: String): CraftVideoTransitionDraft? {
    val root = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return null
    val params = root["params"] as? JsonObject
    val angle = (params?.get("angle") as? JsonPrimitive)?.intOrNull
    val feather = (params?.get("feather") as? JsonPrimitive)?.intOrNull
    val draft = CraftVideoTransitionDraft(
        clipId = clipId,
        edge = CraftVideoTransitionEdge.entries.singleOrNull { root["edge"] == JsonPrimitive(it.nativeId) } ?: return null,
        effect = CraftVideoTransitionEffect.entries.singleOrNull { root["effect"] == JsonPrimitive(it.nativeId) } ?: return null,
        frames = (root["frames"] as? JsonPrimitive)?.intOrNull ?: return null,
        color = CraftVideoTransitionColor.entries.singleOrNull { params?.get("color") == JsonPrimitive(it.hex) },
        reverse = root["reverse"] == JsonPrimitive(true),
        direction = (params?.get("direction") as? JsonPrimitive)?.intOrNull,
        wipe = if (angle != null && feather != null) CraftVideoTransitionWipe(angle, feather) else null,
    )
    // Only replace a draft we could have emitted, including exact target, types and nested keys.
    return draft.takeIf { it.command() == root }
}
