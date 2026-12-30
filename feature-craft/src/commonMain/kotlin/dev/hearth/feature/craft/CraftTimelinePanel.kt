package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import dev.hearth.core.ui.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

private const val TICKS = 254_016_000_000L

/** Shared facts for the strip and the clip panel. */
internal class TimelineFacts(state: CraftWorkspaceState) {
    val selected = state.clips.firstOrNull { it.selected }
    val editable = craftTimelineCanEdit(state.busy, state.playing, state.draftCount) && !state.previewBusy
    val clipId = selected?.id?.toLongOrNull()?.takeIf { it > 0 }
}

/**
 * Always under the video picture: play, the time, split, add media and the tracks. Tapping or
 * dragging along the ruler moves the playhead; tapping a clip selects it for the Clip panel.
 */
@Composable
internal fun CraftTimelineStrip(
    state: CraftWorkspaceState,
    playhead: State<Long>,
    onAction: (CraftAction) -> Unit,
    trackHeight: Dp,
    onCut: (CraftCutPage) -> Unit,
    onSound: () -> Unit,
    onTools: () -> Unit,
    inspectorOpen: Boolean = false,
    focused: Boolean = false,
    onTogglePlayer: () -> Unit,
) {
    var zoom by rememberSaveable(state.projectId, state.activeVideoSequenceId) { mutableFloatStateOf(1f) }
    var snapping by rememberSaveable(state.projectId) { mutableStateOf(true) }
    val scroll = key(state.projectId, state.activeVideoSequenceId) { rememberScrollState() }
    val zoomLimit = timelineZoomLimit(scroll.viewportSize)
    val pendingOffset = remember(state.projectId, state.activeVideoSequenceId) { mutableStateOf<Float?>(null) }
    val marker = remember(state.projectId, state.activeVideoSequenceId) { mutableStateOf<Long?>(null) }
    val facts = remember(state.clips, state.busy, state.playing, state.draftCount, state.previewBusy) {
        TimelineFacts(state)
    }
    val frame = state.videoTransitionContext?.takeIf { it.revision == state.revision }?.ticksPerFrame?.takeIf { it > 0 }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var navigator by remember(state.projectId, state.activeVideoSequenceId, state.revision) { mutableStateOf(false) }
        val canStep = facts.editable && state.timelineSeekReady && state.duration > 0
        fun zoomTo(next: Float) {
            val width = scroll.viewportSize
            pendingOffset.value = timelinePlayheadOffset(
                playhead.value, state.duration, (width * next).roundToInt(), width,
            ).toFloat()
            zoom = next
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val center = maxWidth >= 540.dp || (focused && maxWidth >= 410.dp)
                val skip = frame != null && (maxWidth >= 634.dp || (focused && maxWidth >= 476.dp))
                val showZoom = maxWidth >= 364.dp && LocalDensity.current.fontScale <= 1.25f || center
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (maxWidth >= 344.dp) 4.dp else 0.dp),
                ) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 44.dp)
                            .hearthTag("craft.video.navigate")
                            .clickable(
                                enabled = !state.busy && !state.playing && state.duration > 0,
                                role = Role.Button, onClickLabel = state.text("Navigate timeline", "التنقل في الخط الزمني", "时间线导航"),
                            ) { navigator = true },
                        verticalArrangement = Arrangement.Center,
                    ) {
                        TimelineReadout(marker, playhead)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("/ ${timelineTime(state.duration)}", style = HearthType.clipLabel,
                                color = HearthColors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (state.duration > 0) HearthIcon(HearthIconName.ChevronDown, null,
                                Modifier.size(14.dp), HearthColors.ember)
                        }
                    }
                    if (skip) HearthIconButton(
                        HearthIconName.FirstFrame, state.text("First frame", "الإطار الأول", "第一帧"),
                        { onAction(CraftAction.Seek(0)) }, Modifier.hearthTag("craft.video.first"),
                        enabled = canStep && state.time > 0,
                    )
                    if (frame != null) TimelineFrameButton(state, frame, false, canStep, onAction)
                    HearthIconButton(
                        if (state.playing) HearthIconName.Pause else HearthIconName.Play,
                        if (state.playing) state.text("Pause", "إيقاف مؤقت", "暂停") else state.text("Play", "تشغيل", "播放"),
                        { onAction(CraftAction.PlayPause) },
                        Modifier.hearthTag("craft.video.play_pause"),
                        enabled = state.playing || canStep,
                        emphasized = true,
                    )
                    if (frame != null) TimelineFrameButton(state, frame, true, canStep, onAction)
                    if (skip && frame != null) {
                        val last = (state.duration - 1).coerceAtLeast(0) / frame * frame
                        HearthIconButton(
                            HearthIconName.LastFrame, state.text("Last frame", "الإطار الأخير", "最后一帧"),
                            { onAction(CraftAction.Seek(last)) }, Modifier.hearthTag("craft.video.last"),
                            enabled = canStep && state.time < last,
                        )
                    }
                    Row(
                        if (center) Modifier.weight(1f) else Modifier,
                        horizontalArrangement = Arrangement.spacedBy(if (this@BoxWithConstraints.maxWidth >= 344.dp) 4.dp else 0.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!focused) {
                            if (state.duration > 0) {
                                HearthIconButton(
                                    HearthIconName.Snap, state.text("Snap", "التقاط", "吸附"),
                                    { snapping = !snapping }, Modifier.hearthTag("craft.video.snap"), selected = snapping,
                                )
                                if (showZoom) {
                                    val next = timelineZoomLevels.firstOrNull { it > zoom && it <= zoomLimit }?.toFloat() ?: 1f
                                    val label = if (next == 1f) state.text("Fit timeline", "ملاءمة الخط الزمني", "适应时间线")
                                        else state.text("Zoom to ${next.toInt()}×", "تكبير ${next.toInt()}×", "缩放至 ${next.toInt()}×")
                                    Box(
                                        Modifier.size(44.dp).background(HearthColors.surface2, HearthShapes.pill)
                                            .hearthTag("craft.video.zoom").clickable(role = Role.Button, onClickLabel = label) { zoomTo(next) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val tenths = (zoom * 10).roundToInt()
                                        val factor = if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
                                        Text("$factor×", style = HearthType.label, color = if (zoom > 1f) HearthColors.ember else HearthColors.textPrimary)
                                    }
                                }
                            }
                            HearthIconButton(HearthIconName.Search, state.text("Tools", "أدوات", "工具"), onTools, enabled = !state.busy)
                        }
                        if (center || focused) HearthIconButton(
                            if (focused) HearthIconName.Close else HearthIconName.Resize,
                            if (focused) state.text("Return to editor", "العودة للمحرر", "返回编辑器")
                            else state.text("Expand player", "توسيع المشغل", "放大播放器"),
                            onTogglePlayer, Modifier.hearthTag("craft.video.player.toggle"),
                            enabled = focused || !state.busy && state.duration > 0 && state.draftCount == 0,
                        )
                    }
                }
            }
        }
        if (navigator) {
            TimelineNavigator(
                state, frame, canStep, zoom, zoomLimit, onDismiss = { navigator = false },
                onZoom = { zoomTo(it); navigator = false },
                onSeek = { navigator = false; onAction(CraftAction.Seek(it)) },
            )
        }
        if (focused && state.duration > 0) {
            val canSeek = craftTimelineCanSeek(state.busy, state.playing, state.draftCount) &&
                state.videoParameterDrafts.isEmpty() && state.stagedTools.none { it in lockedSeekTools }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Canvas(Modifier.fillMaxWidth().height(36.dp)
                    .timelineRuler(state, playhead, canSeek, frame, emptyList(), marker, onAction)) {
                    val progress = ((marker.value ?: playhead.value).toDouble() / state.duration).coerceIn(0.0, 1.0)
                    val x = size.width * progress.toFloat()
                    val y = size.height / 2
                    drawLine(HearthColors.line, Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
                    drawLine(HearthColors.ember, Offset(0f, y), Offset(x, y), 3.dp.toPx())
                    drawCircle(HearthColors.ember, 6.dp.toPx(), Offset(x, y))
                }
            }
        } else if (state.duration > 0) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                CraftTimelineTracks(
                    state, playhead, zoom, scroll, trackHeight, onAction, frame, snapping, marker, pendingOffset,
                    onZoom = { zoom = it },
                )
            }
        } else {
            Text(
                state.text("Add media to start a timeline.", "أضف وسائط لبدء الخط الزمني.", "添加媒体以开始时间线。"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        if (!inspectorOpen && !focused) CraftVideoShortcuts(state, onAction, onCut, onSound)
        if (state.duration > 0 && !state.timelineSeekReady && !state.previewBusy &&
            !state.busy && !state.playing && state.draftCount == 0
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.text("Preview unavailable.", "المعاينة غير متاحة.", "预览不可用。"),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
                HearthButton(
                    state.text("Retry", "أعد المحاولة", "重试"),
                    { onAction(CraftAction.Seek(state.time)) },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
            }
        }
        if (!inspectorOpen && (state.videoParameterDrafts.isNotEmpty() || state.stagedTools.any { it in lockedSeekTools }))
            Text(
                state.text(
                    "Apply or cancel to move the playhead.",
                    "طبّق أو ألغِ لتحريك رأس التشغيل.",
                    "应用或取消后可移动播放头。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
    }
}

@Composable
private fun TimelineFrameButton(
    state: CraftWorkspaceState, frame: Long, forward: Boolean, enabled: Boolean, onAction: (CraftAction) -> Unit,
) {
    val step = craftTimelineFrameStep(state.time, state.duration, frame, forward)
    HearthIconButton(
        if (forward) HearthIconName.NudgeRight else HearthIconName.NudgeLeft,
        if (forward) state.text("Next frame", "الإطار التالي", "下一帧")
        else state.text("Previous frame", "الإطار السابق", "上一帧"),
        { step?.let { onAction(CraftAction.Seek(it)) } },
        Modifier.hearthTag(if (forward) "craft.video.frame.next" else "craft.video.frame.previous"),
        enabled = enabled && step != null,
    )
}

@Composable
private fun TimelineNavigator(
    state: CraftWorkspaceState, frame: Long?, canSeek: Boolean, zoom: Float, zoomLimit: Int,
    onDismiss: () -> Unit, onZoom: (Float) -> Unit, onSeek: (Long) -> Unit,
) {
    HearthSheet(
        state.text("Timeline", "الخط الزمني", "时间线"), onDismiss, state.text("Close", "إغلاق", "关闭"),
        modifier = Modifier.hearthTag("craft.video.navigator"),
    ) {
        Text(state.text("Zoom at playhead", "التكبير حول رأس التشغيل", "以播放头为中心缩放"),
            style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (factor in timelineZoomLevels) {
                if (factor > zoomLimit) break
                val label = if (factor == 1) state.text("Fit timeline", "ملاءمة الخط الزمني", "适应时间线") else "$factor×"
                HearthChoiceChip(label, zoom == factor.toFloat(), { onZoom(factor.toFloat()) })
            }
        }
        if (frame != null && frame > 0 && state.duration > 0) {
            val last = (state.duration - 1) / frame
            val edges = remember(state.clips, state.duration, frame) { timelineMagnets(state.clips, state.duration, frame) }
            val previous = edges.timelineJump(state.time, state.duration, frame, false)
            val next = edges.timelineJump(state.time, state.duration, frame, true)
            @Composable fun jump(label: String, target: Long?) {
                HearthButton(label, { target?.let(onSeek) }, variant = HearthButtonVariant.Secondary,
                    enabled = canSeek && target != null && target != state.time, compact = true)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                jump(state.text("Start", "البداية", "开头"), 0L)
                jump(state.text("Previous cut", "القص السابق", "上个剪辑点"), previous)
                jump(state.text("Next cut", "القص التالي", "下个剪辑点"), next)
                jump(state.text("End", "النهاية", "结尾"), last * frame)
            }
            var input by rememberSaveable(state.time, frame) { mutableStateOf((state.time / frame).toString()) }
            val target = timelineFrameTarget(input, state.duration, frame)
            HearthTextField(
                input, { input = it }, state.text("Frame", "الإطار", "帧"),
                Modifier.fillMaxWidth().hearthTag("craft.video.frame.input"),
                numeric = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = canSeek, supportingText = "0 – $last",
                error = if (target == null) state.text("Enter a frame from 0 to $last", "أدخل إطارًا بين 0 و$last", "输入 0 到 $last 之间的帧号") else null,
            )
            HearthButton(state.text("Go to frame", "انتقل إلى الإطار", "前往指定帧"), { target?.let(onSeek) },
                Modifier.fillMaxWidth(), enabled = canSeek && target != null)
        }
    }
}

/** The secondary clip settings in Cut. */
@Composable
internal fun CraftClipPanel(
    state: CraftWorkspaceState,
    page: CraftCutPage,
    onAction: (CraftAction) -> Unit,
    onPositionClip: (String?) -> Unit,
) {
    val facts = TimelineFacts(state)
    val selected = facts.selected
    val editable = facts.editable
    val clipId = facts.clipId
    if (selected != null && clipId != null) {
        val remove = state.tools.firstOrNull { it.id == "edit.rippleDelete" }
        val isVideo = selected.track.startsWith("V")
        var inspector by rememberSaveable(state.projectId, selected.id, page) { mutableStateOf(page.initialTool) }
        // Follow the actual inspector selection, not its outgoing AnimatedContent.
        if (isVideo && inspector in setOf("position", "scale", "rotation")) {
            DisposableEffect(state.projectId, selected.id) {
                onPositionClip(selected.id)
                onDispose { onPositionClip(null) }
            }
        }
        val options = when {
            !isVideo -> listOf(
                "enabled" to state.text("Enable", "تفعيل", "启用"),
                "unlink" to state.text("Unlink", "فصل الارتباط", "取消链接"),
                "rename" to state.text("Rename", "إعادة تسمية", "重命名"),
            )
            page == CraftCutPage.TRANSFORM -> listOf(
                "scale" to state.text("Scale", "المقياس", "缩放"),
                "position" to state.text("Position", "الموضع", "位置"),
                "rotation" to state.text("Rotation", "التدوير", "旋转"),
                "fit" to state.text("Fit", "ملاءمة", "适应"),
                "flip" to state.text("Flip", "عكس", "翻转"),
                "crop" to state.text("Crop", "قص", "裁剪"),
                "opacity" to state.text("Opacity", "الشفافية", "不透明度"),
            )
            page == CraftCutPage.TIMING || page == CraftCutPage.MOVE -> listOf(
                "speed" to state.text("Speed", "السرعة", "速度"),
                "hold" to state.text("Freeze frame", "تجميد الإطار", "定格"),
                "slip" to state.text("Slip", "إزاحة المصدر", "滑移"),
                "roll" to state.text("Roll cut", "تحريك القطع", "滚动剪切点"),
                "move" to state.text("Move", "نقل", "移动"),
            )
            else -> listOf(
                "transition" to state.text("Transition", "انتقال", "转场"),
                "duplicate" to state.text("Duplicate", "نسخ", "复制"),
                "enabled" to state.text("Enable", "تفعيل", "启用"),
                "unlink" to state.text("Unlink", "فصل الارتباط", "取消链接"),
                "rename" to state.text("Rename", "إعادة تسمية", "重命名"),
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (id, label) ->
                HearthChoiceChip(label, inspector == id, { inspector = id })
            }
        }
        val inspectorFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
        val inspectorFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
        AnimatedContent(
            targetState = inspector,
            transitionSpec = { fadeIn(inspectorFadeIn) togetherWith fadeOut(inspectorFadeOut) },
            label = "clip inspector",
        ) { activeInspector ->
            when (activeInspector) {
                "speed" -> CraftClipSpeedInspector(state, selected, selected.speed, selected.reverse, onAction)
                "opacity" -> CraftVideoOpacityControl(state, selected, selected.opacitySnapshot, onAction)
                "rotation" -> CraftVideoRotationControl(state, selected, selected.rotationSnapshot, onAction)
                "scale" -> CraftVideoScaleControl(state, selected, selected.scaleSnapshot, onAction)
                "fit" -> CraftClipFitInspector(state, selected, onAction)
                "position" -> CraftVideoPositionControl(state, selected, selected.positionSnapshot, onAction)
                "flip" -> CraftVideoFlipControl(state, selected, selected.flipSnapshot, onAction)
                "crop" -> CraftVideoCropControl(state, selected, state.videoCropContext, state.videoCropDraft,
                    compatible = state.draftCount == 0 || (state.draftCount == 1 && state.videoCropDraft != null),
                    onDraft = { onAction(CraftAction.SetVideoCrop(it)) })
                "slip" -> CraftVideoSlipControl(state, selected, state.videoSlipContext, onAction)
                "roll" -> CraftVideoRollControl(state, selected, state.videoRollContext, onAction)
                "move" -> CraftVideoMoveControl(state, selected, state.videoMoveContext, onAction)
                "duplicate" -> CraftVideoDuplicateControl(state, state.videoMoveContext, onAction)
                "transition" -> Column {
                    CraftVideoTransitionControl(state, selected, state.videoTransitionContext, onAction)
                    CraftVideoTransitionRemovalControl(state, state.transitionRemovalContext, onAction)
                }
                "hold" -> CraftClipFrameHoldInspector(state, selected, onAction)
                "enabled" -> CraftClipEnabledInspector(state, selected, selected.enabled, onAction)
                "unlink" -> CraftClipUnlinkInspector(state, selected, onAction)
                "rename" -> CraftClipRenameInspector(state, selected, state.clipRenameContext, onAction)
            }
        }
        if (isVideo && page == CraftCutPage.CLIP) CraftVideoClearControl(state, state.videoMoveContext, onAction)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthButton(
                state.text("Delete clip", "حذف المقطع", "删除剪辑"),
                {
                    val params = buildJsonObject { put("clips", buildJsonArray { add(clipId) }) }
                    onAction(CraftAction.Gesture("edit.rippleDelete", params.toString()))
                },
                enabled = editable && remove?.enabled == true && remove.previewable,
                variant = HearthButtonVariant.Danger,
                compact = true,
            )
            val more = remember(state.tools, state.panel, state.photo) { craftToolsForPanel(state) }
            CraftMoreToolsButton(state, more, onAction)
        }
    }
}

private val lockedSeekTools = setOf(
    CRAFT_VIDEO_TRANSITION_COMMAND, CRAFT_REMOVE_VIDEO_TRANSITION, CRAFT_EDIT_VIDEO_TRANSITION,
    CRAFT_AUDIO_TRACK_COMMAND, CRAFT_AUDIO_FADE_COMMAND, CRAFT_CLIP_GAIN_COMMAND,
    CRAFT_VIDEO_ROLL_COMMAND, CRAFT_VIDEO_TRIM_COMMAND, CRAFT_VIDEO_SLIP_COMMAND, CRAFT_VIDEO_MOVE_COMMAND,
    CRAFT_FRAME_HOLD_COMMAND, CRAFT_CLIP_SPEED_COMMAND, CRAFT_VIDEO_TITLE_COMMAND, CRAFT_VIDEO_STYLED_TITLE_COMMAND,
)

/** Only the readout and playhead drawing need updates between throttled preview requests. */
@Composable
private fun TimelineReadout(marker: State<Long?>, time: State<Long>) {
    val target = marker.value
    Text(timelineTime(target ?: time.value), style = HearthType.numeric,
        color = if (target != null) HearthColors.ember else HearthColors.textPrimary, maxLines = 1)
}

@Composable
private fun CraftTimelineTracks(
    state: CraftWorkspaceState,
    time: State<Long>,
    zoom: Float,
    scroll: ScrollState,
    trackHeight: Dp,
    onAction: (CraftAction) -> Unit,
    frame: Long?,
    snapping: Boolean,
    marker: MutableState<Long?>,
    offsetRequest: MutableState<Float?>,
    onZoom: (Float) -> Unit,
) {
    val trackScroll = key(state.projectId, state.activeVideoSequenceId) { rememberScrollState() }
    // Picture tracks on top, the highest first; sound tracks below, as in other video editors.
    val tracks = remember(state.clips) {
        state.clips.groupBy { it.track }.entries.sortedWith(compareBy(
            { if (it.key.startsWith("V")) 0 else 1 },
            { if (it.key.startsWith("V")) -(it.key.drop(1).toIntOrNull() ?: 0) else (it.key.drop(1).toIntOrNull() ?: 0) },
        ))
    }
    val selectedTrack = remember(tracks) { tracks.indexOfFirst { (_, clips) -> clips.any { it.selected } } }
    val selectedClip = remember(tracks) { tracks.getOrNull(selectedTrack)?.value?.firstOrNull { it.selected }?.id }
    val canSeek = craftTimelineCanSeek(state.busy, state.playing, state.draftCount) && state.videoParameterDrafts.isEmpty() &&
        state.stagedTools.none { it in lockedSeekTools }
    val audioFade = state.audioFadeContext?.takeIf { state.canDragAudioFade(it) }
    val trimEnabled = state.panel == CraftPanel.TIMELINE && !state.photo && state.timelineSeekReady &&
        !state.previewBusy && craftTimelineCanEdit(state.busy, state.playing, state.draftCount)
    val trim = remember(trimEnabled, state.videoTrimContext, state.revision, state.clips, state.tools) {
        state.videoTrimContext?.takeIf {
            trimEnabled && state.tools.any { tool -> tool.id == CRAFT_VIDEO_TRIM_COMMAND && tool.enabled && tool.previewable } &&
                craftVideoTrimPlan(it, state.revision, state.clips, CraftVideoTrimDraft(it.clipId, CraftVideoTrimEdge.START, 1)) != null
        }
    }
    val trimPreview = remember(state.videoTrimContext, state.revision, state.clips, state.stagedTools, state.parameters) {
        val context = state.videoTrimContext
        if (context != null && CRAFT_VIDEO_TRIM_COMMAND in state.stagedTools) {
            craftVideoTrimDraft(state.parameters[CRAFT_VIDEO_TRIM_COMMAND], context.clipId, context.audioPartnerId)?.let {
                craftVideoTrimPlan(context, state.revision, state.clips, it)
            }
        } else null
    }
    val magnets = remember(snapping, state.clips, state.duration, frame) {
        if (snapping) timelineMagnets(state.clips, state.duration, frame) else emptyList()
    }
    val trimMagnets = remember(snapping, state.clips, state.duration, trim, state.time) {
        if (snapping && trim != null) timelineMagnets(state.clips, state.duration, trim.ticksPerFrame, trim, state.time)
        else emptyList()
    }

    // A zoom resizes the scrollable child. Apply its focus offset once the new scroll range exists.
    val currentZoom by rememberUpdatedState(zoom)
    val setZoom by rememberUpdatedState(onZoom)
    var pendingOffset by offsetRequest
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .pointerInput(state.projectId, state.activeVideoSequenceId) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val limit = timelineZoomLimit(size.width).toFloat()
                    var scale = currentZoom.coerceAtMost(limit)
                    var offset: Float? = null
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            event.changes.forEach { it.consume() }
                            // A newly placed second finger has no previous centroid yet.
                            if (event.changes.count { it.pressed && it.previousPressed } < 2) continue
                            val next = (scale * event.calculateZoom()).coerceIn(1f, limit)
                            val previous = event.calculateCentroid(useCurrent = false).x
                            val focus = event.calculateCentroid().x
                            if (next.isFinite() && focus.isFinite() && previous.isFinite() &&
                                (next != scale || focus != previous)) {
                                offset = timelineZoomOffset(offset ?: scroll.value.toFloat(), focus, size.width, scale, next, previous)
                                pendingOffset = offset
                                if (scale != next) setZoom(next)
                                scale = next
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .background(HearthColors.surface1, HearthShapes.field)
            .padding(vertical = 6.dp)
    ) {
        val density = LocalDensity.current
        val rulerHeight = 40.dp
        // The ruler stays above the scrolling lanes. Measure in whole pixels so the selected
        // track, strip requests and actual row positions agree even at fractional densities.
        val visibleHeightPx = with(density) {
            minOf(trackHeight.roundToPx(), constraints.maxHeight - rulerHeight.roundToPx()).coerceAtLeast(0)
        }
        val rowHeightPx = with(density) {
            timelineLaneHeightPx(visibleHeightPx, tracks.size, 48.dp.roundToPx(), 88.dp.roundToPx())
        }
        val rowHeight = with(density) { rowHeightPx.toDp() }
        LaunchedEffect(trackScroll, selectedTrack, selectedClip, visibleHeightPx, rowHeightPx) {
            val target = timelineTrackScroll(selectedTrack, trackScroll.value, rowHeightPx, visibleHeightPx)
            if (target != trackScroll.value) trackScroll.scrollTo(target)
        }
        val boundedZoom = zoom.coerceAtMost(timelineZoomLimit(constraints.maxWidth).toFloat())
        if (boundedZoom != zoom) LaunchedEffect(boundedZoom) {
            pendingOffset = null
            setZoom(boundedZoom)
        }
        val railWidth = maxWidth * boundedZoom
        val pixels = with(LocalDensity.current) { railWidth.roundToPx() }
        val viewport = constraints.maxWidth
        // Pure pans and subpixel scale changes don't change maxValue. Observe the requested
        // offset too, and cancel an obsolete request when the next gesture sample arrives.
        LaunchedEffect(scroll, pendingOffset, pixels, viewport) {
            val offset = pendingOffset ?: return@LaunchedEffect
            snapshotFlow { scroll.maxValue }.first { it == (pixels - viewport).coerceAtLeast(0) }
            pendingOffset = null
            scroll.scrollTo(offset.roundToInt())
        }
        // Follow only on clock changes. Panning and zooming alone must leave the rail in place.
        val duration = state.duration
        val railPixels by rememberUpdatedState(pixels)
        LaunchedEffect(scroll, viewport, duration) {
            snapshotFlow { time.value }.collect { tick ->
                if (railPixels > viewport && pendingOffset == null && marker.value == null && !scroll.isScrollInProgress) {
                    val offset = timelinePlayheadOffset(tick, duration, railPixels, viewport, scroll.value)
                    if (offset != scroll.value) scroll.scrollTo(offset)
                }
            }
        }
        val minTicks = with(LocalDensity.current) { timelineTouchTicks(32.dp.toPx(), pixels, state.duration) }
        val rows = remember(tracks) { tracks.map { it.value } }
        val allowed = state.timelineStripsAllowed()
        val visible by remember(scroll, trackScroll, rows, duration, pixels, viewport, minTicks, visibleHeightPx, rowHeightPx, allowed) {
            derivedStateOf {
                if (!allowed || scroll.isScrollInProgress || trackScroll.isScrollInProgress) emptyList()
                else timelineStripTargets(
                    rows, duration, timelineTouchTicks(scroll.value.toFloat(), pixels, duration),
                    timelineTouchTicks((scroll.value + viewport).toFloat(), pixels, duration),
                    trackScroll.value, trackScroll.value + visibleHeightPx, rowHeightPx, minTicks,
                )
            }
        }
        val dispatch = rememberUpdatedState(onAction)
        LaunchedEffect(state.projectId, state.activeVideoSequenceId, state.revision, visible) {
            dispatch.value(CraftAction.TimelineStrips(visible))
        }
        DisposableEffect(Unit) { onDispose { dispatch.value(CraftAction.TimelineStrips(emptyList())) } }
        val lanes = remember(tracks, duration, state.language) {
            rows.map { clips -> clips.mapNotNull { state.timelineItem(it) } }
        }
        val window by remember(scroll, pixels, viewport) {
            derivedStateOf(structuralEqualityPolicy()) { timelineRenderWindow(pixels, viewport, scroll.value) }
        }
        val editable = craftTimelineCanEdit(state.busy, state.playing, state.draftCount) && !state.previewBusy
        Column(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
            Box(
                Modifier.width(railWidth).height(rulerHeight)
                    .timelineRuler(state, time, canSeek, frame, magnets, marker, onAction)
            ) {
                TimelineRulerMarks(railWidth, duration, magnets, window)
            }
            Column(Modifier.width(railWidth).heightIn(max = trackHeight).verticalScroll(trackScroll)) {
                lanes.forEach { clips ->
                    Box(
                        Modifier.width(railWidth)
                            .height(rowHeight)
                            .background(HearthColors.surface2, HearthShapes.clip)
                    ) {
                        TimelineClipRow(
                            clips, railWidth, state.timelineStrips, trim?.clipId ?: audioFade?.track?.clipId,
                            editable, dispatch, window,
                        )
                        if (trimPreview != null || audioFade != null || trim != null) {
                            for (item in clips) {
                                val clip = item.clip
                                val start = item.interval.start.toFloat()
                                val width = railWidth * (item.interval.end - item.interval.start).toFloat()
                                if (trimPreview != null && (trimPreview.draft.clipId == clip.id ||
                                        state.videoTrimContext?.audioPartnerId == clip.id)) {
                                    val removed = clip.duration - trimPreview.resultDuration
                                    val cutWidth = width * (removed.toDouble() / clip.duration).toFloat()
                                    val cutOffset = if (trimPreview.draft.edge == CraftVideoTrimEdge.START) 0.dp else width - cutWidth
                                    Box(
                                        Modifier.absoluteOffset(x = railWidth * start + cutOffset)
                                            .width(cutWidth).fillMaxHeight().padding(vertical = 2.dp)
                                            .background(HearthColors.background.copy(alpha = .78f))
                                    )
                                }
                                if (audioFade != null && audioFade.track.clipId == clip.id && width >= 112.dp) {
                                    CraftTimelineFadeHandles(
                                        state, audioFade, width, railWidth, onAction,
                                        Modifier.absoluteOffset(x = railWidth * start),
                                    )
                                }
                                if (trim != null && trim.clipId == clip.id && width >= 112.dp) {
                                    CraftTimelineTrimHandles(
                                        state, trim, trimMagnets, width, railWidth, onAction,
                                        Modifier.absoluteOffset(x = railWidth * start),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // One viewport-sized drawing for the ruler and all lanes. Scrolling and pointer
        // movement invalidate just this layer without remeasuring the clips.
        Canvas(Modifier.matchParentSize()) {
            val x = timelineMarkerX(marker.value ?: time.value, duration, pixels, scroll.value)
            if (x < 0f || x >= size.width) return@Canvas
            drawCircle(HearthColors.ember, 4.5.dp.toPx(), Offset(x, 5.dp.toPx()))
            drawLine(HearthColors.ember, Offset(x, 6.dp.toPx()), Offset(x, size.height), 2.dp.toPx())
        }
    }
}

@Composable
private fun TimelineRulerMarks(
    railWidth: Dp, duration: Long, magnets: List<Long>, window: CraftTimelineInterval,
) {
    // Reserve the lower part for edit marks. Labels are display only, never seek input.
    val marks = (railWidth / (84.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 128)
    val segment = railWidth / marks
    val first = (window.start * marks).toInt()
    val limit = kotlin.math.ceil(window.end * marks).toInt()
    for (i in first until limit) key(i) {
        val tick = duration / marks * i + (duration % marks) * i / marks
        Text(
            timelineTime(tick), style = HearthType.clipLabel, color = HearthColors.textSecondary,
            modifier = Modifier.absoluteOffset(x = segment * i).width(segment).padding(start = 7.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Canvas(Modifier.fillMaxSize()) {
        for (i in first..limit) {
            val x = size.width * i / marks
            drawLine(
                HearthColors.textTertiary,
                Offset(x, size.height * .6f),
                Offset(x, size.height),
                strokeWidth = 1.dp.toPx(),
            )
        }
        val left = magnets.binarySearch((duration * window.start).toLong())
        val right = magnets.binarySearch((duration * window.end).toLong())
        val from = if (left < 0) -left - 1 else left
        val end = if (right < 0) -right - 1 else right + 1
        for (i in from until end) {
            val x = size.width * (magnets[i].toDouble() / duration).toFloat()
            drawLine(
                HearthColors.ember.copy(alpha = .65f),
                Offset(x, size.height * .76f), Offset(x, size.height),
                strokeWidth = 2.dp.toPx(),
            )
        }
    }
}

private class TimelineClipItem(
    val clip: CraftClip,
    val interval: CraftTimelineInterval,
    val title: String,
    val description: String,
)

private fun CraftWorkspaceState.timelineItem(clip: CraftClip): TimelineClipItem? {
    val interval = craftTimelineInterval(clip.start, clip.duration, duration) ?: return null
    val label = videoClipLabel(clip)
    val start = timelineTime(clip.start)
    val length = timelineTime(clip.duration)
    val track = clip.track
    return TimelineClipItem(
        clip, interval, "$track  $label",
        text(
            "$track, $label, starts $start, duration $length",
            "$track، $label، يبدأ $start، المدة $length",
            "$track，$label，开始 $start，时长 $length",
        ),
    )
}

/** No playhead or preview state here. A new playback frame can skip the whole row. */
@Composable
private fun TimelineClipRow(
    clips: List<TimelineClipItem>, railWidth: Dp, strips: Map<String, ImageBitmap>,
    handleId: String?, editable: Boolean, dispatch: State<(CraftAction) -> Unit>, window: CraftTimelineInterval,
) {
    val haptic = LocalHapticFeedback.current
    for (item in clips) {
        if (item.interval.end <= window.start || item.interval.start >= window.end) continue
        key(item.clip.id) {
            TimelineClip(item, railWidth, strips[item.clip.id], handleId, editable, window) {
                haptic.hearthTick()
                dispatch.value(CraftAction.SelectClip(item.clip.id))
            }
        }
    }
}

@Composable
private fun TimelineClip(
    item: TimelineClipItem, railWidth: Dp, strip: ImageBitmap?, handleId: String?, editable: Boolean,
    window: CraftTimelineInterval, selectClip: () -> Unit,
) {
    val clip = item.clip
    val interval = item.interval
    val start = interval.start.toFloat()
    val width = railWidth * (interval.end - interval.start).toFloat()
    val isAudio = clip.track.startsWith("A")
    val clipFill by animateColorAsState(
        when {
            clip.selected -> HearthColors.ember.copy(alpha = .28f)
            isAudio -> HearthColors.audioFill
            else -> HearthColors.videoFill
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "clip fill",
    )
    val clipBorder by animateColorAsState(
        when {
            clip.selected -> HearthColors.ember
            isAudio -> HearthColors.audio.copy(alpha = .55f)
            else -> HearthColors.video.copy(alpha = .55f)
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "clip border",
    )
    Box(
        Modifier.absoluteOffset(x = railWidth * start)
            .width(width)
            .fillMaxHeight()
            .padding(top = 2.dp, bottom = 2.dp, end = 2.dp)
            .background(clipFill, HearthShapes.clip)
            .border(if (clip.selected) 1.5.dp else 1.dp, clipBorder, HearthShapes.clip)
            .semantics(mergeDescendants = true) {
                contentDescription = item.description
                this.selected = clip.selected
            }
            .clickable(enabled = editable, role = Role.Button, onClick = selectClip)
    ) {
        TimelineClipContent(
            item.title,
            strip, isAudio, handleId == clip.id && width >= 112.dp, interval, window,
        )
    }
}

/** Imported media is stored under a generated name; such a name says nothing, so it is not shown. */
internal fun readableClipName(name: String): String {
    val stem = name.substringBeforeLast('.')
    return if (stem.length >= 16 && stem.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == '-' }) "" else name
}

fun CraftWorkspaceState.videoClipLabel(clip: CraftClip): String {
    readableClipName(clip.name).takeIf { it.isNotBlank() }?.let { return it }
    val kind = when {
        clip.track.startsWith("A") -> text("Audio", "صوت", "音频")
        clip.track != "V1" -> text("Overlay", "تراكب", "叠加")
        else -> text("Clip", "مقطع", "剪辑")
    }
    val extension = clip.name.substringAfterLast('.', "").takeIf { ext ->
        ext.length in 1..8 && ext.all { it.isLetterOrDigit() }
    }
    return if (extension == null) kind else "$kind · ${extension.uppercase()}"
}

internal fun timelineTime(ticks: Long): String {
    val totalHundredths = ticks.coerceAtLeast(0) / (TICKS / 100)
    val minutes = totalHundredths / 6000
    val seconds = (totalHundredths / 100) % 60
    val hundredths = totalHundredths % 100
    return "$minutes:${seconds.toString().padStart(2, '0')}.${hundredths.toString().padStart(2, '0')}"
}
