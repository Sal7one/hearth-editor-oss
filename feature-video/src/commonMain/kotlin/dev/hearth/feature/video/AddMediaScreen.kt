package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** V05 lists only caller-supplied project assets; selection never inserts an unsupported track. */
@Composable
fun AddMediaScreen(
    state: VideoWorkspaceState,
    media: AddMediaState,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    thumbnail: @Composable (VideoMediaItem, Modifier) -> Unit = { item, slot ->
        HearthThumbnailSlot(item.kind, item.title, slot)
    },
) {
    val l = state.language
    VideoWorkspaceFrame(state, onAction, modifier, preview, timeline) {}
    HearthSheet(
        l.videoText("Add to ${state.title}", "إضافة إلى ${state.title}", "添加到 ${state.title}"),
        { onAction(VideoWorkspaceAction.Page(VideoPage.TIMELINE)) },
        l.videoText("Close", "إغلاق", "关闭"),
        // The design keeps the preview visible at normal text. HearthSheet promotes this to
        // full height at 150%+ text so the source actions and grid remain reachable.
        height = HearthSheetHeight.Half,
        primaryAction =
            HearthAction(
                "add",
                l.videoText("Add to timeline", "إضافة إلى المخطط الزمني", "添加到时间轴"),
                HearthIconName.Add,
                {},
                enabled = false,
            ),
    ) {
        HearthAdaptiveButtonGroup(
            listOf(
                HearthButtonAction(
                    "record",
                    l.videoText("Record audio", "تسجيل صوت", "录音"),
                    {},
                    icon = HearthIconName.Audio,
                    enabled = false,
                ),
                HearthButtonAction(
                    "camera",
                    l.videoText("Camera", "الكاميرا", "相机"),
                    {},
                    icon = HearthIconName.Camera,
                    enabled = false,
                ),
                HearthButtonAction(
                    "video-file",
                    l.videoText("Video file", "ملف فيديو", "视频文件"),
                    { onAction(VideoWorkspaceAction.AddVideoFile) },
                    icon = HearthIconName.Video,
                    enabled = state.videoImportAvailable && !state.busy,
                ),
                HearthButtonAction(
                    "photo-file",
                    l.videoText("Photo file", "ملف صورة", "照片文件"),
                    { onAction(VideoWorkspaceAction.AddStillPhoto) },
                    icon = HearthIconName.Photo,
                    enabled = state.stillImportAvailable && !state.busy,
                ),
                HearthButtonAction(
                    "files",
                    if (state.audioImportAvailable) l.videoText("Audio file", "ملف صوتي", "音频文件")
                    else l.videoText("Files", "الملفات", "文件"),
                    { onAction(VideoWorkspaceAction.AddAudioFile) },
                    icon =
                        if (state.audioImportAvailable) HearthIconName.Audio
                        else HearthIconName.Folder,
                    enabled = state.audioImportAvailable && state.audioClip == null && !state.busy,
                ),
            )
        )
        Spacer(Modifier.height(16.dp))
        HearthChoiceRow {
            VideoMediaFilter.entries.forEach { filter ->
                HearthChip(
                    when (filter) {
                        VideoMediaFilter.PHOTOS -> l.videoText("Photos", "صور", "照片")
                        VideoMediaFilter.VIDEOS -> l.videoText("Videos", "فيديو", "视频")
                        VideoMediaFilter.AUDIO -> l.videoText("Audio", "صوت", "音频")
                        VideoMediaFilter.PROJECTS -> l.videoText("Projects", "مشاريع", "项目")
                        VideoMediaFilter.LINKS -> l.videoText("From links", "من الروابط", "链接媒体")
                    },
                    filter == media.filter,
                    { onAction(VideoWorkspaceAction.MediaFilter(filter)) },
                    revealSelected = true,
                    icon =
                        when (filter) {
                            VideoMediaFilter.PHOTOS -> HearthIconName.Photo
                            VideoMediaFilter.VIDEOS -> HearthIconName.Video
                            VideoMediaFilter.AUDIO -> HearthIconName.Audio
                            VideoMediaFilter.PROJECTS -> HearthIconName.Layers
                            VideoMediaFilter.LINKS -> HearthIconName.Link
                        },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        val items =
            media.items.filter { item ->
                when (media.filter) {
                    VideoMediaFilter.PHOTOS -> item.kind == HearthMediaKind.Photo
                    VideoMediaFilter.VIDEOS -> item.kind == HearthMediaKind.Video
                    VideoMediaFilter.AUDIO -> item.kind == HearthMediaKind.Audio
                    VideoMediaFilter.PROJECTS,
                    VideoMediaFilter.LINKS -> false
                }
            }
        if (items.isEmpty()) {
            HearthEmptyState(
                when (media.filter) {
                    VideoMediaFilter.PHOTOS ->
                        l.videoText("No project photos", "لا صور في المشروع", "项目中没有照片")
                    VideoMediaFilter.VIDEOS ->
                        l.videoText("No project videos", "لا فيديو في المشروع", "项目中没有视频")
                    VideoMediaFilter.AUDIO ->
                        l.videoText("No project audio", "لا صوت في المشروع", "项目中没有音频")
                    VideoMediaFilter.PROJECTS ->
                        l.videoText(
                            "Project linking unavailable",
                            "ربط المشاريع غير متاح",
                            "暂不支持关联项目",
                        )
                    VideoMediaFilter.LINKS ->
                        l.videoText(
                            "Link media unavailable",
                            "وسائط الروابط غير متاحة",
                            "暂不支持链接媒体",
                        )
                },
                if (
                    media.filter == VideoMediaFilter.PROJECTS ||
                        media.filter == VideoMediaFilter.LINKS
                )
                    l.videoText(
                        "These sources cannot be added to the timeline in this build.",
                        "لا يمكن إضافة هذه المصادر إلى المخطط الزمني في هذا الإصدار.",
                        "此版本无法将这些来源添加到时间轴。",
                    )
                else
                    l.videoText(
                        "Use the file buttons above to insert local media. The grid shows assets already in this project.",
                        "استخدم أزرار الملفات أعلاه لإضافة وسائط محلية. تعرض الشبكة أصول هذا المشروع.",
                        "使用上方文件按钮添加本地媒体。网格显示已存于本项目的素材。",
                    ),
                HearthIconName.Folder,
            )
        } else {
            val fontScale = LocalDensity.current.fontScale
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 340.dp && fontScale < 1.5f) 3 else 2
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.chunked(columns).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { item ->
                                AddMediaTile(
                                    item,
                                    selected = media.selectedId == item.id,
                                    language = l,
                                    onClick = {
                                        onAction(VideoWorkspaceAction.SelectMedia(item.id))
                                    },
                                    thumbnail = thumbnail,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        VideoDraftNotice(
            l,
            if (media.selectedId != null && items.any { it.id == media.selectedId })
                l.videoText(
                    "Selected in this sheet only. Timeline insertion is not available yet.",
                    "التحديد في هذه اللوحة فقط. الإضافة إلى المخطط الزمني غير متاحة بعد.",
                    "仅在此面板中选中。暂不支持添加到时间轴。",
                )
            else
                l.videoText(
                    "Adding media tracks is not available yet.",
                    "إضافة مسارات وسائط غير متاحة بعد.",
                    "暂不支持添加媒体轨道。",
                ),
        )
    }
}
