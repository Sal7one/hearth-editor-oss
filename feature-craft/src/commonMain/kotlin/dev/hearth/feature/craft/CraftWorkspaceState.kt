package dev.hearth.feature.craft

import androidx.compose.ui.graphics.ImageBitmap
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.SavedCraftRecipe

data class CraftTool(
    val id: String,
    val title: String,
    val category: String,
    val path: String,
    val parameters: String,
    val enabled: Boolean,
    val reason: String?,
    val previewable: Boolean,
)

/**
 * One video effect as the engine's effects.list reports it. [parameter] and [value] set its first
 * numeric setting to a visible strength when its default would show nothing, such as a blur of 0.
 */
data class CraftVideoLook(
    val id: String,
    val name: String,
    val folder: String,
    val parameter: String? = null,
    val value: Double? = null,
    val controls: List<CraftVideoEffectRange> = emptyList(),
)

data class CraftLayer(
    val id: String,
    val name: String,
    val type: String,
    val depth: Int = 0,
    val selected: Boolean = false,
    val visible: Boolean = true,
    val opacity: Double = 1.0,
    val blend: String = "Normal",
    val hasMask: Boolean = false,
    val clipped: Boolean = false,
    val hasEffects: Boolean = false,
    val locked: Boolean = false,
    val positionLocked: Boolean = false,
    val isBackground: Boolean = false,
    val labelColor: String = "none",
    val expanded: Boolean = true,
    val active: Boolean = false,
    val filterId: String? = null,
    val filterParams: String? = null,
    val adjustmentId: String? = null,
    val adjustmentParams: String? = null,
)

data class CraftClip(
    val id: String,
    val name: String,
    val track: String,
    val start: Long,
    val duration: Long,
    val selected: Boolean = false,
    val speed: Double? = null,
    val reverse: Boolean? = null,
    val opacitySnapshot: CraftVideoOpacitySnapshot? = null,
    val rotationSnapshot: CraftVideoRotationSnapshot? = null,
    val scaleSnapshot: CraftVideoScaleSnapshot? = null,
    val positionSnapshot: CraftVideoPositionSnapshot? = null,
    val enabled: Boolean? = null,
    val trackLocked: Boolean? = null,
    val trackEnabled: Boolean? = null,
    val flipSnapshot: CraftVideoFlipSnapshot? = null,
    val gainSnapshot: CraftClipGainSnapshot? = null,
    val linkId: Long? = null,
)

data class CraftActiveTypeInfo(
    val layerId: String,
    val text: String,
    val font: String,
    val size: Float,
    val color: String,
    val align: String,
    val direction: String,
    val fauxBold: Boolean = false,
    val fauxItalic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val tracking: Float = 0f,
    val leading: Float? = null,
)

data class CraftActiveShapeInfo(
    val layerId: String,
    val kind: String,
    val fillHex: String?,
    val strokeHex: String?,
    val strokeWidth: Float,
    val cornerRadius: Float,
    val sides: Int = 5,
    val starRatio: Float = 0.48f,
)

enum class CraftVectorizeBudget(val id: String, val tokens: Int) {
    FAST("fast", 4_096),
    STANDARD("standard", 8_192),
    DETAILED("detailed", 14_336),
}

enum class CraftVectorizeMode(
    val id: String,
    val defaultTemp: Float,
    val autoStripBg: Boolean,
    val defaultBudget: CraftVectorizeBudget = CraftVectorizeBudget.STANDARD,
) {
    LOGO("logo", 0.0f, true, CraftVectorizeBudget.STANDARD),
    DIAGRAM("diagram", 0.1f, false, CraftVectorizeBudget.STANDARD),
    SKETCH("sketch", 0.25f, true, CraftVectorizeBudget.STANDARD),
    POSTER("poster", 0.65f, false, CraftVectorizeBudget.DETAILED),
}

enum class CraftVectorizeScope(val id: String) {
    CANVAS("canvas"),
    LAYER("layer"),
    SELECTION("selection"),
    CUTOUT("cutout"),
}

enum class CraftVectorizeTarget(val id: String) {
    SMART_OBJECT("smart_object"),
    SHAPES("shapes"),
    PATHS("paths"),
}

enum class CraftSvgFxPreset(val id: String) {
    GOLD_FOIL("gold_foil"),
    STICKER_OUTLINE("sticker_outline"),
    DROP_SHADOW("drop_shadow"),
    OUTER_GLOW("outer_glow"),
}

data class CraftSvgSwatch(
    val hex: String,
    val count: Int,
)

data class CraftSavedSvgOverlay(
    val id: String,
    val name: String,
    val path: String,
    val elementCount: Int,
)

data class CraftSvgStudioState(
    val configured: Boolean = false,
    val serverLabel: String = "",
    val running: Boolean = false,
    val continuing: Boolean = false,
    val earlyStopping: Boolean = false,
    val statusText: String? = null,
    val streamedTokens: Int = 0,
    val passTargetTokens: Int = CraftVectorizeBudget.STANDARD.tokens,
    val liveTokPerSec: Double = 0.0,
    val elementCount: Int = 0,
    val byteCount: Int = 0,
    val complete: Boolean = false,
    val stopReason: String? = null,
    val canContinue: Boolean = false,
    val contextUsed: Int = 0,
    val contextMax: Int = 16_384,
    val hasLegacyF16Vision: Boolean = false,
    val mode: CraftVectorizeMode = CraftVectorizeMode.LOGO,
    val scope: CraftVectorizeScope = CraftVectorizeScope.CANVAS,
    val budget: CraftVectorizeBudget = CraftVectorizeBudget.STANDARD,
    val temperature: Float = 0.0f,
    val stripBackground: Boolean = true,
    val simplifyPaths: Boolean = true,
    val rawSvg: String? = null,
    val processedSvg: String? = null,
    val geometryJson: String? = null,
    val linkedLayerId: String? = null,
    val linkedLayerName: String? = null,
    val linkedLayerPreexisting: Boolean = false,
    val recoveredFromDraft: Boolean = false,
    val palette: List<CraftSvgSwatch> = emptyList(),
    val selectedSwatchHex: String? = null,
    val activeLayerIsSvg: Boolean = false,
    val activeLayerId: String? = null,
    val activeLayerName: String? = null,
    val activeLayerSvg: String? = null,
    val activeLayerPalette: List<CraftSvgSwatch> = emptyList(),
    val activeLayerElements: Int = 0,
    val activeLayerBytes: Int = 0,
    val activeLayerHasCheckpoint: Boolean = false,
    val activeLayerTraceComplete: Boolean = false,
    val activeLayerCanContinue: Boolean = false,
    val activeLayerStopReason: String? = null,
    val activeLayerTokens: Int = 0,
    val activeLayerContextUsed: Int = 0,
    val activeLayerContextMax: Int = 16_384,
    val activeLayerStripBackground: Boolean = true,
    val activeLayerSimplifyPaths: Boolean = true,
    val resumableLayerId: String? = null,
    val resumableLayerName: String? = null,
    val resumableLayerElements: Int = 0,
    val savedOverlays: List<CraftSavedSvgOverlay> = emptyList(),
    val openPanelToken: Int = 0,
    val isolatedGridPreview: Boolean = false,
    val editabilityEditableShapes: Int = 0,
    val editabilityRasterizedLayers: Int = 0,
    val editabilityGroupCount: Int = 0,
    val editabilityWarnings: List<String> = emptyList(),
)

data class CraftLayerGenState(
    val configured: Boolean = false,
    val serverLabel: String = "",
    val deviceLabel: String = "",
    val supportsFast: Boolean = true,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val stageText: String? = null,
    val elapsedSeconds: Int = 0,
    val layers: Int = 6,
    val resolution: Int = 512,
    val speed: String = "exact",
    val prompt: String = "",
    val planText: String = "",
    val usePlanMode: Boolean = false,
    val seedText: String = "",
    val hideOriginalAfterSplit: Boolean = true,
    val lastSplitCount: Int = 0,
    val lastError: String? = null,
    val activeJobId: String? = null,
)

data class CraftWorkspaceState(
    val projectId: String = "",
    val title: String = "",
    val photo: Boolean = true,
    val language: AppLanguage = AppLanguage.EN,
    val image: ImageBitmap? = null,
    /** Last committed photo frame, retained while a draft is rendered. */
    val committedImage: ImageBitmap? = null,
    val committedFrameRevision: String? = null,
    val photoLaneA: PhotoLaneAState? = null,
    /** Engine-rendered previews of single commands on the committed photo, for the filter gallery. */
    val thumbnails: Map<String, ImageBitmap> = emptyMap(),
    /** The revision the thumbnails were rendered at; they are dropped when it changes. */
    val thumbnailsRevision: String? = null,
    /** Commands the engine refused to preview here; the gallery leaves them out. */
    val thumbnailsFailed: Set<String> = emptySet(),
    /** The video engine's own list of effects, loaded when the Effects gallery opens. */
    val videoEffects: List<CraftVideoLook> = emptyList(),
    /** Video-only comparison frame rendered at the draft's explicit review time. */
    val draftBeforeImage: ImageBitmap? = null,
    val width: Int = 0,
    val height: Int = 0,
    val busy: Boolean = false,
    val previewBusy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val canUndoDraft: Boolean = false,
    val canRedoDraft: Boolean = false,
    val draftCount: Int = 0,
    /** Projection of authoritative ordered FilmCraft parameter drafts; excludes photo/generic edits. */
    val videoParameterDrafts: Map<CraftVideoParameterKey, CraftVideoParameterValue> = emptyMap(),
    val videoTransitionContext: CraftVideoTransitionContext? = null,
    val transitionReviewStep: Int = 2,
    val transitionRemovalContext: CraftTransitionRemovalContext? = null,
    val videoTrimContext: CraftVideoTrimContext? = null,
    val clipToggleContext: CraftClipToggleContext? = null,
    val clipFitContext: CraftClipFitContext? = null,
    val clipRenameContext: CraftClipRenameContext? = null,
    val clipUnlinkContext: CraftClipUnlinkContext? = null,
    val audioTrackMuteContext: CraftAudioTrackMuteContext? = null,
    val audioTrackSoloContext: CraftAudioTrackSoloContext? = null,
    val audioFadeContext: CraftAudioFadeContext? = null,
    val videoSlipContext: CraftVideoSlipContext? = null,
    val videoRollContext: CraftVideoRollContext? = null,
    val videoMoveContext: CraftVideoMoveContext? = null,
    val videoDuplicateDraft: Boolean = false,
    val videoSpeedImpact: CraftVideoSpeedImpactSnapshot? = null,
    val videoCropContext: CraftVideoCropContext? = null,
    val videoCropDraft: CraftVideoCropDraft? = null,
    val videoGradeContext: CraftVideoGradeContext? = null,
    val videoGradeDraft: CraftVideoGradeDraft? = null,
    val videoEffectStackContext: CraftVideoEffectStackContext? = null,
    val activeVideoSequenceId: String? = null,
    val videoTitleContext: CraftVideoTitleContext? = null,
    val videoTitleDraft: CraftVideoTitleDraft? = null,
    /** Whether the experimental gain audition path is available; this is not device verification. */
    val gainAuditionExperimentalAvailable: Boolean = false,
    val gainAuditionActive: Boolean = false,
    val gainAuditionReviewed: Boolean = false,
    val previewReady: Boolean = false,
    val revision: String = "0",
    val tools: List<CraftTool> = emptyList(),
    val selectedTool: String? = null,
    val parameters: Map<String, String> = emptyMap(),
    val query: String = "",
    val category: String? = null,
    val panel: CraftPanel = CraftPanel.ADJUST,
    val layers: List<CraftLayer> = emptyList(),
    val photoLayerTarget: PhotoCraftLayerTarget? = null,
    val photoLayerBlendTarget: PhotoCraftLayerBlendTarget? = null,
    val photoLayerTranslateContext: PhotoCraftLayerTranslateContext? = null,
    val photoLayerMaskContext: PhotoCraftLayerMaskContext? = null,
    val photoMaskPropertiesContext: PhotoCraftMaskPropertiesContext? = null,
    val photoSelectionBounds: PhotoCraftSelectionBounds? = null,
    val photoSelectionContext: PhotoCraftSelectionContext? = null,
    val photoInspectionDigest: String? = null,
    val clips: List<CraftClip> = emptyList(),
    /** Read-only FilmCraft clip previews scoped to the inspected sequence and revision. */
    val timelineStrips: Map<String, ImageBitmap> = emptyMap(),
    val time: Long = 0,
    val duration: Long = 0,
    /** False until FilmCraft has acknowledged the displayed timeline position. */
    val timelineSeekReady: Boolean = true,
    val result: String? = null,
    /** Export is active even when the backend cannot report a percentage. */
    val exportActive: Boolean = false,
    /** Requested initial settings only. The editor still requires explicit confirmation and a destination. */
    val videoExportPresetId: String? = null,
    val photoExportFormatId: String? = null,
    /** Cancellation was requested; native work may still be stopping. */
    val exportCancelling: Boolean = false,
    val exportProgress: Float? = null,
    /** The native render is complete and the destination provider is receiving the file. */
    val exportSaving: Boolean = false,
    val exportRetryAvailable: Boolean = false,
    val playing: Boolean = false,
    val sampleRate: Int = 48000,
    val canvasGeometryStable: Boolean = true,
    val stagedTools: Set<String> = emptySet(),
    /** Font families reported by PhotoCraft's Rust FontDb (bundled Arabic + system + imported). */
    val availableFonts: List<String> = emptyList(),
    /** Brush preset names reported by PhotoCraft's Rust brush preset library. */
    val brushPresets: List<String> = emptyList(),
    /** Keyed secondary drafts (e.g. fx:warp, fx:stroke, fx:shadow, fx:glow, fx:gradient). */
    val secondaryDrafts: Map<String, String> = emptyMap(),
    /** Last hex color sampled via native Rust Eyedropper (`document.sampleColor`). */
    val sampledColorHex: String? = null,
    /** Live metadata for the currently selected Type layer (for in-place editing). */
    val activeTypeInfo: CraftActiveTypeInfo? = null,
    /** Live metadata for the currently selected Shape layer (for in-place editing). */
    val activeShapeInfo: CraftActiveShapeInfo? = null,
    /** Live Unlimited-SVG vectorization, streaming progress, palette recolor & video overlay state. */
    val svgStudio: CraftSvgStudioState = CraftSvgStudioState(),
    /** Live cocktailpeanut/layergen (Ming-Image 0.2 Design-Layer) AI layer-splitting state. */
    val layerGen: CraftLayerGenState = CraftLayerGenState(),
    /** Restored photo dock item name (e.g. DRAW, SHAPES, VECTORIZE) when recovering a session/draft. */
    val restoredDockName: String? = null,
    val restoredDockToken: Int = 0,
    /** Saved personal Photo recipes synced from CraftRecipeRepository for the in-editor Presets dock. */
    val savedPhotoRecipes: List<SavedCraftRecipe> = emptyList(),
)

enum class CraftPanel {
    ADJUST,
    CROP,
    PAINT,
    SELECT,
    LAYERS,
    TIMELINE,
    AUDIO,
    TEXT,
    TOOLS,
    EXPORT,
}
