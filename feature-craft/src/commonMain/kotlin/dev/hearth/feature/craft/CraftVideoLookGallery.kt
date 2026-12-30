package dev.hearth.feature.craft

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/**
 * Lazy horizontal look strip that renders previews only near the visible viewport.
 */
@Composable
internal fun CraftVideoLookGallery(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    val currentAction by rememberUpdatedState(onAction)
    LaunchedEffect(state.projectId) { currentAction(CraftAction.LoadVideoEffects) }
    val looks = state.videoEffects
    val pictures = remember(state.clips) { state.clips.filter { it.track.startsWith("V") && it.enabled != false } }
    val selected = pictures.filter { it.selected }
    val targets = selected.ifEmpty { pictures }
    val editable = targets.isNotEmpty() && targets.all { it.trackEnabled == true && it.trackLocked == false && it.enabled == true } &&
        state.clips.none { it.selected && it !in selected }
    val time = state.time.takeUnless { !editable || state.playing || state.draftCount != 0 || !state.timelineSeekReady }
    val folders = remember(looks) { looks.map { it.folder }.distinct() }
    var folder by remember(state.projectId, folders) { mutableStateOf<String?>(null) }
    val shown = remember(looks, folder) {
        looks.filter { folder == null || it.folder == folder }.distinctBy { it.id }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(folder) { listState.scrollToItem(0) }
    val visibleIds by remember(shown, time) {
        derivedStateOf {
            if (time == null || shown.isEmpty()) emptyList()
            else {
                val visible = listState.layoutInfo.visibleItemsInfo
                val start = (visible.firstOrNull()?.index ?: 0).coerceIn(0, shown.lastIndex)
                val end = ((visible.lastOrNull()?.index ?: 4) + 3).coerceIn(start, shown.lastIndex)
                shown.subList(start, end + 1).map { "vfx:" + it.id }
            }
        }
    }
    LaunchedEffect(visibleIds, state.revision, time, selected.map { it.id }) {
        currentAction(CraftAction.Thumbnails(visibleIds))
    }
    DisposableEffect(state.projectId) {
        onDispose { currentAction(CraftAction.Thumbnails(emptyList())) }
    }
    if (looks.isEmpty()) {
        Text(
            state.text("Loading effects…", "جارٍ تحميل المؤثرات…", "正在加载效果…"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        HearthButton(state.text("Reload effects", "إعادة تحميل المؤثرات", "重新加载效果"),
            { onAction(CraftAction.LoadVideoEffects) }, variant = HearthButtonVariant.Quiet,
            compact = true, enabled = !state.busy)
        return
    }
    val scope = when {
        !editable -> state.text("Select an enabled video clip on an unlocked track.",
            "اختر فيديو مفعّلاً على مسار غير مقفل.", "选择未锁定轨道上的可用视频剪辑。")
        state.draftCount != 0 -> state.text("Apply or cancel the current preview first.",
            "طبّق المعاينة الحالية أو ألغها أولًا.", "请先应用或取消当前预览。")
        selected.isEmpty() -> state.text("All video clips · ${targets.size}",
            "كل مقاطع الفيديو · ${targets.size}", "所有视频剪辑 · ${targets.size}")
        else -> selected.joinToString(" · ") { "${it.track}  ${state.videoClipLabel(it)}" }
    }
    Text(scope, style = HearthType.caption, color = HearthColors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        HearthChoiceChip(state.text("All", "الكل", "全部"), folder == null, { folder = null })
        folders.forEach { name -> HearthChoiceChip(name, folder == name, { folder = name }) }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(shown, key = { it.id }) { look ->
            Column(
                Modifier.width(104.dp)
                    .clickable(enabled = !state.busy && time != null, role = Role.Button) {
                        onAction(CraftAction.StageVideoLook(look.id))
                    }
                    .hearthTag(hearthSafeTag("craft.look", look.id)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(HearthShapes.image)
                        .background(HearthColors.surface3)
                        .border(1.dp, HearthColors.line.copy(alpha = .5f), HearthShapes.image),
                ) {
                    val key = "vfx:" + look.id
                    val bitmap = state.thumbnails[key]
                    if (bitmap != null) Image(bitmap, look.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text(
                        if (key in state.thumbnailsFailed) state.text("No preview", "لا معاينة", "无预览") else "…",
                        modifier = Modifier.align(Alignment.Center), color = HearthColors.textTertiary, style = HearthType.caption,
                    )
                }
                Text(
                    look.name,
                    style = HearthType.clipLabel,
                    color = HearthColors.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
