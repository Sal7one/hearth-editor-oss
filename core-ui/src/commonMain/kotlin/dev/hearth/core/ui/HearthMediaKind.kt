package dev.hearth.core.ui

import androidx.compose.ui.graphics.Color

enum class HearthMediaKind(val tint: Color, val fill: Color, val icon: HearthIconName) {
    Photo(HearthColors.photo, HearthColors.photoFill, HearthIconName.Photo),
    Video(HearthColors.video, HearthColors.videoFill, HearthIconName.Video),
    Audio(HearthColors.audio, HearthColors.audioFill, HearthIconName.Audio),
    Text(HearthColors.text, HearthColors.textFill, HearthIconName.Text),
    Caption(HearthColors.caption, HearthColors.captionFill, HearthIconName.Captions),
}
