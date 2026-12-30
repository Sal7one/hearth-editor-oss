package dev.hearth.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

enum class HearthIconName {
    Back,
    Forward,
    ChevronDown,
    Close,
    Add,
    Remove,
    Check,
    Home,
    Library,
    Jobs,
    Photo,
    Video,
    Audio,
    Music,
    Text,
    Captions,
    Link,
    Folder,
    Globe,
    Phone,
    Export,
    Undo,
    Redo,
    History,
    Crop,
    Adjust,
    Resize,
    Layers,
    Exposure,
    Contrast,
    Play,
    Pause,
    Camera,
    Snap,
    Split,
    Range,
    Volume,
    Fade,
    Mute,
    Delete,
    Lock,
    Unlock,
    Visible,
    Hidden,
    Warning,
    Error,
    Shield,
    Info,
    Search,
    More,
    Download,
    Share,
    Copy,
    Refresh,
    Settings,
    Keyframe,
    Reframe,
    Rotate,
    Flip,
    FlipVertical,
    Move,
    Brush,
    Erase,
    Heal,
    Symmetry,
    Shapes,
    Liquify,
    Select,
    Mask,
    Filter,
    Help,
    Compare,
    FirstFrame,
    LastFrame,
    NudgeLeft,
    NudgeRight,
    NudgeUp,
    NudgeDown,
    Eyedropper,
    Vectorize,
    Sparkles,
    Pipeline,
    Grid,
    Pin,
}

/**
 * 24px vectors from the editor design and additional drawings. Move, Text and
 * Vectorize share geometry with Feather (Cole Bemis, MIT). See THIRD_PARTY_NOTICES.md.
 */
object HearthIcons {
    private val vectors: Map<HearthIconName, ImageVector> by lazy {
        HearthIconName.entries.associateWith(::build)
    }

    operator fun get(icon: HearthIconName): ImageVector = vectors.getValue(icon)

    private fun build(icon: HearthIconName): ImageVector {
        val circle = "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0"
        val rect = "M6 4h12a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3Z"
        val speaker = "M4 9.5v5h3.5L12 19V5L7.5 9.5Z"
        val data =
            when (icon) {
                HearthIconName.Back -> "M15 5l-7 7 7 7"
                HearthIconName.Forward -> "M5 12h14M13 6l6 6-6 6"
                HearthIconName.ChevronDown -> "M6 9l6 6 6-6"
                HearthIconName.Close -> "M6 6l12 12M18 6L6 18"
                HearthIconName.Add -> "M12 5v14M5 12h14"
                HearthIconName.Remove -> "M5 12h14"
                HearthIconName.Check -> "M5 12.5l4.5 4.5L19 7.5"
                HearthIconName.Home -> "M3.5 11L12 4l8.5 7M5.5 9.5V20h13V9.5"
                HearthIconName.Library -> "M4 4h6v6H4ZM14 4h6v6h-6ZM4 14h6v6H4ZM14 14h6v6h-6Z"
                HearthIconName.Jobs -> "M20.3 8.5a9 9 0 1 1-5-5M12 7v5l3 2"
                HearthIconName.Photo -> "$rect M11 10a2 2 0 1 1-4 0a2 2 0 1 1 4 0M21 16l-5-5-9 9"
                HearthIconName.Video ->
                    "$rect M7.5 4v16M16.5 4v16M3 9h4.5M3 15h4.5M16.5 9H21M16.5 15H21"
                HearthIconName.Audio -> "M3 10v4M7 7v10M11 4v16M15 8v8M19 6v12"
                HearthIconName.Music ->
                    "M9 18V5l11-2v13M9 18a3 3 0 1 1-3-3c1.7 0 3 1.3 3 3M20 16a3 3 0 1 1-3-3c1.7 0 3 1.3 3 3"
                HearthIconName.Text -> "M4 7V4h16v3M12 4v16M8 20h8"
                HearthIconName.Captions -> "$rect M10 9a3 3 0 1 0 0 6M18 9a3 3 0 1 0 0 6"
                HearthIconName.Link ->
                    "M10 13a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-2 2M14 11a5 5 0 0 0-7 0l-3 3a5 5 0 0 0 7 7l2-2"
                HearthIconName.Folder -> "M3 7V5h6l2 2h10v12H3Z"
                HearthIconName.Share -> "M12 3v12M7 8l5-5 5 5M5 13v7h14v-7"
                HearthIconName.Globe -> "$circle M3 12h18M12 3c5 5 5 13 0 18c-5-5-5-13 0-18"
                HearthIconName.Phone ->
                    "M8 2h8a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2ZM10 18h4"
                HearthIconName.Export ->
                    "M12 15V3M7 8l5-5 5 5M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6"
                HearthIconName.Undo -> "M8 5L3 10l5 5M3 10h11a5 5 0 0 1 0 10h-4"
                HearthIconName.Redo -> "M16 5l5 5-5 5M21 10H10a5 5 0 0 0 0 10h4"
                HearthIconName.History,
                HearthIconName.Refresh -> "M4 12a8 8 0 1 0 2.34-5.66M4 4v5h5M12 8v4l3 2"
                HearthIconName.Crop -> "M6 3v15h15M3 6h15v15"
                HearthIconName.Adjust ->
                    "M3 7h7M14 7h7M3 17h3M10 17h11M14 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M10 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"
                HearthIconName.Resize -> "M8 3H3v5M16 21h5v-5M3 3l7 7M21 21l-7-7"
                HearthIconName.Layers -> "M12 3l10 6-10 6L2 9ZM2 13l10 6 10-6M2 17l10 6 10-6"
                HearthIconName.Exposure ->
                    "M16 12a4 4 0 1 1-8 0a4 4 0 1 1 8 0M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4"
                HearthIconName.Contrast -> "$circle M12 3v18M15 4v16M18 6v12"
                HearthIconName.Play -> "M8 4l12 8-12 8Z"
                HearthIconName.Pause -> "M7 4v16M17 4v16"
                HearthIconName.Camera ->
                    "M3 7h4l2-3h6l2 3h4v13H3ZM16 13a4 4 0 1 1-8 0a4 4 0 1 1 8 0"
                HearthIconName.Snap ->
                    "M5 3v10a7 7 0 0 0 14 0V3h-4v10a3 3 0 0 1-6 0V3ZM5 7h4M15 7h4"
                HearthIconName.Split ->
                    "M8 7a3 3 0 1 1-6 0a3 3 0 1 1 6 0M8 17a3 3 0 1 1-6 0a3 3 0 1 1 6 0M7 9l14 12M7 15L21 3"
                HearthIconName.Range ->
                    "M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M11 4h2M20 11v2M11 20h2M4 11v2"
                HearthIconName.Volume ->
                    "$speaker M15.5 9a4.5 4.5 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11"
                HearthIconName.Fade -> "M3 19L11 6h10M3 19h18"
                HearthIconName.Mute -> "$speaker M16 9.5l5 5M21 9.5l-5 5"
                HearthIconName.Delete -> "M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7"
                HearthIconName.Lock -> "M6 10h12v11H6ZM8 10V6a4 4 0 0 1 8 0v4M12 14v3"
                HearthIconName.Unlock -> "M6 10h12v11H6ZM8 10V6a4 4 0 0 1 7-2M12 14v3"
                HearthIconName.Visible ->
                    "M2 12s4-7 10-7 10 7 10 7-4 7-10 7-10-7-10-7ZM15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0"
                HearthIconName.Hidden -> "M3 3l18 18M2 12s4-7 10-7 10 7 10 7-4 7-10 7-10-7-10-7"
                HearthIconName.Warning -> "M12 3.5L21.5 20h-19ZM12 10v4.5M12 17h.01"
                HearthIconName.Error -> "$circle M9 9l6 6M15 9l-6 6"
                HearthIconName.Shield ->
                    "M12 3l8 3v6c0 4.8-3.4 8-8 9-4.6-1-8-4.2-8-9V6ZM8.5 12.2l2.5 2.5 4.6-5"
                HearthIconName.Info -> "$circle M12 11v6M12 7h.01"
                HearthIconName.Search -> "M17 10a7 7 0 1 1-14 0a7 7 0 1 1 14 0M15 15l6 6"
                HearthIconName.More -> "M5 12h.01M12 12h.01M19 12h.01"
                HearthIconName.Download -> "M12 3v12M7 10l5 5 5-5M4 16v5h16v-5"
                HearthIconName.Copy -> "M8 8h13v13H8ZM16 8V3H3v13h5"
                HearthIconName.Settings ->
                    "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8M9 3h6l1 3 3 1 2 5-2 5-3 1-1 3H9l-1-3-3-1-2-5 2-5 3-1Z"
                HearthIconName.Keyframe -> "M12 3.5l8.5 8.5-8.5 8.5L3.5 12Z"
                HearthIconName.Reframe -> "M8 3H3v5M16 3h5v5M21 16v5h-5M8 21H3v-5M8 8h8v8H8Z"
                HearthIconName.Rotate -> "M4 10a8 8 0 1 1 1 8M4 3v7h7"
                HearthIconName.Flip -> "M12 2v20M9 5L2 19h7ZM15 5l7 14h-7Z"
                HearthIconName.FlipVertical -> "M2 12h20M5 9L19 2v7ZM5 15l14 7v-7Z"
                HearthIconName.Move ->
                    "M12 2v20M2 12h20M12 2L9 5M12 2l3 3M12 22l-3-3M12 22l3-3M2 12l3-3M2 12l3 3M22 12l-3-3M22 12l-3 3"
                HearthIconName.Brush -> "M15 3l6 6-9 9-6-6ZM5 14c-2 1-3 3-3 6 3 0 5-1 6-3"
                HearthIconName.Erase ->
                    "M3 15l9-10a2 2 0 0 1 3 0l6 6a2 2 0 0 1 0 3l-6 7H9ZM9 21h12M8 10l8 8"
                HearthIconName.Heal ->
                    "M10.5 4.5l9 9a4 4 0 0 1-5.6 5.6l-9-9a4 4 0 0 1 5.6-5.6ZM10 10h.01M14 10h.01M10 14h.01M14 14h.01"
                HearthIconName.Symmetry ->
                    "M12 3v18M8 6L3 12l5 6ZM16 6l5 6-5 6Z"
                HearthIconName.Shapes ->
                    "M12 3l6 9H6ZM4 14h7v7H4ZM20.5 17.5a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0"
                HearthIconName.Liquify ->
                    "M3 9c3-4 6 4 9 0s6 4 9 0M3 15c3-4 6 4 9 0s6 4 9 0"
                HearthIconName.Select -> "M3 8V3h5M16 3h5v5M21 16v5h-5M8 21H3v-5"
                HearthIconName.Mask -> "M3 4h18v16H3ZM12 7a5 5 0 1 1 0 10a5 5 0 1 1 0-10"
                HearthIconName.Filter -> "M3 4h18l-7 8v8l-4 2V12Z"
                HearthIconName.Help -> "$circle M9 8a3 3 0 0 1 6 0c0 3-3 2-3 5M12 17h.01"
                HearthIconName.Compare -> "M3 5h7v14H3ZM14 5h7v14h-7ZM12 3v18"
                HearthIconName.FirstFrame -> "M4 5v14M19 5L8 12l11 7Z"
                HearthIconName.LastFrame -> "M20 5v14M5 5l11 7-11 7Z"
                HearthIconName.NudgeLeft -> "M20 12H4M10 6l-6 6 6 6"
                HearthIconName.NudgeRight -> "M4 12h16M14 6l6 6-6 6"
                HearthIconName.NudgeUp -> "M12 20V4M6 10l6-6 6 6"
                HearthIconName.NudgeDown -> "M12 4v16M6 14l6 6 6-6"
                HearthIconName.Eyedropper -> "M19 3l2 2-3.5 3.5 1 1-1.5 1.5-5-5 1.5-1.5 1 1ZM13 7l4 4-8.5 8.5L4 20l.5-4.5Z"
                HearthIconName.Vectorize ->
                    "M12 19l7-7 3 3-7 7-3-3ZM18 13l-1.5-7.5L2 2l3.5 14.5L13 18l5-5ZM2 2l7.586 7.586M11 11a2 2 0 1 1-4 0a2 2 0 1 1 4 0"
                HearthIconName.Sparkles ->
                    "M12 3l2.2 6.2L20.5 11.5l-6.3 2.3L12 20l-2.2-6.2L3.5 11.5l6.3-2.3ZM19 3v3M17.5 4.5h3M5 17v3M3.5 18.5h3"
                HearthIconName.Pipeline ->
                    "M5 6a2 2 0 1 1 0 .01ZM19 6a2 2 0 1 1 0 .01ZM12 18a2 2 0 1 1 0 .01ZM7 6h10M6 8l5 8M18 8l-5 8"
                HearthIconName.Grid ->
                    "M4 4h6.5v6.5H4ZM13.5 4H20v6.5h-6.5ZM4 13.5h6.5V20H4ZM13.5 13.5H20V20h-6.5Z"
                HearthIconName.Pin ->
                    "M12 3l2.8 5.7 6.2.9-4.5 4.4 1.1 6.2L12 17.3 6.4 20.2l1.1-6.2L3 9.6l6.2-.9Z"
            }
        return ImageVector.Builder(
                icon.name,
                24.dp,
                24.dp,
                24f,
                24f,
                autoMirror =
                    icon in
                        listOf(
                            HearthIconName.Back,
                            HearthIconName.Forward,
                            HearthIconName.Undo,
                            HearthIconName.Redo,
                        ),
            )
            .addPath(
                PathParser().parsePathString(data).toNodes(),
                fill = if (icon == HearthIconName.Play) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = if (icon == HearthIconName.More) 3f else 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }
}
