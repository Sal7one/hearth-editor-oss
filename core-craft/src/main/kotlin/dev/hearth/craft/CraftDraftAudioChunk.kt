package dev.hearth.craft

/** One bounded stereo f32le chunk at the FilmCraft sequence sample rate. */
data class CraftDraftAudioChunk(
    val sampleRate: Int,
    val frames: Int,
    val bytes: ByteArray,
)
