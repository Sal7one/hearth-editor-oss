package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Both fast fades and centered cuts stage a FilmCraft preview before Apply. */
@Composable
internal fun CraftVideoTransitionControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftVideoTransitionContext?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_TRANSITION_COMMAND }
    val candidate = craftVideoTransitionDraft(state.parameters[CRAFT_VIDEO_TRANSITION_COMMAND], clip.id)
    val ownDraft = CRAFT_VIDEO_TRANSITION_COMMAND in state.stagedTools && candidate != null && state.draftCount == 1
    val otherDraft = state.draftCount != 0 && !ownDraft
    val choices = remember(context, state.revision, state.clips, clip.id) {
        craftTransitionChoices(context, state.revision, state.clips, clip.id)
    }
    val available = choices.values.mapNotNull { it.lastOrNull { plan -> plan.frames <= 12 } }
        .sortedBy { it.neighborId == null }
    val initial = available.firstOrNull()
    var family by rememberSaveable(state.projectId, clip.id) { mutableStateOf(CraftVideoTransitionFamily.DISSOLVE.name) }
    var chosenColor by rememberSaveable(state.projectId, clip.id) { mutableStateOf(CraftVideoTransitionColor.RED.name) }
    val edge = if (ownDraft) candidate!!.edge else initial?.edge ?: CraftVideoTransitionEdge.IN
    val frames = if (ownDraft) candidate!!.frames else initial?.frames ?: 12
    val draft = candidate?.takeIf { ownDraft }
        ?: CraftVideoTransitionDraft(clip.id, edge, CraftVideoTransitionEffect.CROSS_DISSOLVE, frames)
    fun planAt(duration: Int, target: CraftVideoTransitionEdge = edge) =
        craftVideoTransitionPlan(context, state.revision, state.clips, clip.id, target, duration)
    val plan = planAt(frames)
    val canInteract = !state.photo && !state.busy && !state.playing && !otherDraft &&
        state.timelineSeekReady && tool?.enabled == true && tool.previewable
    fun stage(next: CraftVideoTransitionDraft) {
        if (!canInteract || planAt(next.frames, next.edge) == null) return
        craftVideoTransitionParams(next)?.let {
            onAction(CraftAction.Parameters(CRAFT_VIDEO_TRANSITION_COMMAND, it))
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (otherDraft || tool?.enabled != true || !tool.previewable || available.isEmpty()) {
            val message = when {
                otherDraft -> state.text("Finish the current edit first.", "أكمل التعديل الحالي أولاً.", "请先完成当前编辑。")
                tool?.enabled != true || !tool.previewable ->
                    state.text("Transition preview is unavailable.", "معاينة الانتقال غير متاحة.", "无法预览转场。")
                else -> state.text("Choose an unlocked video edge with at least two free frames.",
                    "اختر طرف مقطع غير مقفل يتوفر فيه إطاران على الأقل.", "请选择未锁定且至少有两个可用帧的视频边缘。")
            }
            Text(message, style = HearthType.caption, color = HearthColors.textSecondary)
            return@Column
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            available.forEach { shortcut ->
                val incoming = shortcut.edge == CraftVideoTransitionEdge.IN
                val label = when {
                    ownDraft && incoming -> state.text("At start", "عند البداية", "片头")
                    ownDraft -> state.text("At end", "عند النهاية", "片尾")
                    shortcut.neighborId != null && incoming -> state.text("Dissolve from previous", "تلاشٍ من السابق", "从上一段溶入")
                    shortcut.neighborId != null -> state.text("Dissolve to next", "تلاشٍ إلى التالي", "溶入下一段")
                    incoming -> state.text("Fade in", "ظهور تدريجي", "淡入")
                    else -> state.text("Fade out", "اختفاء تدريجي", "淡出")
                }
                HearthChoiceChip(label, ownDraft && edge == shortcut.edge, {
                    if (!ownDraft) family = CraftVideoTransitionFamily.DISSOLVE.name
                    val duration = planAt(frames, shortcut.edge)?.frames ?: shortcut.frames
                    stage(draft.copy(edge = shortcut.edge, frames = duration))
                }, Modifier.hearthTag("craft.transition.${shortcut.edge.nativeId}"), enabled = canInteract)
            }
        }
        val edgeLabel = if (edge == CraftVideoTransitionEdge.IN) state.text("Start", "البداية", "开头")
            else state.text("End", "النهاية", "结尾")
        val tick = context?.ticksPerFrame ?: return@Column
        if (ownDraft) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val labels = listOf(state.text("Start", "البداية", "开始"), "25%", state.text("Middle", "الوسط", "中间"), "75%", state.text("End", "النهاية", "结束"))
                labels.forEachIndexed { step, label ->
                    HearthChoiceChip(label, state.transitionReviewStep == step, { onAction(CraftAction.ReviewTransitionFrame(step)) },
                        Modifier.hearthTag("craft.transition.sample.$step"),
                        enabled = canInteract && plan != null && craftVideoTransitionReviewFrame(plan, tick, step) != null)
                }
            }
        }
        val millis = frames * tick / 254_016_000L
        Text(state.text("$edgeLabel · $frames frames · $millis ms", "$edgeLabel · $frames إطار · $millis مللي ثانية",
            "$edgeLabel · $frames 帧 · $millis 毫秒"), style = HearthType.caption, color = HearthColors.textSecondary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (delta in listOf(-1, 1)) {
                val count = frames + delta
                HearthChoiceChip(if (delta < 0) "−1f" else "+1f", false, {
                    stage(draft.copy(frames = count))
                }, Modifier.hearthTag(if (delta < 0) "craft.transition.shorter" else "craft.transition.longer"),
                    enabled = canInteract && planAt(count) != null)
            }
            choices[edge].orEmpty().forEach { choice ->
                HearthChoiceChip("${choice.frames}f", frames == choice.frames, {
                    stage(draft.copy(frames = choice.frames))
                }, enabled = canInteract)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CraftVideoTransitionFamily.entries.forEach { option ->
                val label = when (option) {
                    CraftVideoTransitionFamily.DISSOLVE -> state.text("Dissolve", "تلاشي", "溶解")
                    CraftVideoTransitionFamily.WIPE -> state.text("Wipe", "مسح", "擦除")
                    CraftVideoTransitionFamily.SLIDE -> state.text("Slide", "انزلاق", "滑动")
                    CraftVideoTransitionFamily.ANIMATION -> state.text("Animation", "حركة", "动画")
                    CraftVideoTransitionFamily.GRUNGE -> state.text("Grunge & distort", "تشويش وتشويه", "颗粒和扭曲")
                    CraftVideoTransitionFamily.IMMERSIVE -> state.text("VR", "واقع افتراضي", "全景")
                    CraftVideoTransitionFamily.LIGHTS -> state.text("Light & blur", "إضاءة وضبابية", "光效和模糊")
                    CraftVideoTransitionFamily.SMART -> state.text("Smart", "ذكي", "智能")
                    CraftVideoTransitionFamily.TEXT -> state.text("Text", "نص", "文字")
                    CraftVideoTransitionFamily.TRANSFORMERS -> state.text("Transform", "تحويل", "变换")
                    CraftVideoTransitionFamily.LEGACY -> state.text("Legacy", "قديمة", "旧版")
                    CraftVideoTransitionFamily.OBSOLETE -> state.text("Archive", "الأرشيف", "归档")
                }
                HearthChoiceChip(label, family == option.name, { family = option.name },
                    Modifier.hearthTag("craft.transition.family.${option.name.lowercase()}"))
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CraftVideoTransitionEffect.entries.filter { it.family.name == family }.forEach { effect ->
                val name = when (effect) {
                    CraftVideoTransitionEffect.CROSS_DISSOLVE -> state.text("Cross dissolve", "تلاشي متداخل", "交叉溶解")
                    CraftVideoTransitionEffect.DIP_TO_BLACK -> state.text("Dip to black", "تلاشي إلى الأسود", "淡入黑色")
                    CraftVideoTransitionEffect.DIP_TO_WHITE -> state.text("Dip to white", "تلاشي إلى الأبيض", "淡入白色")
                    CraftVideoTransitionEffect.DIP_TO_COLOR -> state.text("Dip to color", "تلاشي إلى لون", "淡入颜色")
                    CraftVideoTransitionEffect.FILM_DISSOLVE -> state.text("Film dissolve", "تلاشي سينمائي", "胶片溶解")
                    CraftVideoTransitionEffect.LINEAR_WIPE -> state.text("Linear wipe", "مسح خطي", "线性擦除")
                    CraftVideoTransitionEffect.SOFT_WIPE -> state.text("Soft wipe", "مسح ناعم", "柔和擦除")
                    CraftVideoTransitionEffect.CLOCK_WIPE -> state.text("Clock wipe", "مسح دائري", "时钟擦除")
                    CraftVideoTransitionEffect.RADIAL_WIPE -> state.text("Radial wipe", "مسح شعاعي", "径向擦除")
                    CraftVideoTransitionEffect.IRIS_ROUND -> state.text("Round iris", "فتحة دائرية", "圆形光圈")
                    CraftVideoTransitionEffect.IRIS_BOX -> state.text("Box iris", "فتحة مربعة", "方形光圈")
                    CraftVideoTransitionEffect.IRIS_DIAMOND -> state.text("Diamond iris", "فتحة ماسية", "菱形光圈")
                    CraftVideoTransitionEffect.PUSH -> state.text("Push", "دفع", "推入")
                    CraftVideoTransitionEffect.SLIDE -> state.text("Slide", "انزلاق", "滑动")
                    else -> effect.displayName
                }
                HearthChoiceChip(name, ownDraft && draft.effect == effect, {
                    stage(draft.withEffect(effect, draft.color ?: CraftVideoTransitionColor.valueOf(chosenColor)))
                }, Modifier.hearthTag("craft.transition.effect.${effect.nativeId}"), enabled = canInteract && plan != null)
            }
        }
        if (ownDraft && family == draft.effect.family.name && draft.effect.reversible) {
            CraftVideoTransitionMotion(state, draft, canInteract && plan != null, ::stage)
        }
        if (ownDraft && family == draft.effect.family.name && draft.effect == CraftVideoTransitionEffect.DIP_TO_COLOR) {
            Text(state.text("Dip color", "لون التلاشي", "淡入颜色"), style = HearthType.caption, color = HearthColors.textSecondary)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CraftVideoTransitionColor.entries.forEach { color ->
                    val name = when (color) {
                        CraftVideoTransitionColor.RED -> state.text("Red", "أحمر", "红色")
                        CraftVideoTransitionColor.AMBER -> state.text("Amber", "كهرماني", "琥珀色")
                        CraftVideoTransitionColor.BLUE -> state.text("Blue", "أزرق", "蓝色")
                        CraftVideoTransitionColor.PURPLE -> state.text("Purple", "بنفسجي", "紫色")
                    }
                    HearthChoiceChip(name, draft.color == color, {
                        chosenColor = color.name
                        stage(draft.copy(color = color))
                    }, enabled = canInteract && plan != null)
                }
            }
        }
        if (ownDraft)
            HearthButton(
                state.text("Remove transition preview", "إزالة معاينة الانتقال", "移除转场预览"),
                { onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_TRANSITION_COMMAND)) },
                variant = HearthButtonVariant.Quiet, enabled = !state.busy, compact = true,
            )
        if (plan?.neighborId != null) {
            Text(state.text("Check the first and last samples. Shots without extra source frames may hold at the cut.",
                "راجع أول وآخر إطار. قد تثبت الصورة عند القطع إذا لم تتوفر إطارات إضافية في المصدر.",
                "检查首尾采样。没有额外源帧时，画面可能在剪切点停留。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}
