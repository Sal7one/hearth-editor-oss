package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayers

@Composable
internal fun PhotoLayerPanel(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    image: @Composable (Modifier) -> Unit,
    session: LayerSession,
    draftBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val layers = state.layersTopFirst()
    var adding by rememberSaveable(state.project.id) { mutableStateOf(false) }
    Column(
        modifier
            .clip(HearthShapes.sheet)
            .background(HearthColors.surface2)
            .semantics { paneTitle = state.text("Layers", "الطبقات", "图层") }
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = 8.dp)
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .background(HearthColors.surface4, HearthShapes.pill)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.text("Layers", "الطبقات", "图层"),
                style = HearthType.title,
                color = HearthColors.textPrimary,
            )
            HearthBadge("${layers.size + 1}", tint = HearthColors.textPrimary)
            Spacer(Modifier.weight(1f))
            HearthButton(
                state.text("Add", "إضافة", "添加"),
                { adding = !adding },
                Modifier.hearthTag("photo.layer.add"),
                icon = HearthIconName.Add,
                enabled = state.canAddGeneratedLayer() && !session.draftDirty,
                compact = true,
                variant = HearthButtonVariant.Secondary,
            )
        }
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (adding && state.canAddGeneratedLayer() && !session.draftDirty)
                PhotoLayerAddMenu(state, onAction) { adding = false }
            PhotoLayerControls(
                state.copy(busy = state.busy || (session.draftDirty && session.baseLayer == null)),
                session,
                onAction,
            )
            // Top of the list is in front, as in the P03 design.
            layers.forEachIndexed { index, layer ->
                PhotoLayerRow(state, layer, index, layers.size, session, onAction)
            }
            PhotoLayerBaseRow(state, image)
            Text(
                photoLayerNotice(state),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
        }
        PhotoLayerToolRail(state, session, onAction)
        draftBar()
        if (!session.draftDirty)
            HearthButton(
                state.text("Done", "تم", "完成"),
                { onAction(PhotoAction.Page(PhotoPage.EDITOR)) },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
    }
}

/** Image (host picker), Text (typed here, placed by the host) or an empty Paint layer. */
@Composable
private fun PhotoLayerAddMenu(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    close: () -> Unit,
) {
    var typing by rememberSaveable(state.project.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HearthButton(
                state.text("Image", "صورة", "图片"),
                {
                    close()
                    onAction(PhotoAction.AddLayer)
                },
                Modifier.hearthTag("photo.layer.add.image"),
                icon = HearthIconName.Photo,
                variant = HearthButtonVariant.Secondary,
                enabled = state.canAddLayer(),
                compact = true,
            )
            HearthButton(
                state.text("Text", "نص", "文字"),
                { typing = !typing },
                Modifier.hearthTag("photo.layer.add.text"),
                icon = HearthIconName.Text,
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
                compact = true,
            )
            HearthButton(
                state.text("Paint layer", "طبقة رسم", "绘制图层"),
                {
                    close()
                    onAction(PhotoAction.ChangeLayer(state.newPaintLayerCommand()))
                },
                Modifier.hearthTag("photo.layer.add.paint"),
                icon = HearthIconName.Brush,
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
                compact = true,
            )
        }
        if (typing)
            PhotoTextEditor(
                state,
                initial = null,
                applyLabel = state.text("Add text layer", "إضافة طبقة نص", "添加文字图层"),
            ) { style ->
                typing = false
                close()
                onAction(PhotoAction.AddTextLayer(style))
            }
    }
}

/** What the Layers sheet does, stated plainly. */
internal fun photoLayerNotice(state: PhotoState): String =
    when {
        state.layersTopFirst().size >= PhotoLayers.MAX_LAYERS ->
            state.text(
                "This photo has the maximum of ${PhotoLayers.MAX_LAYERS} layers. Remove one to add another.",
                "تحتوي هذه الصورة على الحد الأقصى وهو ${PhotoLayers.MAX_LAYERS} طبقات. أزل طبقة لإضافة أخرى.",
                "此照片已有 ${PhotoLayers.MAX_LAYERS} 个图层（上限）。请先移除一个再添加。",
            )
        else ->
            state.text(
                "Base photo is locked. Controls preview one change; Apply saves it and Cancel restores " +
                    "the saved image. Switching controls discards the previous preview. Top of the list is in front.",
                "الصورة الأساسية مقفلة. تعاين الأدوات تغييرًا واحدًا؛ التطبيق يحفظه والإلغاء يستعيد المحفوظ. " +
                    "تبديل الأدوات يلغي المعاينة السابقة. أعلى القائمة في المقدمة.",
                "底图已锁定。控件预览一项更改；应用才会保存，取消恢复已保存的图像。切换控件会放弃上一个预览。列表顶部位于最前。",
            )
    }
