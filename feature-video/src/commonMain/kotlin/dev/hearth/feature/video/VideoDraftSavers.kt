package dev.hearth.feature.video

import androidx.compose.runtime.saveable.listSaver

val AudioDraftSaver =
    listSaver<AudioDraft, Any>(
        save = { listOf(it.gainDb, it.fadeInSeconds, it.fadeOutSeconds, it.muted) },
        restore = {
            AudioDraft(it[0] as String, it[1] as String, it[2] as String, it[3] as Boolean)
        },
    )
val OverlayDraftSaver =
    listSaver<OverlayDraft, String>(
        save = {
            listOf(it.xPercent, it.yPercent, it.scalePercent, it.rotation, it.opacityPercent)
        },
        restore = { OverlayDraft(it[0], it[1], it[2], it[3], it[4]) },
    )
val TextDraftSaver =
    listSaver<TextDraft, String>(
        save = {
            listOf(
                it.text,
                it.font.name,
                it.sizePt,
                it.lineHeight,
                it.trackingPercent,
                it.color.name,
                it.preset.name,
            )
        },
        restore = {
            TextDraft(
                it[0],
                VideoTextFont.valueOf(it[1]),
                it[2],
                it[3],
                it[4],
                VideoTextColor.valueOf(it[5]),
                VideoTextPreset.valueOf(it[6]),
            )
        },
    )
