package dev.hearth.feature.video

/** Presentation drafts only: none of these values claim an applied document/native operation. */
data class AudioDraft(
    val gainDb: String = "0",
    val fadeInSeconds: String = "0",
    val fadeOutSeconds: String = "0",
    val muted: Boolean = false,
)

data class OverlayDraft(
    val xPercent: String = "50",
    val yPercent: String = "50",
    val scalePercent: String = "100",
    val rotation: String = "0",
    val opacityPercent: String = "100",
)

enum class VideoTextFont {
    BRICOLAGE,
    READEX,
    PLEX_MONO,
}

enum class VideoTextColor {
    WARM_WHITE,
    EMBER,
    PHOTO,
    VIDEO,
    AUDIO,
    ROSE,
    DARK,
}

enum class VideoTextPreset {
    PLAIN,
    BOX,
    OUTLINE,
    SHADOW,
}

data class TextDraft(
    val text: String = "",
    val font: VideoTextFont = VideoTextFont.BRICOLAGE,
    val sizePt: String = "48",
    val lineHeight: String = "1.10",
    val trackingPercent: String = "0",
    val color: VideoTextColor = VideoTextColor.WARM_WHITE,
    val preset: VideoTextPreset = VideoTextPreset.PLAIN,
)

enum class VideoMediaFilter {
    PHOTOS,
    VIDEOS,
    AUDIO,
    PROJECTS,
    LINKS,
}

data class AddMediaState(
    val filter: VideoMediaFilter = VideoMediaFilter.VIDEOS,
    val selectedId: String? = null,
    val items: List<VideoMediaItem> = emptyList(),
)
