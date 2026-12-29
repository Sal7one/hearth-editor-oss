package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
internal fun PhotoCanvas(
    state: PhotoState,
    modifier: Modifier = Modifier,
    onLayers: () -> Unit = {},
    image: @Composable (Modifier) -> Unit,
) {
    var viewport by
        rememberSaveable(state.project.id, stateSaver = PhotoViewport.Saver) {
            mutableStateOf(PhotoViewport())
        }
    var controlsOpen by rememberSaveable(state.project.id) { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val geometry =
        remember(canvasSize, state.width, state.height) {
            PhotoViewportGeometry(canvasSize.width, canvasSize.height, state.width, state.height)
        }
    LaunchedEffect(geometry) { viewport = viewport.constrain(geometry) }
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(HearthColors.surface1)
            .onSizeChanged {
                canvasSize = it
            }
            .pointerInput(state.project.id, geometry) {
                detectTransformGestures { _, pan, scale, _ ->
                    viewport =
                        viewport.gesture(
                            scale,
                            pan.x,
                            pan.y,
                            size.width,
                            size.height,
                            geometry,
                        )
                }
            }
    ) {
        image(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = viewport.zoom
                scaleY = viewport.zoom
                translationX = viewport.panX * size.width
                translationY = viewport.panY * size.height
            }
        )
        if (state.showGrid)
            Canvas(Modifier.fillMaxSize()) {
                for (i in 1..2) {
                    drawLine(
                        HearthColors.selection.copy(alpha = .35f),
                        androidx.compose.ui.geometry.Offset(size.width * i / 3, 0f),
                        androidx.compose.ui.geometry.Offset(size.width * i / 3, size.height),
                    )
                    drawLine(
                        HearthColors.selection.copy(alpha = .35f),
                        androidx.compose.ui.geometry.Offset(0f, size.height * i / 3),
                        androidx.compose.ui.geometry.Offset(size.width, size.height * i / 3),
                    )
                }
            }
        HearthButton(
            if (controlsOpen) state.text("Hide view controls", "إخفاء أدوات العرض", "隐藏视图控制")
            else state.text("View controls", "أدوات العرض", "视图控制"),
            { controlsOpen = !controlsOpen },
            Modifier.align(Alignment.TopStart).padding(10.dp).semantics {
                stateDescription =
                    if (controlsOpen) state.text("Expanded", "موسعة", "已展开")
                    else state.text("Collapsed", "مطوية", "已收起")
            },
            icon = HearthIconName.Move,
            variant = HearthButtonVariant.Secondary,
            compact = true,
        )
        val layerCount = state.project.photoLayers().size + 1
        HearthButton(
            "$layerCount",
            onLayers,
            Modifier.align(Alignment.TopEnd).padding(10.dp).semantics {
                contentDescription =
                    state.text(
                        "Layers: $layerCount. Open layers",
                        "الطبقات: $layerCount. افتح الطبقات",
                        "$layerCount 个图层。打开图层",
                    )
            },
            HearthIconName.Layers,
            variant = HearthButtonVariant.Secondary,
            compact = true,
        )
        val zoomLabel =
            if (viewport.zoom == 1f) state.text("Fit", "ملاءمة", "适应")
            else "${(viewport.zoom * 100).toInt()}%"
        if (controlsOpen)
            PhotoViewportControls(
                state,
                viewport,
                geometry,
                { viewport = it },
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
            )
        else
            Text(
                "$zoomLabel · ${state.width} × ${state.height}",
                style = HearthType.numeric,
                color = HearthColors.textPrimary,
                modifier =
                    Modifier.align(Alignment.BottomStart)
                        .padding(10.dp)
                        .background(
                            HearthColors.background.copy(alpha = .8f),
                            RoundedCornerShape(30.dp),
                        )
                        .then(
                            if (viewport.zoom > 1f)
                                Modifier.semantics {
                                        role = Role.Button
                                        contentDescription =
                                            state.text(
                                                "$zoomLabel, ${state.width} by ${state.height} pixels. Fit image",
                                                "$zoomLabel، ${state.width} × ${state.height} بكسل. ملاءمة الصورة",
                                                "$zoomLabel，${state.width} × ${state.height} 像素。适应图像",
                                            )
                                    }
                                    .clickable { viewport = viewport.fit() }
                            else
                                Modifier.semantics {
                                    contentDescription =
                                        state.text(
                                            "Image fitted, ${state.width} by ${state.height} pixels",
                                            "الصورة ملائمة، ${state.width} × ${state.height} بكسل",
                                            "图像已适应，${state.width} × ${state.height} 像素",
                                        )
                                }
                        )
                        .padding(10.dp),
            )
    }
}
