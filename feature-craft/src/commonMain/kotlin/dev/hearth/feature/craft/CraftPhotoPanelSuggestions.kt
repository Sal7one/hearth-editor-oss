package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthProgressRing
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

interface CraftPanelSuggestion {
    val id: String
    val description: String
}

interface CraftPanelOfferBasis<out P : CraftPanelSuggestion> {
    val projectId: String
    val revision: String
    val candidates: List<P>
}

data class CraftPanelRanking<B : CraftPanelOfferBasis<P>, P : CraftPanelSuggestion>(
    val basis: B,
    val panels: List<P> = emptyList(),
    val pending: Boolean = false,
)

/** A closed set of UI destinations. Each ID can only open an existing inspector. */
enum class CraftPhotoPanelId(override val id: String, override val description: String) : CraftPanelSuggestion {
    CROP("panel.crop", "Open crop, perspective, warp and orientation controls"),
    LIGHT("panel.light", "Open exposure, brightness, contrast, highlights and shadows"),
    COLOR("panel.color", "Open color controls, HSL, curves, saturation, warmth and black and white"),
    DRAW("panel.draw", "Open brushes, calligraphy nibs, custom stamps and symmetry drawing"),
    HEAL("panel.heal", "Open object removal, spot healing, clone stamp and retouching"),
    TEXT("panel.text", "Open Arabic and English typography, calligraphy fonts, curves and text FX"),
    SHAPES("panel.shapes", "Open vector shapes, lines, arrows and freehand vector paths"),
    SELECT("panel.select", "Open Remove Background, Select Subject, Magic Wand, Lasso and Content-Aware Fill"),
    LIQUIFY("panel.liquify", "Open interactive finger-push Liquify, bloat, pucker and twirl"),
    EFFECTS("panel.effects", "Open the effect gallery for filters such as sharpening, blur and artistic styles"),
    LAYERS("panel.layers", "Open the layer stack, groups, clipping masks, layer FX and adjustment layers"),
}

/** Local context for a single offer. The app binds this to its current native session. */
data class CraftPhotoPanelOfferBasis(
    override val projectId: String,
    override val revision: String,
    val panel: CraftPanel,
    val selectedLayerIds: List<String>,
    val activeLayerId: String?,
    val hasSelection: Boolean?,
    val selectionBounds: PhotoCraftSelectionBounds?,
    val inspectionDigest: String?,
    override val candidates: List<CraftPhotoPanelId>,
) : CraftPanelOfferBasis<CraftPhotoPanelId>

typealias CraftPhotoPanelRanking = CraftPanelRanking<CraftPhotoPanelOfferBasis, CraftPhotoPanelId>

private val lightCommands = setOf(
    PHOTO_ADJUST_EXPOSURE, PHOTO_ADJUST_BRIGHTNESS_CONTRAST, PHOTO_ADJUST_SHADOWS_HIGHLIGHTS,
)
private val colorCommands = setOf(
    PHOTO_ADJUST_VIBRANCE, PHOTO_ADJUST_COLOR_BALANCE, PHOTO_FILTER_ADJUSTMENT, "image.adjustments.desaturate",
)

/** Uses the commands the live inspector can preview, even when there is no decision model. */
fun craftPhotoPanelCandidates(
    state: CraftWorkspaceState,
    recentPanels: List<CraftPhotoPanelId> = emptyList(),
): List<CraftPhotoPanelId> {
    if (!state.photo || state.width <= 0 || state.height <= 0) return emptyList()
    val previewTools = state.tools.filter { it.enabled && it.previewable }
    val canAdjust = photoLaneABlockedReason(state, geometry = false) == null
    return buildList {
        if (photoLaneABlockedReason(state, geometry = true) == null &&
            previewTools.any { it.id == PHOTO_CROP_COMMAND }
        ) add(CraftPhotoPanelId.CROP)
        if (canAdjust && (previewTools.any { it.id in lightCommands } ||
                photoAutoCommands.all { id -> previewTools.any { it.id == id } })
        ) add(CraftPhotoPanelId.LIGHT)
        if (canAdjust && previewTools.any { it.id in colorCommands }) add(CraftPhotoPanelId.COLOR)
        if (previewTools.any { it.id == "layer.removeBackground" || it.id == "select.subject" }) add(CraftPhotoPanelId.SELECT)
        if (previewTools.any { it.id == "type.create" }) add(CraftPhotoPanelId.TEXT)
        if (previewTools.any { it.id == "paint.stroke" }) add(CraftPhotoPanelId.DRAW)
        if (previewTools.any { it.id in photoRetouchToolIds }) add(CraftPhotoPanelId.HEAL)
        if (previewTools.any { it.id == "shape.create" }) add(CraftPhotoPanelId.SHAPES)
        if (previewTools.any { it.id == "filter.liquify" }) add(CraftPhotoPanelId.LIQUIFY)
        if (previewTools.any { it.id.startsWith("filter.") || it.category == "Filter" }) {
            add(CraftPhotoPanelId.EFFECTS)
        }
        if (state.layers.isNotEmpty()) add(CraftPhotoPanelId.LAYERS)
    }.sortedWith(compareBy(
        { panel -> photoPanelPriority(state, panel) },
        { panel -> recentPanels.indexOf(panel).let { if (it < 0) Int.MAX_VALUE else it } },
        { panel -> panel.ordinal },
    ))
}

private fun photoPanelPriority(state: CraftWorkspaceState, panel: CraftPhotoPanelId): Int =
    when (panel) {
        CraftPhotoPanelId.CROP -> if (state.width != state.height) 0 else 2
        CraftPhotoPanelId.LIGHT, CraftPhotoPanelId.COLOR -> 1
        CraftPhotoPanelId.SELECT, CraftPhotoPanelId.TEXT, CraftPhotoPanelId.DRAW -> 2
        CraftPhotoPanelId.HEAL, CraftPhotoPanelId.SHAPES, CraftPhotoPanelId.LIQUIFY, CraftPhotoPanelId.EFFECTS -> 3
        CraftPhotoPanelId.LAYERS -> if (state.layers.size > 1) 0 else 4
    }

fun craftPhotoPanelOfferBasis(state: CraftWorkspaceState): CraftPhotoPanelOfferBasis? {
    if (state.projectId.isBlank() || state.revision.toULongOrNull() == null || state.image == null ||
        state.busy || state.previewBusy || state.exportActive || state.draftCount != 0 ||
        state.stagedTools.isNotEmpty() || state.panel != CraftPanel.ADJUST || state.selectedTool != null
    ) return null
    val candidates = craftPhotoPanelCandidates(state)
    if (candidates.isEmpty()) return null
    return CraftPhotoPanelOfferBasis(
        projectId = state.projectId,
        revision = state.revision,
        panel = state.panel,
        selectedLayerIds = state.layers.filter { it.selected }.map { it.id }.sorted(),
        activeLayerId = state.photoLayerTarget?.id,
        hasSelection = state.photoSelectionContext?.hasSelection,
        selectionBounds = state.photoSelectionBounds,
        inspectionDigest = state.photoInspectionDigest,
        candidates = candidates,
    )
}

internal val CraftPhotoPanelId.dockItem: CraftDockItem
    get() = when (this) {
        CraftPhotoPanelId.CROP -> CraftDockItem.CROP
        CraftPhotoPanelId.LIGHT -> CraftDockItem.LIGHT
        CraftPhotoPanelId.COLOR -> CraftDockItem.COLOR
        CraftPhotoPanelId.DRAW -> CraftDockItem.DRAW
        CraftPhotoPanelId.HEAL -> CraftDockItem.HEAL
        CraftPhotoPanelId.TEXT -> CraftDockItem.TEXT
        CraftPhotoPanelId.SHAPES -> CraftDockItem.SHAPES
        CraftPhotoPanelId.SELECT -> CraftDockItem.SELECT
        CraftPhotoPanelId.LIQUIFY -> CraftDockItem.LIQUIFY
        CraftPhotoPanelId.EFFECTS -> CraftDockItem.FILTERS
        CraftPhotoPanelId.LAYERS -> CraftDockItem.LAYERS
    }

/** Occupies the clean draft bar's slot above the tabs. */
@Composable
internal fun CraftPhotoSuggestionsStrip(
    state: CraftWorkspaceState,
    panels: List<CraftPhotoPanelId>,
    rankingPending: Boolean,
    onChoose: (CraftPhotoPanelId) -> Unit,
    onRank: (() -> Unit)?,
) {
    CraftPanelSuggestionsStrip(
        state, panels, "craft.photo", { state.dockName(it.dockItem) }, rankingPending, onChoose, onRank,
    )
}

@Composable
internal fun <P : CraftPanelSuggestion> CraftPanelSuggestionsStrip(
    state: CraftWorkspaceState,
    panels: List<P>,
    tagPrefix: String,
    label: (P) -> String,
    rankingPending: Boolean,
    onChoose: (P) -> Unit,
    onRank: (() -> Unit)?,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().background(HearthColors.surface1)
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 4.dp)
            .hearthTag("$tagPrefix.suggestions"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            state.text("Suggested", "مقترحة", "建议"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            panels.forEach { panel ->
                key(panel.id) {
                    HearthChoiceChip(
                        label(panel),
                        selected = false,
                        onClick = { onChoose(panel) },
                        enabled = enabled,
                        modifier = Modifier.hearthTag("$tagPrefix.suggestion.${panel.id}"),
                    )
                }
            }
        }
        if (onRank != null) {
            if (rankingPending) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    HearthProgressRing(
                        null,
                        state.text("Ranking suggested tools", "جارٍ ترتيب الأدوات المقترحة", "正在排序建议工具"),
                        Modifier.size(22.dp),
                    )
                }
            } else {
                val rankLabel = state.text(
                    "Rank suggested tools with the selected local model",
                    "رتّب الأدوات المقترحة بالنموذج المحلي المختار", "用所选本地模型为建议工具排序",
                )
                TextButton(
                    onClick = onRank,
                    enabled = enabled,
                    modifier = Modifier.size(44.dp).hearthTag("$tagPrefix.suggestions.rank")
                        .semantics { contentDescription = rankLabel },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(state.text("Rank", "رتّب", "排序"), style = HearthType.caption, color = HearthColors.ember)
                }
            }
        }
    }
}
