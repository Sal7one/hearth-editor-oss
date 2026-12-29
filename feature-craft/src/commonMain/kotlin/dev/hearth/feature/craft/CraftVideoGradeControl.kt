package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Optional host-owned local model and native preview browser. */
val LocalFilmLookBrowser = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Grouped native effect preview; the owner must bind and revalidate the complete draft. */
@Composable
internal fun CraftVideoGradeControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftVideoGradeContext?,
    draft: CraftVideoGradeDraft?,
    page: VideoGradePage,
    compatible: Boolean,
    onDraft: (CraftVideoGradeDraft?) -> Unit,
) {
    val validDraft = draft == null || craftVideoGradePlan(context, state.revision, state.clips, state.time, draft) != null
    val value = draft?.takeIf { validDraft } ?: CraftVideoGradeDraft(clip.id)
    val add = state.tools.firstOrNull { it.id == "effects.apply" }
    val set = state.tools.firstOrNull { it.id == "effects.setParam" }
    val toolsReady = add?.let { it.enabled && it.previewable } == true && set?.let { it.enabled && it.previewable } == true
    val targetReady = craftVideoGradePlan(context, state.revision, state.clips, state.time,
        CraftVideoGradeDraft(clip.id, brightness = 1)) != null
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        compatible && validDraft && toolsReady && targetReady
    fun update(next: CraftVideoGradeDraft) {
        if (!enabled) return
        if (next == CraftVideoGradeDraft(clip.id)) onDraft(null)
        else if (craftVideoGradePlan(context, state.revision, state.clips, state.time, next) != null) onDraft(next)
    }
    Column(Modifier.fillMaxWidth()) {
        val keyConflict = value.keyframes.isNotEmpty() && when (page) {
            VideoGradePage.MOTION, VideoGradePage.ZOOM, VideoGradePage.PAN -> true
            VideoGradePage.FADE -> value.keyframes.any { it.opacity != 100 }
            else -> false
        }
        if (keyConflict) {
            Text(state.text("Edit this movement in Keyframes, or reset the keyframes first.",
                "عدّل الحركة في الإطارات الرئيسية أو أعد ضبطها أولاً.", "请在关键帧中编辑，或先重置关键帧。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(state.text("Reset keyframes", "إعادة ضبط الإطارات الرئيسية", "重置关键帧"),
                { update(value.resetPage(VideoGradePage.KEYFRAMES)) }, enabled = enabled,
                compact = true, variant = HearthButtonVariant.Secondary)
        } else when (page) {
            VideoGradePage.KEYFRAMES -> VideoGradeKeyframeControl(state, context, value, enabled, ::update)
            VideoGradePage.LIGHT, VideoGradePage.COLOR, VideoGradePage.DETAIL, VideoGradePage.LEVELS ->
                VideoGradeAdjustments(state, value, page, enabled, ::update)
            VideoGradePage.HSL -> VideoGradeHsl(state, value, enabled, ::update)
            VideoGradePage.EFFECTS, VideoGradePage.STACK -> Unit
            VideoGradePage.FILM -> {
                val lookNames = listOf(
                    state.text("None", "بدون", "无"),
                    state.text("Teal & orange", "تركوازي وبرتقالي", "青橙"),
                    state.text("Warm film", "فيلم دافئ", "暖色胶片"),
                    state.text("Cool blue", "أزرق بارد", "冷蓝"),
                    state.text("Bleach bypass", "تجاوز التبييض", "漂白跳过"),
                    state.text("Faded matte", "باهت ومطفي", "褪色哑光"),
                    state.text("Monochrome", "أحادي اللون", "单色"),
                    state.text("Golden hour", "الساعة الذهبية", "黄金时刻"),
                    state.text("Night", "ليلي", "夜晚"),
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    LocalFilmLookBrowser.current?.let { browse ->
                        HearthButton(state.text("Presets", "قوالب", "预设"), browse,
                            Modifier.hearthTag("craft.grade.presets"), icon = HearthIconName.Sparkles, compact = true,
                            enabled = enabled && draft == null)
                    }
                    lookNames.forEachIndexed { index, name ->
                        HearthChoiceChip(name, value.look == index, {
                            val strength = if (index == 0 || value.lookStrength == 0) 100 else value.lookStrength
                            update(value.copy(look = index, lookStrength = strength))
                        }, Modifier.hearthTag("craft.grade.film.$index"), enabled = enabled)
                    }
                }
                HearthRulerSlider(value.lookStrength.toFloat(), { raw ->
                    if (raw.isFinite()) update(value.copy(lookStrength = raw.roundToInt().coerceIn(0, 200)))
                }, state.text("Look strength", "قوة المظهر", "风格强度"), "${value.lookStrength}%",
                    range = 0f..200f, step = 1f, enabled = enabled && value.look != 0)
                HearthRulerSlider(value.fadedFilm.toFloat(), { raw ->
                    if (raw.isFinite()) update(value.copy(fadedFilm = raw.roundToInt().coerceIn(0, 100)))
                }, state.text("Faded film", "بهتان الفيلم", "胶片褪色"), "${value.fadedFilm}%",
                    range = 0f..100f, step = 1f, enabled = enabled)
            }
            VideoGradePage.MOTION -> {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    for (preset in VideoCameraPreset.entries) {
                        val next = preset.applyTo(value, state.width, state.height)
                        val valid = next == CraftVideoGradeDraft(clip.id) ||
                            craftVideoGradePlan(context, state.revision, state.clips, state.time, next) != null
                        HearthChoiceChip(
                            state.text(preset.en, preset.ar, preset.zh), next == value, { update(next) },
                            Modifier.hearthTag("craft.grade.motion.${preset.name.lowercase()}"), enabled = enabled && valid,
                        )
                    }
                }
                Text(if (context?.zoom == null) state.text(
                    "Choose a normal-speed movie without transitions or animated scale.",
                    "اختر فيديو بسرعة عادية دون انتقالات أو تحجيم متحرك.", "请选择无转场、未设置缩放动画的正常速度视频。")
                else state.text(
                    "Preview one frame. Apply and play to see the move across the clip. Audio stays in sync.",
                    "عاين إطاراً واحداً، ثم طبّق وشغّل لرؤية الحركة عبر المقطع. يظل الصوت متزامنًا.",
                    "预览单帧。应用后播放以查看整段运动，音频保持同步。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
            VideoGradePage.FADE -> {
                val fadeAvailable = craftVideoFadeValid(context, state.revision, state.clips, state.time)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    CraftVideoFade.entries.forEach { fade ->
                        val name = when (fade) {
                            CraftVideoFade.NONE -> state.text("None", "بدون", "无")
                            CraftVideoFade.IN -> state.text("Fade in", "ظهور تدريجي", "淡入")
                            CraftVideoFade.OUT -> state.text("Fade out", "اختفاء تدريجي", "淡出")
                        }
                        val timing = if (fade == CraftVideoFade.NONE) null else craftVideoFadeTiming(context, state.revision, state.clips, state.time, fade, value.fadeIntervals)
                        HearthChoiceChip(name, value.fade == fade, { update(value.copy(fade = fade, fadeIntervals = if (fade == CraftVideoFade.NONE) 0 else value.fadeIntervals)) },
                            enabled = enabled && (fade == CraftVideoFade.NONE || timing != null))
                    }
                }
                if (value.fade != CraftVideoFade.NONE) {
                    Text(state.text("Fade length", "مدة التلاشي", "淡化时长"), style = HearthType.caption, color = HearthColors.textSecondary)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        listOf(0, 2, 4, 8, 12, 24, 48, 120, 300).forEach { intervals ->
                            val timing = craftVideoFadeTiming(context, state.revision, state.clips, state.time, value.fade, intervals)
                            val label = if (intervals == 0) state.text("Entire clip", "المقطع كاملاً", "整个剪辑") else "${intervals}f"
                            HearthChoiceChip(label, value.fadeIntervals == intervals,
                                { update(value.copy(fadeIntervals = intervals)) }, enabled = enabled && timing != null)
                        }
                    }
                }
                Text(state.text("Fade length counts frame intervals. Audio is unchanged. Preview compares one frame inside the changing portion; to move the playhead, apply or cancel first.",
                    "تُحسب مدة التلاشي بفواصل الإطارات ولا يتغير الصوت. تقارن المعاينة إطاراً ضمن الجزء المتغير؛ طبّق أو ألغِ أولاً لنقل المؤشر.",
                    "淡化时长以帧间隔计，音频不变。预览比较变化范围内的一帧；移动播放头前请先应用或取消。"), style = HearthType.caption, color = HearthColors.textSecondary)
                if (!fadeAvailable) Text(state.text("Choose one normal-speed movie with a known source range and static, unmasked opacity. Its track must have no transitions. Place the playhead between the first and last frames.",
                    "اختر مقطع فيديو واحداً بسرعة عادية ومصدر معروف وعتامة ثابتة بلا قناع، على مسار بلا انتقالات. ضع المؤشر بين الإطار الأول والأخير.",
                    "请选择一个正常速度、源范围已知且不透明度静态无蒙版的视频，其轨道不能有转场。播放头须位于首尾帧之间。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
            VideoGradePage.BLEND -> {
                val saved = context?.blendMode
                val active = value.blendMode?.nativeIndex ?: saved
                if (saved != null && CraftVideoBlendMode.entries.none { it.nativeIndex == saved }) {
                    Text(state.text("Other saved blend mode", "نمط مزج محفوظ آخر", "其他已保存的混合模式") + " · #$saved",
                        style = HearthType.caption, color = HearthColors.textSecondary)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    CraftVideoBlendMode.entries.forEach { mode ->
                        val label = when (mode) {
                            CraftVideoBlendMode.NORMAL -> state.text("Normal", "عادي", "正常")
                            CraftVideoBlendMode.MULTIPLY -> state.text("Multiply", "ضرب", "正片叠底")
                            CraftVideoBlendMode.SCREEN -> state.text("Screen", "شاشة", "滤色")
                            CraftVideoBlendMode.OVERLAY -> state.text("Overlay", "تراكب", "叠加")
                            CraftVideoBlendMode.DIFFERENCE -> state.text("Difference", "الفرق", "差值")
                        }
                        HearthChoiceChip(label, active == mode.nativeIndex, {
                            update(value.copy(blendMode = mode.takeUnless { it.nativeIndex == saved }))
                        }, enabled = enabled && saved != null)
                    }
                }
                Text(state.text("Blend combines this clip with tracks below it, or with the canvas when there are none. Preview compares one frame; Apply saves the chosen mode.",
                    "يمزج هذا النمط المقطع بالمسارات أسفله أو بالخلفية عند عدم وجودها. تقارن المعاينة إطاراً واحداً ويحفظ التطبيق النمط المختار.",
                    "混合模式将此剪辑与下方轨道合成；没有下方轨道时与画布合成。预览比较一帧，应用保存所选模式。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
                if (saved == null) Text(state.text("Blend is unavailable when the saved opacity effect is disabled, ambiguous or animated.",
                    "المزج غير متاح إذا كان تأثير العتامة المحفوظ معطلاً أو ملتبساً أو متحركاً.",
                    "已保存的不透明度效果被禁用、不明确或带动画时无法调整混合模式。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
            VideoGradePage.ZOOM -> {
                val zoomAvailable = craftVideoZoomValid(context, state.revision, state.clips, state.time)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    CraftVideoZoom.entries.forEach { zoom ->
                        val name = when (zoom) {
                            CraftVideoZoom.NONE -> state.text("None", "بدون", "无")
                            CraftVideoZoom.IN -> state.text("Zoom in", "تكبير تدريجي", "推近")
                            CraftVideoZoom.OUT -> state.text("Zoom out", "تصغير تدريجي", "拉远")
                        }
                        HearthChoiceChip(name, value.zoom == zoom, { update(value.copy(zoom = zoom, zoomAmount = when {
                            zoom == CraftVideoZoom.NONE -> 0
                            value.zoomAmount > 0 -> value.zoomAmount
                            else -> 12
                        })) },
                            enabled = enabled && (zoom == CraftVideoZoom.NONE || zoomAvailable))
                    }
                }
                HearthRulerSlider(value.zoomAmount.toFloat(), { raw ->
                    if (raw.isFinite()) update(value.copy(zoomAmount = raw.roundToInt().coerceIn(0, 50)))
                }, state.text("Scale change", "تغير المقياس", "缩放变化"), "${value.zoomAmount} pp",
                    range = 0f..50f, step = 1f, enabled = enabled && zoomAvailable && value.zoom != CraftVideoZoom.NONE)
                Text(state.text("Scale change is in percentage points: 10 pp changes 100% to 110% for Zoom in. It runs from the first to the last frame; 0 makes no change. Preview compares one interior frame; audio and other Motion properties are unchanged.",
                    "تغير المقياس بنقاط مئوية: 10 نقاط تحول 100٪ إلى 110٪ عند التكبير. يمتد التغير من أول إطار إلى آخره، والصفر بلا تغيير. تقارن المعاينة إطاراً داخلياً ولا يتغير الصوت أو بقية خصائص الحركة.",
                    "缩放变化按百分点计：推近 10 个百分点会使 100% 变为 110%。变化从首帧延续到末帧，0 表示不变。预览比较一帧，音频及其他运动属性不变。"), style = HearthType.caption, color = HearthColors.textSecondary)
                if (!zoomAvailable) Text(state.text("Choose one normal-speed movie with a known source range, static uniform scale and no Motion mask or track transitions. Place the playhead between its first and last frames.",
                    "اختر فيديو واحداً بسرعة عادية ومصدر معروف ومقياس ثابت ومتناسق، بلا قناع حركة أو انتقالات على المسار. ضع المؤشر بين الإطار الأول والأخير.",
                    "请选择一个正常速度、源范围已知且缩放静态统一的视频；运动效果不能有蒙版，轨道不能有转场。播放头须位于首尾帧之间。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
            VideoGradePage.PAN -> {
                val panAvailable = craftVideoPanValid(context, state.revision, state.clips, state.time)
                HearthRulerSlider(value.panX.toFloat(), { raw ->
                    if (raw.isFinite()) update(value.copy(panX = raw.roundToInt().coerceIn(-200, 200)))
                }, state.text("Horizontal move · px", "الحركة الأفقية · بكسل", "水平移动 · 像素"), "${value.panX}", range = -200f..200f, step = 1f, enabled = enabled && panAvailable)
                HearthRulerSlider(value.panY.toFloat(), { raw ->
                    if (raw.isFinite()) update(value.copy(panY = raw.roundToInt().coerceIn(-200, 200)))
                }, state.text("Vertical move · px", "الحركة العمودية · بكسل", "垂直移动 · 像素"), "${value.panY}", range = -200f..200f, step = 1f, enabled = enabled && panAvailable)
                Text(state.text("Position moves linearly from the saved position to this offset over the whole clip. The preview shows one interior frame, not the full motion; audio is unchanged. Moving can reveal the canvas edges.",
                    "يتحرك الموضع خطياً من الموضع المحفوظ إلى هذه الإزاحة عبر المقطع كاملاً. تعرض المعاينة إطاراً داخلياً واحداً لا الحركة كاملة؛ لا يتغير الصوت وقد تظهر حواف الخلفية.",
                    "位置从已保存的位置线性移动到此偏移，持续整个剪辑。预览只显示中间一帧而非完整运动；音频不变，移动可能露出画布边缘。"), style = HearthType.caption, color = HearthColors.textSecondary)
                if (!panAvailable) Text(state.text("Choose one normal-speed movie with a known source range and a static, explicit Motion position. Motion masks and track transitions are unsupported. Place the playhead between the first and last frames.",
                    "اختر فيديو واحداً بسرعة عادية ومصدر معروف وموضع حركة ثابت ومحدد. أقنعة الحركة وانتقالات المسار غير مدعومة. ضع المؤشر بين الإطار الأول والأخير.",
                    "请选择一个正常速度、源范围已知且运动位置静态明确的视频；不支持运动蒙版或轨道转场。播放头须位于首尾帧之间。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
        if (page != VideoGradePage.KEYFRAMES && value.reviewKey in value.keyframes.indices) {
            val frame = value.keyframes[value.reviewKey].frame
            HearthButton(state.text("Preview at playhead instead of frame $frame",
                "معاينة عند المؤشر بدلاً من الإطار $frame", "从第 $frame 帧切回播放头预览"),
                { update(value.copy(reviewKey = -1)) }, enabled = enabled, compact = true, variant = HearthButtonVariant.Quiet)
        }
        if (draft != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            val reset = value.resetPage(page)
            if (reset != value) HearthButton(state.text("Reset ${page.en}", "إعادة ضبط ${page.ar}", "重置${page.zh}"),
                { update(reset) }, variant = HearthButtonVariant.Secondary, enabled = enabled, compact = true)
            HearthButton(state.text("Reset all", "إعادة ضبط الكل", "全部重置"),
                { onDraft(null) }, variant = HearthButtonVariant.Quiet, enabled = !state.busy && !state.playing, compact = true)
        }
        val note = when {
            !validDraft -> state.text("The color draft changed. Cancel and review again.", "تغيرت مسودة الألوان. ألغها وراجعها مجدداً.", "色彩草稿已更改。请取消并重新检查。")
            !compatible -> state.text("Apply or cancel the other preview first.", "طبّق المعاينة الأخرى أو ألغها أولاً.", "请先应用或取消其他预览。")
            !toolsReady -> state.text("Color preview is unavailable in this session.", "معاينة الألوان غير متاحة في هذه الجلسة.", "此会话无法预览色彩。")
            !targetReady -> state.text(
                "Choose one enabled video clip on an unlocked track.",
                "اختر مقطع فيديو مفعّلاً على مسار غير مقفل.",
                "选择未锁定轨道上一个已启用的视频剪辑。")
            draft != null && craftVideoGradePlan(context, state.revision, state.clips, state.time, draft)?.isEmpty() == true -> state.text(
                "This selection has no visible effect. Adjust it or cancel the preview to use other tools.",
                "هذا الاختيار بلا تأثير مرئي. عدّله أو ألغِ المعاينة لاستخدام الأدوات الأخرى.",
                "当前选择没有可见效果。请调整或取消预览后使用其他工具。",
            )
            draft != null -> state.text(
                "Apply saves these adjustments together. Earlier effects stay in the stack.",
                "يحفظ التطبيق هذه التعديلات معًا وتبقى المؤثرات السابقة في القائمة.",
                "应用会一并保存本次调整，保留已有的效果。")
            else -> state.text("New adjustment · ${clip.track} · ${state.videoClipLabel(clip)}",
                "تعديل جديد · ${clip.track} · ${state.videoClipLabel(clip)}", "新调整 · ${clip.track} · ${state.videoClipLabel(clip)}")
        }
        Text(note, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
