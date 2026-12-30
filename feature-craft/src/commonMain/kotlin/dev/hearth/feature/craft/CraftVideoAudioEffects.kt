package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.JsonPrimitive

/** FilmCraft 0.21.1 effects.list Audio entries, excluding the three intrinsic controls. */
private val audioEffectGroups = mapOf(
    "Amplitude and Compression" to mapOf(
        "amplify" to "Amplify",
        "channel_mixer_a" to "Channel Mixer",
        "channel_volume_a" to "Channel Volume",
        "deesser" to "DeEsser",
        "dynamics_rack" to "Dynamics",
        "dynamics" to "Dynamics Processing",
        "hard_limiter" to "Hard Limiter",
        "multiband_compressor" to "Multiband Compressor",
        "single_band_compressor" to "Single-band Compressor",
        "tube_compressor" to "Tube-modeled Compressor",
    ),
    "Delay and Echo" to mapOf(
        "analog_delay" to "Analog Delay",
        "delay" to "Delay",
        "multitap_delay" to "Multitap Delay",
    ),
    "Filter and EQ" to mapOf(
        "bandpass" to "Bandpass",
        "bass" to "Bass",
        "fft_filter" to "FFT Filter",
        "graphic_eq" to "Graphic Equalizer (10 Bands)",
        "graphic_eq_20" to "Graphic Equalizer (20 Bands)",
        "graphic_eq_30" to "Graphic Equalizer (30 Bands)",
        "highpass" to "Highpass",
        "lowpass" to "Lowpass",
        "notch" to "Notch Filter",
        "parametric_eq" to "Parametric Equalizer",
        "scientific_filter" to "Scientific Filter",
        "simple_notch" to "Simple Notch Filter",
        "simple_eq" to "Simple Parametric EQ",
        "treble" to "Treble",
    ),
    "Modulation" to mapOf(
        "chorus_flanger" to "Chorus/Flanger",
        "flanger" to "Flanger",
        "phaser" to "Phaser",
    ),
    "Noise Reduction/Restoration" to mapOf(
        "declicker" to "Automatic Click Remover",
        "dehummer" to "DeHummer",
        "denoise" to "DeNoise",
        "dereverb" to "DeReverb",
        "speech_enhance" to "Enhance Speech",
    ),
    "Reverb" to mapOf(
        "convolution_reverb" to "Convolution Reverb",
        "studio_reverb" to "Studio Reverb",
        "surround_reverb" to "Surround Reverb",
    ),
    "Special" to mapOf(
        "binauralizer" to "Binauralizer - Ambisonics",
        "distortion" to "Distortion",
        "fill_left" to "Fill Left with Right",
        "fill_right" to "Fill Right with Left",
        "guitar_suite" to "GuitarSuite",
        "invert_a" to "Invert",
        "loudness_radar" to "Loudness Meter",
        "mastering" to "Mastering",
        "panner_ambisonics" to "Panner - Ambisonics",
        "swap_channels" to "Swap Channels",
        "vocal_enhancer" to "Vocal Enhancer",
    ),
    "Stereo Imagery" to mapOf(
        "stereo_expander" to "Stereo Expander",
        "stereo_width" to "Stereo Width",
    ),
    "Time and Pitch" to mapOf(
        "pitch_shifter" to "Pitch Shifter",
    ),
    "Other" to mapOf(
        "balance_a" to "Balance",
        "mute" to "Mute",
        "volume_a" to "Volume",
    ),
)
internal val videoAudioEffects: Map<String, String> = buildMap {
    audioEffectGroups.values.forEach { putAll(it) }
}

internal val audioEffectCommand = VideoCommand(
    "effects.apply", VideoTarget.AUDIO,
    listOf(VideoField("effect", "Audio effect", "", VideoInput.OPTION, choices = videoAudioEffects.keys.toList())),
    many = true, atPlayhead = false,
)

@Composable
internal fun CraftVideoAudioEffects(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    val target = audioEffectCommand.clip(state)
    var category by remember { mutableStateOf(audioEffectGroups.keys.first()) }
    var effect by remember(state.projectId, target?.id, category) { mutableStateOf(audioEffectGroups.getValue(category).keys.first()) }
    val staged = audioEffectCommand.id in state.stagedTools
    val ready = !state.busy && !state.playing && !state.previewBusy && !state.exportActive && !state.gainAuditionActive
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Audio effects", "المؤثرات الصوتية", "音频效果") + " · " + target?.name.orEmpty(),
            style = HearthType.title, color = HearthColors.textPrimary)
        if (staged) {
            val active = (state.parameters[audioEffectCommand.id]?.let(::parseCraftParameters)?.get("effect") as? JsonPrimitive)?.content
            Text(active?.let(videoAudioEffects::get) ?: active.orEmpty(), style = HearthType.body, color = HearthColors.textSecondary)
            HearthButton(state.text("Remove preview", "إزالة المعاينة", "移除预览"),
                { onAction(CraftAction.RemoveDraft(audioEffectCommand.id)) }, compact = true, enabled = ready)
            return@Column
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            audioEffectGroups.keys.forEach { group ->
                HearthChoiceChip(group, category == group, { category = group }, enabled = ready)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            audioEffectGroups.getValue(category).forEach { (id, label) ->
                HearthChoiceChip(label, id == effect, { effect = id }, enabled = ready)
            }
        }
        Text(state.text("Apply to hear this effect during playback. Undo removes it.",
            "طبّق التأثير لسماعه أثناء التشغيل. للتراجع أزل التأثير.", "应用后即可在播放时听到效果。撤销可将其移除。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        val params = audioEffectCommand.parameters(state, mapOf("effect" to effect))
        HearthButton(state.text("Stage effect", "تجهيز التأثير", "暂存效果"),
            { params?.let { onAction(CraftAction.Parameters(audioEffectCommand.id, it.toString())) } },
            enabled = params != null, compact = true)
    }
}
