package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

internal enum class VideoGradePage(val en: String, val ar: String, val zh: String) {
    FILM("Film", "فيلم", "胶片"),
    MOTION("Motion", "حركة", "运动"),
    KEYFRAMES("Keyframes", "إطارات رئيسية", "关键帧"),
    LIGHT("Light", "الإضاءة", "光线"),
    COLOR("Color", "اللون", "色彩"),
    HSL("HSL", "لون محدد", "HSL"),
    EFFECTS("Effects", "المؤثرات", "效果"),
    STACK("Stack", "الطبقات", "效果堆栈"),
    DETAIL("Detail", "التفاصيل", "细节"),
    LEVELS("Levels", "المستويات", "色阶"),
    FADE("Fade", "تلاشٍ", "淡化"),
    BLEND("Blend", "مزج", "混合"),
    ZOOM("Zoom", "تكبير", "缩放"),
    PAN("Pan", "تحريك", "平移"),
}

@Composable
internal fun CraftVideoLookStudio(state: CraftWorkspaceState, clip: CraftClip?, onAction: (CraftAction) -> Unit) {
    var page by rememberSaveable(state.projectId, state.activeVideoSequenceId) { mutableStateOf(VideoGradePage.FILM) }
    val draft = state.videoGradeDraft
    val ready = !state.busy && !state.playing && state.timelineSeekReady && state.draftCount == 0
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (item in VideoGradePage.entries) {
            HearthChoiceChip(state.text(item.en, item.ar, item.zh), page == item, { page = item },
                Modifier.hearthTag("craft.grade.${item.name.lowercase()}"))
        }
    }
    if (page == VideoGradePage.EFFECTS) {
        CraftVideoLookGallery(state, onAction)
        return
    }
    if (clip == null || !clip.track.startsWith("V") || state.clips.count { it.selected } != 1) {
        val candidates = state.clips.filter { it.track.startsWith("V") && it.enabled == true &&
            it.trackLocked == false && it.trackEnabled == true && craftVideoClipContains(it.start, it.duration, state.time) }
        Text(state.text("Select a video clip to edit its look.", "اختر مقطع فيديو لتعديل مظهره.", "选择视频剪辑以调整外观。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            candidates.forEach { target ->
                HearthButton("${target.track} · ${state.videoClipLabel(target).take(26)}", { onAction(CraftAction.SelectClip(target.id)) },
                    enabled = ready, variant = HearthButtonVariant.Secondary, compact = true)
            }
        }
        return
    }
    if (!craftVideoClipContains(clip.start, clip.duration, state.time) && clip.start >= 0 && clip.duration > 0 &&
        clip.start <= Long.MAX_VALUE - clip.duration) {
        HearthButton(state.text("Go to selected clip", "انتقل إلى المقطع المحدد", "跳至所选剪辑"),
            { onAction(CraftAction.Seek(clip.start + clip.duration / 2)) }, enabled = ready,
            variant = HearthButtonVariant.Secondary, compact = true)
        return
    }
    if (page == VideoGradePage.STACK) {
        CraftVideoEffectStackControl(state, state.videoEffectStackContext, onAction)
        return
    }
    val source = when (page) {
        VideoGradePage.MOTION, VideoGradePage.ZOOM -> state.videoGradeContext?.zoom?.source
        VideoGradePage.KEYFRAMES -> state.videoGradeContext?.keyframeSource
        VideoGradePage.PAN -> state.videoGradeContext?.pan?.source
        VideoGradePage.FADE -> state.videoGradeContext?.fade?.source
        else -> null
    }
    if (source != null && draft == null) {
        val sample = source.trim.motionReviewTick()
        val frame = source.trim.ticksPerFrame
        if (sample != null && page == VideoGradePage.FADE) {
            // The preview must land inside the changed span, even for two-frame fades.
            val nearStart = clip.start + frame
            val nearEnd = clip.start + clip.duration - 2 * frame
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                HearthButton(state.text("Preview start", "معاينة البداية", "预览片头"),
                    { onAction(CraftAction.Seek(nearStart)) }, Modifier.hearthTag("craft.grade.fade.start"),
                    enabled = ready && !state.previewBusy && state.time != nearStart,
                    variant = HearthButtonVariant.Secondary, compact = true)
                HearthButton(state.text("Preview end", "معاينة النهاية", "预览片尾"),
                    { onAction(CraftAction.Seek(nearEnd)) }, Modifier.hearthTag("craft.grade.fade.end"),
                    enabled = ready && !state.previewBusy && state.time != nearEnd,
                    variant = HearthButtonVariant.Secondary, compact = true)
            }
        }
        if (sample != null && (state.time % frame != 0L || state.time <= clip.start ||
                state.time >= clip.start + clip.duration - frame)) {
            if (page != VideoGradePage.FADE) {
                HearthButton(
                    state.text("Go to middle frame", "انتقل إلى الإطار الأوسط", "跳到中间帧"),
                    { onAction(CraftAction.Seek(sample)) }, Modifier.hearthTag("craft.grade.motion.review"),
                    enabled = ready && !state.previewBusy, compact = true,
                )
            }
            Text(state.text("Preview the change between the two keyframes.", "عاين التغيير بين الإطارين الرئيسيين.", "在两个关键帧之间预览变化。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            return
        }
    }
    CraftVideoGradeControl(state, clip, state.videoGradeContext, draft, page,
        compatible = state.draftCount == 0 || (state.draftCount == 1 && draft != null),
        onDraft = { onAction(CraftAction.SetVideoGrade(it)) })
}

internal fun CraftVideoGradeDraft.resetPage(page: VideoGradePage): CraftVideoGradeDraft = when (page) {
    VideoGradePage.FILM -> copy(look = 0, lookStrength = 100, fadedFilm = 0)
    VideoGradePage.KEYFRAMES -> copy(keyframes = emptyList(), reviewKey = -1)
    VideoGradePage.MOTION -> copy(zoom = CraftVideoZoom.NONE, zoomAmount = 0, panX = 0, panY = 0)
    VideoGradePage.LIGHT -> copy(exposureTenths = 0, brightness = 0, contrast = 0, highlights = 0, shadows = 0, whites = 0, blacks = 0)
    VideoGradePage.COLOR -> copy(temperature = 0, tint = 0, saturation = 100, vibrance = 0, blackAndWhite = false, invert = 0)
    VideoGradePage.HSL -> copy(hsl = null)
    VideoGradePage.DETAIL -> copy(sharpen = 0, blur = 0, noise = 0, vignette = 0)
    VideoGradePage.LEVELS -> copy(inputBlack = 0, inputWhite = 255, outputBlack = 0, outputWhite = 255, levelGamma = 100)
    VideoGradePage.FADE -> copy(fade = CraftVideoFade.NONE, fadeIntervals = 0)
    VideoGradePage.BLEND -> copy(blendMode = null)
    VideoGradePage.ZOOM -> copy(zoom = CraftVideoZoom.NONE, zoomAmount = 0)
    VideoGradePage.PAN -> copy(panX = 0, panY = 0)
    VideoGradePage.EFFECTS, VideoGradePage.STACK -> this
}

private data class GradeAxis(
    val name: String, val value: Int, val range: IntRange = -100..100,
    val unit: String = "", val change: (Int) -> Unit,
)

/** One ruler at a time so the parameter and its preview fit together on a phone. */
@Composable
private fun GradeRuler(state: CraftWorkspaceState, axes: List<GradeAxis>, enabled: Boolean) {
    var index by remember { mutableIntStateOf(0) }
    val axis = axes[index]
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        axes.forEachIndexed { i, a ->
            HearthChoiceChip(a.name, index == i, { index = i })
        }
    }
    val divisor = if (axis.unit == " EV") 10f else 1f
    val shown = if (divisor == 1f) axis.value.toString() else (axis.value / divisor).toString()
    key(index) {
        HearthRulerSlider(axis.value / divisor, { raw ->
            if (raw.isFinite()) axis.change((raw * divisor).roundToInt().coerceIn(axis.range))
        }, axis.name, shown + axis.unit, range = (axis.range.first / divisor)..(axis.range.last / divisor),
            step = 1f / divisor, enabled = enabled)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (step in listOf(-1, 1)) {
            val delta = if (divisor == 10f) "0.1" else "1"
            HearthButton((if (step < 0) "−" else "+") + delta + axis.unit, { axis.change(axis.value + step) },
                enabled = enabled && axis.value + step in axis.range, compact = true, variant = HearthButtonVariant.Quiet)
        }
    }
}

@Composable
internal fun VideoGradeAdjustments(
    state: CraftWorkspaceState,
    value: CraftVideoGradeDraft,
    page: VideoGradePage,
    enabled: Boolean,
    update: (CraftVideoGradeDraft) -> Unit,
) = with(state) {
    val axes = when (page) {
        VideoGradePage.LIGHT -> listOf(
            GradeAxis(text("Exposure", "التعريض", "曝光"), value.exposureTenths, -50..50, " EV") { update(value.copy(exposureTenths = it)) },
            GradeAxis(text("Brightness", "السطوع", "亮度"), value.brightness) { update(value.copy(brightness = it)) },
            GradeAxis(text("Contrast", "التباين", "对比度"), value.contrast) { update(value.copy(contrast = it)) },
            GradeAxis(text("Highlights", "الإضاءات", "高光"), value.highlights) { update(value.copy(highlights = it)) },
            GradeAxis(text("Shadows", "الظلال", "阴影"), value.shadows) { update(value.copy(shadows = it)) },
            GradeAxis(text("Whites", "الدرجات البيضاء", "白色色阶"), value.whites) { update(value.copy(whites = it)) },
            GradeAxis(text("Blacks", "الدرجات السوداء", "黑色色阶"), value.blacks) { update(value.copy(blacks = it)) },
        )
        VideoGradePage.COLOR -> listOf(
            GradeAxis(text("Temperature", "حرارة اللون", "色温"), value.temperature) { update(value.copy(temperature = it)) },
            GradeAxis(text("Tint", "الصبغة", "色调"), value.tint) { update(value.copy(tint = it)) },
            GradeAxis(text("Saturation", "التشبع", "饱和度"), value.saturation, 0..200, "%") { update(value.copy(saturation = it)) },
            GradeAxis(text("Vibrance", "حيوية الألوان", "自然饱和度"), value.vibrance) { update(value.copy(vibrance = it)) },
            GradeAxis(text("Invert", "عكس الألوان", "反相"), value.invert, 0..100, "%") { update(value.copy(invert = it)) },
        )
        VideoGradePage.DETAIL -> listOf(
            GradeAxis(text("Sharpen", "زيادة الحدة", "锐化"), value.sharpen, 0..100) { update(value.copy(sharpen = it)) },
            GradeAxis(text("Gaussian blur", "تمويه غاوسي", "高斯模糊"), value.blur, 0..100) { update(value.copy(blur = it)) },
            GradeAxis(text("Vignette", "تعتيم الأطراف", "暗角"), value.vignette) { update(value.copy(vignette = it)) },
            GradeAxis(text("Grain", "حبيبات", "颗粒"), value.noise, 0..100, "%") { update(value.copy(noise = it)) },
        )
        VideoGradePage.LEVELS -> listOf(
            GradeAxis(text("Input black", "أسود الإدخال", "输入黑场"), value.inputBlack, 0..254) { update(value.copy(inputBlack = it.coerceAtMost(value.inputWhite - 1))) },
            GradeAxis(text("Input white", "أبيض الإدخال", "输入白场"), value.inputWhite, 1..255) { update(value.copy(inputWhite = it.coerceAtLeast(value.inputBlack + 1))) },
            GradeAxis(text("Midtones", "الدرجات المتوسطة", "中间调"), value.levelGamma, 10..300, "%") { update(value.copy(levelGamma = it)) },
            GradeAxis(text("Output black", "أسود الإخراج", "输出黑场"), value.outputBlack, 0..255) { update(value.copy(outputBlack = it)) },
            GradeAxis(text("Output white", "أبيض الإخراج", "输出白场"), value.outputWhite, 0..255) { update(value.copy(outputWhite = it)) },
        )
        else -> emptyList()
    }
    if (axes.isNotEmpty()) key(page, value.clipId) { GradeRuler(state, axes, enabled) }
    if (page == VideoGradePage.COLOR) {
        HearthChoiceChip(text("Black & white", "أبيض وأسود", "黑白"), value.blackAndWhite,
            { update(value.copy(blackAndWhite = !value.blackAndWhite)) }, enabled = enabled)
    }
    if (page == VideoGradePage.DETAIL && value.noise != 0) {
        Text(text("Grain varies with frame and export size.", "يتغير التحبب حسب الإطار وحجم التصدير.", "颗粒随帧和导出尺寸变化。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

@Composable
internal fun VideoGradeHsl(
    state: CraftWorkspaceState,
    value: CraftVideoGradeDraft,
    enabled: Boolean,
    update: (CraftVideoGradeDraft) -> Unit,
) = with(state) {
    var center by remember(projectId, activeVideoSequenceId, value.clipId, revision, value.hsl != null) { mutableIntStateOf(value.hsl?.hue ?: 0) }
    var radius by remember(projectId, activeVideoSequenceId, value.clipId, revision, value.hsl != null) { mutableIntStateOf(value.hsl?.radius ?: 30) }
    val band = value.hsl ?: CraftVideoHsl(hue = center, radius = radius)
    fun adjust(next: CraftVideoHsl) {
        if (!enabled) return
        center = next.hue
        radius = next.radius
        if (next.active || value.hsl != null) update(value.copy(hsl = next.takeIf { it.active }))
    }
    val centers = listOf(
        0 to text("Red", "أحمر", "红"), 30 to text("Orange", "برتقالي", "橙"),
        60 to text("Yellow", "أصفر", "黄"), 120 to text("Green", "أخضر", "绿"),
        180 to text("Cyan", "سماوي", "青"), 240 to text("Blue", "أزرق", "蓝"),
        270 to text("Purple", "بنفسجي", "紫"), 300 to text("Magenta", "أرجواني", "品红"),
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        centers.forEach { (hue, label) ->
            HearthChoiceChip(label, band.hue % 360 == hue, { adjust(band.copy(hue = hue)) }, enabled = enabled)
        }
    }
    GradeRuler(state, listOf(
        GradeAxis(text("Hue shift", "إزاحة اللون", "色相偏移"), band.shift, -180..180, "°") { adjust(band.copy(shift = it)) },
        GradeAxis(text("Saturation", "التشبع", "饱和度"), band.saturation, 0..200, "%") { adjust(band.copy(saturation = it)) },
        GradeAxis(text("Center", "المركز", "中心色相"), band.hue, 0..360, "°") { adjust(band.copy(hue = it)) },
        GradeAxis(text("Range", "النطاق", "范围"), band.radius, 1..180, "°") { adjust(band.copy(radius = it)) },
        GradeAxis(text("Temperature", "حرارة اللون", "色温"), band.temperature) { adjust(band.copy(temperature = it)) },
        GradeAxis(text("Tint", "الصبغة", "色调"), band.tint) { adjust(band.copy(tint = it)) },
    ), enabled)
    Text(text("One range per adjustment. Apply before grading another color.",
        "نطاق واحد لكل تعديل. طبّق التعديل قبل تغيير لون آخر.", "一次调整一个色域。请先应用，再调整其他颜色。"),
        style = HearthType.caption, color = HearthColors.textSecondary)
}

@Composable
internal fun VideoGradeKeyframeControl(
    state: CraftWorkspaceState,
    context: CraftVideoGradeContext?,
    value: CraftVideoGradeDraft,
    enabled: Boolean,
    update: (CraftVideoGradeDraft) -> Unit,
) = with(state) {
    val source = context?.keyframeSource
    val canZoom = craftVideoZoomValid(context, revision, clips, time)
    val canPan = craftVideoPanValid(context, revision, clips, time)
    val canFade = value.fade == CraftVideoFade.NONE && craftVideoFadeValid(context, revision, clips, time)
    val rotation = context?.rotationOffsets(revision, clips, time)
    if (source == null || !(canZoom || canPan || canFade || rotation != null)) {
        Text(text("Choose a normal-speed movie with a static motion or opacity setting and no transitions. Clear any draft fade to key opacity.",
            "اختر فيديو بالسرعة العادية بحركة أو عتامة ثابتة ودون انتقالات. أزل التلاشي المؤقت لتحريك العتامة.",
            "请选择无转场的正常速度视频，且运动或不透明度为静态。请先清除淡化草稿再调整不透明度关键帧。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        return@with
    }
    val trim = source.trim
    val at = (time - trim.start) / trim.ticksPerFrame
    val path = value.withEditableKeys(trim.duration / trim.ticksPerFrame - 1)
    val keys = path.keyframes
    val selected = path.reviewKey.takeIf { it in keys.indices } ?: keys.lastIndex
    val pose = keys[selected]
    val insert = path.insertKey(at)
    val removed = path.removeKey()
    fun edit(next: CraftVideoGradeKeyframe) {
        val changed = keys.mapIndexed { index, key -> if (index == selected) next else key }
        update(path.copy(keyframes = changed, reviewKey = selected))
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        keys.forEachIndexed { index, key ->
            val name = when (index) {
                0 -> text("Start", "البداية", "起点")
                keys.lastIndex -> text("End", "النهاية", "终点")
                else -> text("Frame ${key.frame}", "إطار ${key.frame}", "第 ${key.frame} 帧")
            }
            HearthChoiceChip(name, selected == index, { update(path.copy(reviewKey = index)) },
                Modifier.hearthTag("craft.grade.key.$index"), enabled = enabled)
        }
        HearthButton(text("+ Key", "+ إطار", "+ 关键帧"), { insert?.let(update) },
            Modifier.hearthTag("craft.grade.key.add"), enabled = enabled && insert != null,
            compact = true, variant = HearthButtonVariant.Secondary)
        if (removed != null) HearthButton(text("Remove", "إزالة", "移除"), { update(removed) },
            Modifier.hearthTag("craft.grade.key.remove"), enabled = enabled, compact = true, variant = HearthButtonVariant.Quiet)
    }
    val axes = buildList {
        if (canZoom) add(GradeAxis(text("Scale Δ", "فرق المقياس", "缩放变化"), pose.zoom, -50..50, "%") { edit(pose.copy(zoom = it)) })
        if (canPan) {
            add(GradeAxis("X", pose.x, -200..200, " px") { edit(pose.copy(x = it)) })
            add(GradeAxis("Y", pose.y, -200..200, " px") { edit(pose.copy(y = it)) })
        }
        if (rotation != null) add(GradeAxis(text("Rotate", "دوران", "旋转"), pose.rotation, rotation, "°") {
            edit(pose.copy(rotation = it))
        })
        if (canFade) add(GradeAxis(text("Opacity ×", "العتامة ×", "不透明度 ×"), pose.opacity, 0..100, "%") {
            edit(pose.copy(opacity = it))
        })
        if (selected in 1 until keys.lastIndex) {
            val min = keys[selected - 1].frame + 1
            val max = keys[selected + 1].frame - 1
            // A float ruler cannot distinguish every adjacent integer beyond 2^24.
            if (min < max && max <= 16_777_216L) add(GradeAxis(
                text("Frame", "الإطار", "帧"), pose.frame.toInt(), min.toInt()..max.toInt(),
            ) { edit(pose.copy(frame = it.toLong())) })
        }
    }
    key(value.clipId, axes.map { it.name }) { GradeRuler(state, axes, enabled) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        HearthButton(text("Preview playhead · ${at}f", "معاينة المؤشر · $at", "预览播放头 · ${at}f"),
            { update(path.copy(reviewKey = -1)) }, Modifier.hearthTag("craft.grade.key.playhead"),
            enabled = enabled && path.reviewKey != -1, compact = true, variant = HearthButtonVariant.Secondary)
        if (insert != null) {
            val frame = insert.keyframes[insert.reviewKey].frame
            Text(text("+ Key copies to ${frame}f", "+ إطار ينسخ إلى $frame", "+ 关键帧复制到第 $frame 帧"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
    Text(text("Offsets use the saved clip. Add up to six keys. Apply and play to see the full move.",
        "تتبع الإزاحات قيم المقطع المحفوظ. أضف حتى ستة إطارات رئيسية، ثم طبّق وشغّل لمشاهدة الحركة.",
        "以已保存的剪辑为基准。最多六个关键帧，应用后播放可查看完整运动。"),
        style = HearthType.caption, color = HearthColors.textSecondary)
}
