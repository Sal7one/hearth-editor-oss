package com.sal7one.heartheditor

import dev.hearth.core.navigation.Screen
import dev.hearth.feature.video.VideoPage

internal fun Screen.videoPage(): VideoPage =
    when (this) {
        Screen.AUDIO_SELECTED -> VideoPage.AUDIO_SELECTED
        Screen.OVERLAY_SELECTED -> VideoPage.OVERLAY_SELECTED
        Screen.TEXT_SELECTED -> VideoPage.TEXT_SELECTED
        Screen.ADD_MEDIA -> VideoPage.ADD_MEDIA
        Screen.VIDEO_CLIP_AUDIO -> VideoPage.VIDEO_CLIP_AUDIO
        Screen.EXPORT -> VideoPage.EXPORT
        else -> VideoPage.TIMELINE
    }

internal fun VideoPage.screen(): Screen =
    when (this) {
        VideoPage.TIMELINE -> Screen.VIDEO
        VideoPage.AUDIO_SELECTED -> Screen.AUDIO_SELECTED
        VideoPage.OVERLAY_SELECTED -> Screen.OVERLAY_SELECTED
        VideoPage.TEXT_SELECTED -> Screen.TEXT_SELECTED
        VideoPage.ADD_MEDIA -> Screen.ADD_MEDIA
        VideoPage.VIDEO_CLIP_AUDIO -> Screen.VIDEO_CLIP_AUDIO
        VideoPage.EXPORT -> Screen.EXPORT
    }
