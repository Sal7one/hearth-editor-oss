package dev.hearth.feature.craft

import dev.hearth.core.model.CraftEditRecipe

sealed interface CraftAction {
    data object Back : CraftAction

    data class Panel(val panel: CraftPanel) : CraftAction

    /** Notify ViewModel of the currently open photo dock tool (DRAW, SHAPES, VECTORIZE, etc.) for crash-proof restore. */
    data class DockChanged(val dockName: String?) : CraftAction

    data class Query(val value: String) : CraftAction

    data class Category(val value: String?) : CraftAction

    data class SelectTool(val id: String, val previewFilter: Boolean = false) : CraftAction

    data class Parameters(val id: String, val json: String) : CraftAction

    data class SetVideoParameter(
        val key: CraftVideoParameterKey,
        val value: CraftVideoParameterValue,
    ) : CraftAction

    data class RemoveVideoParameter(val key: CraftVideoParameterKey) : CraftAction

    data class SetVideoCrop(val draft: CraftVideoCropDraft?) : CraftAction

    data class SetVideoGrade(val draft: CraftVideoGradeDraft?) : CraftAction

    data class SetVideoTitle(val draft: CraftVideoTitleDraft?) : CraftAction
    data object StageVideoDuplicate : CraftAction

    data object StartGainAudition : CraftAction
    data object StopGainAudition : CraftAction

    data class Stage(val id: String) : CraftAction
    data class RemoveDraft(val id: String) : CraftAction

    data class Gesture(val id: String, val json: String) : CraftAction

    data class Intensity(val id: String, val amount: Int) : CraftAction

    data class Run(val id: String) : CraftAction

    data object Apply : CraftAction
    data object ApplyAndOpenExport : CraftAction
    data object ApplyAndLeave : CraftAction

    data object Cancel : CraftAction

    data object Undo : CraftAction

    data object Redo : CraftAction

    data class SelectLayer(val id: String) : CraftAction

    data class SelectClip(val id: String) : CraftAction

    data class Seek(val time: Long) : CraftAction
    /** Review a staged transition at one of five frames without moving the playhead. */
    data class ReviewTransitionFrame(val step: Int) : CraftAction

    data object PlayPause : CraftAction

    data object OpenLaunchVideo : CraftAction
    data object AddMedia : CraftAction
    data object AddOverlay : CraftAction
    data object AddSoundtrack : CraftAction

    data class Export(val format: String, val options: String, val trimTransparent: Boolean = false) : CraftAction

    /** Export every visible/non-group layer as individual transparent PNGs packaged into a ZIP archive. */
    data class ExportAllLayersZip(val visibleOnly: Boolean) : CraftAction
    data class PickPhotoBatch(val format: String, val maxEdge: Int?, val recipeId: String?) : CraftAction

    /** Unhide all hidden layers in a single atomic native transaction. */
    data object ShowAllLayers : CraftAction

    /** Preview/apply a Photo starter or saved recipe directly inside the Photo workspace (offline-first). */
    data class ApplyPhotoPreset(val title: String, val recipe: CraftEditRecipe) : CraftAction

    /** Convert currently staged Photo edits into a reusable SavedCraftRecipe and persist it. */
    data class SaveCurrentPhotoRecipe(val name: String) : CraftAction

    /** Delete a saved personal Photo recipe from CraftRecipeRepository. */
    data class DeleteSavedPhotoRecipe(val id: String) : CraftAction

    data object CancelExport : CraftAction
    data object RetryExport : CraftAction
    data object DiscardExport : CraftAction

    data object ClearError : CraftAction

    /** Immediately clear any active (committed or staged) photo selection without discarding other edits. */
    data object ClearSelection : CraftAction

    /** Execute a safe, instant, undoable native layer command (visibility toggle, solo, color tag, group expand, mask ops). */
    data class LayerCommand(val id: String, val json: String = "{}") : CraftAction

    /** Render small engine previews of these commands on the current photo; read-only. */
    data class Thumbnails(val ids: List<String>) : CraftAction
    data class TimelineStrips(val ids: List<String>) : CraftAction

    /** Ask the video engine for its list of effects, for the Effects gallery. */
    data object LoadVideoEffects : CraftAction

    /** Stage one video effect, at a visible strength, on the selected clip or every clip. */
    data class StageVideoLook(val id: String) : CraftAction

    /** Load all font families currently registered in PhotoCraft's Rust FontDb. */
    data object LoadFonts : CraftAction

    /** Open the OS file picker to import a custom TTF/OTF/variable font into PhotoCraft. */
    data object ImportFont : CraftAction

    /** Load saved/imported brush preset names from PhotoCraft's Rust brush store. */
    data object LoadBrushPresets : CraftAction

    /** Open the OS picker to import an image stamp into PhotoCraft's brush presets. */
    data object ImportBrushImage : CraftAction

    /** Open the OS picker to import a Photoshop .abr brush pack into PhotoCraft. */
    data object ImportBrushAbr : CraftAction

    /** Stage a keyed follow-up command (such as warp or layer style FX) that composes after primary edits. */
    data class StageSecondary(val key: String, val id: String, val json: String) : CraftAction

    /** Remove a keyed follow-up draft command (such as disabling an FX or warp). */
    data class RemoveSecondary(val key: String) : CraftAction

    /** Sample a pixel color natively via PhotoCraft's `document.sampleColor` and route to a tool color field. */
    data class SampleColor(
        val x: Int,
        val y: Int,
        val targetToolId: String,
        val colorField: String = "color",
    ) : CraftAction

    /** Open the Unlimited-SVG server setup card in AI models settings. */
    data object ImportSvgForReview : CraftAction
    data object OpenSvgServerSettings : CraftAction

    /** Open AI models settings to configure a cocktailpeanut/layergen server. */
    data object OpenLayerGenSettings : CraftAction

    /** Update LayerGen split parameters (layer count, resolution, speed, prompt/plan, seed). */
    data class ConfigureLayerGen(
        val layers: Int? = null,
        val resolution: Int? = null,
        val speed: String? = null,
        val prompt: String? = null,
        val planText: String? = null,
        val usePlanMode: Boolean? = null,
        val seedText: String? = null,
        val hideOriginalAfterSplit: Boolean? = null,
    ) : CraftAction

    /** Probe the configured LayerGen server (/studio/health) to display GPU & speed capabilities. */
    data object ProbeLayerGenServer : CraftAction

    /** Submit the current photo to LayerGen and import returned transparent PNGs as editable layers. */
    data object StartLayerGenSplit : CraftAction

    /** Cancel an active LayerGen split job on both client and server. */
    data object CancelLayerGenSplit : CraftAction

    /** Open the Photo Vectorize panel directly (from Layers, Select, or AI). */
    data class OpenVectorizeStudio(
        val scope: CraftVectorizeScope? = null,
        val mode: CraftVectorizeMode? = null,
        val autoStart: Boolean = false,
    ) : CraftAction

    /** Update Vectorize preset, scope, budget, or temperature before running. */
    data class ConfigureVectorize(
        val mode: CraftVectorizeMode? = null,
        val scope: CraftVectorizeScope? = null,
        val temperature: Float? = null,
        val budget: CraftVectorizeBudget? = null,
    ) : CraftAction

    /** Stream Unlimited-SVG inference on the selected photo scope. */
    data class StartVectorize(
        val mode: CraftVectorizeMode,
        val scope: CraftVectorizeScope,
        val temperature: Float,
        val stripBackground: Boolean,
        val simplifyPaths: Boolean,
        val maxTokens: Int? = null,
    ) : CraftAction

    /** Resume an incomplete or paused SVG trace seamlessly from live KV cache / prefix prefill. */
    data class ContinueVectorize(
        val additionalTokens: Int = 6_144,
    ) : CraftAction

    /** Load a saved SVG Smart Layer's checkpoint and continue tracing it in-place. */
    data class ContinueSavedSvgLayer(
        val layerId: String? = null,
        val additionalTokens: Int = 6_144,
    ) : CraftAction

    /** Close Vectorize review mode while keeping the already-saved SVG Smart Layer & checkpoint. */
    data object FinishVectorizeReview : CraftAction

    /** Re-run Rust SVG cleanup on a saved SVG Smart Layer using its persisted raw checkpoint. */
    data class UpdateActiveLayerSvgCleanup(
        val stripBackground: Boolean,
        val simplifyPaths: Boolean,
    ) : CraftAction

    /** Pause streaming cleanly and keep all SVG strokes received so far (KV cache stays live for Continue). */
    data object StopVectorizeKeep : CraftAction

    /** Cancel streaming and clear the live vector preview. */
    data object CancelVectorize : CraftAction

    /** Re-run Rust SVG cleanup (strip background, simplify decimals / prune dust) on the previewed SVG. */
    data class UpdateSvgCleanup(
        val stripBackground: Boolean,
        val simplifyPaths: Boolean,
    ) : CraftAction

    /** Toggle Vectorize preview between overlaid on the original photo and isolated on a transparency grid. */
    data class SetSvgPreviewMode(val isolatedGrid: Boolean) : CraftAction

    /** Select an extracted palette swatch to recolor. */
    data class SelectSvgSwatch(val hex: String?) : CraftAction

    /** Replace one color across fills/strokes in Rust (on preview SVG or live active SVG layer). */
    data class RecolorSvgSwatch(
        val fromHex: String,
        val toHex: String,
        val applyToActiveLayer: Boolean = false,
    ) : CraftAction

    /** Commit the traced SVG into PhotoCraft as Smart Object, Editable Shapes, or Vector Paths. */
    data class ApplyVectorize(
        val target: CraftVectorizeTarget,
        val layerName: String = "Vectorized SVG",
    ) : CraftAction

    /** Apply a 1-tap Layer FX preset (Gold Foil, Sticker Outline, Drop Shadow, Glow) to the active SVG layer. */
    data class ApplySvgPresetFx(val preset: CraftSvgFxPreset) : CraftAction

    /** Export the current traced or active SVG layer as a standalone `.svg` file. */
    data object ExportCurrentSvg : CraftAction

    /** Export the current traced or active SVG as a crisp transparent RGBA PNG rendered in Rust. */
    data object ExportCurrentSvgPng : CraftAction

    /** Save the current traced or active SVG into the shared Video Overlay library. */
    data class SaveSvgToVideoOverlays(val name: String) : CraftAction

    /** Rasterize a saved SVG overlay in Rust and place it on an upper video track (`V2+`) at the playhead. */
    data class PlaceVideoSvgOverlay(val overlayId: String) : CraftAction

    /** Vectorize the current video frame via Unlimited-SVG and place it as a transparent overlay on `V2+`. */
    data class VectorizeVideoFrameOverlay(
        val mode: CraftVectorizeMode = CraftVectorizeMode.LOGO,
        val stripBackground: Boolean = true,
    ) : CraftAction
}
