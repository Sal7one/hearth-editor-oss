package dev.hearth.core.model

/** Presets for a centered crop followed by PhotoCraft resampling. */
enum class CraftPhotoFormat(
    val wireId: String,
    val width: Int,
    val height: Int,
    val aspectWidth: Int,
    val aspectHeight: Int = 1,
) {
    X_HEADER("x_header", 1500, 500, 3, 1),
    WHATSAPP_STICKER_SIZE("whatsapp_sticker_size", 512, 512, 1, 1),
    INSTAGRAM_SQUARE("instagram_square", 1080, 1080, 1, 1),
    INSTAGRAM_PORTRAIT("instagram_portrait", 1080, 1350, 4, 5),
    STORY_REEL("story_reel", 1080, 1920, 9, 16),
    YOUTUBE_THUMBNAIL("youtube_thumbnail", 1280, 720, 16, 9);

    val dimensions: String
        get() = "$width × $height"

    init {
        require(width.toLong() * aspectHeight == height.toLong() * aspectWidth)
    }
}
