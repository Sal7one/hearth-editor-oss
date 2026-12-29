package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A reversible bounded timeline state. Private media files are retained separately by the host. */
@Serializable
data class VideoSnapshot(val assets: List<ProjectAsset>, val tracks: List<TimelineTrack>)

/** Undo and redo are chronological; the last snapshot is the next one to restore. */
@Serializable
data class VideoHistoryState(
    val undo: List<VideoSnapshot> = emptyList(),
    val redo: List<VideoSnapshot> = emptyList(),
)

object VideoHistory {
    /** Total retained undo plus redo states; a new edit evicts the oldest undo state. */
    const val MAX_STATES: Int = 16
    const val MAX_ASSETS_PER_STATE: Int = 128

    /**
     * Validates history against the same schema and executable V1/A1 rules as the live document.
     */
    fun requireRules(project: EditorProject) {
        val history = project.videoHistory ?: return
        require(project.kind == ProjectKind.VIDEO) { "Only a video project carries video history" }
        require(history.undo.size + history.redo.size <= MAX_STATES) {
            "Video history is too large"
        }
        val identities = mutableMapOf<String, ProjectAsset>()
        val pathOwners = mutableMapOf<String, String>()
        (listOf(VideoSnapshot(project.assets, project.tracks)) + history.undo + history.redo)
            .forEach { snapshot ->
                require(snapshot.assets.size <= MAX_ASSETS_PER_STATE) {
                    "Video history has too many assets"
                }
                val restored =
                    project.copy(
                        assets = snapshot.assets,
                        tracks = snapshot.tracks,
                        videoHistory = null,
                    )
                DocumentSchema.requireRules(restored)
                restored.timelineSequencePlan()
                snapshot.assets.forEach { asset ->
                    val prior = identities.put(asset.id, asset)
                    require(prior == null || prior == asset) {
                        "An asset identity changed inside video history"
                    }
                    val priorOwner = pathOwners.put(asset.relativePath.lowercase(), asset.id)
                    require(priorOwner == null || priorOwner == asset.id) {
                        "An asset path changed owner inside video history"
                    }
                }
            }
    }

    /** All files a storage cleanup must keep, including removed media needed by undo or redo. */
    fun retainedAssets(project: EditorProject): List<ProjectAsset> =
        (project.assets +
                project.videoHistory
                    ?.let { (it.undo + it.redo).flatMap(VideoSnapshot::assets) }
                    .orEmpty())
            .distinctBy(ProjectAsset::id)
}

/** Wrap one typed edit, or one atomic compound edit, so it adds exactly one durable undo state. */
@Serializable
@SerialName("video.edit")
data class RecordVideoEdit(val command: DocumentCommand) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject {
        require(project.kind == ProjectKind.VIDEO) { "Video history needs a video project" }
        require(
            command !is RecordVideoEdit && command != UndoVideoEdit && command != RedoVideoEdit
        ) {
            "A history command cannot be nested"
        }
        DocumentSchema.requireRules(project)
        project.timelineSequencePlan()
        val changed = command.applyTo(project)
        require(changed.copy(assets = project.assets, tracks = project.tracks) == project) {
            "A video edit can only change assets and tracks"
        }
        if (changed == project) return project
        val undo =
            (project.videoHistory?.undo.orEmpty() + VideoSnapshot(project.assets, project.tracks))
                .takeLast(VideoHistory.MAX_STATES)
        return changed
            .copy(videoHistory = VideoHistoryState(undo = undo))
            .also(DocumentSchema::requireRules)
    }
}

@Serializable
@SerialName("video.undo")
data object UndoVideoEdit : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject {
        DocumentSchema.requireRules(project)
        require(project.kind == ProjectKind.VIDEO) { "Undo needs a video project" }
        val history = project.videoHistory ?: return project
        val snapshot = history.undo.lastOrNull() ?: return project
        return project
            .copy(
                assets = snapshot.assets,
                tracks = snapshot.tracks,
                videoHistory =
                    VideoHistoryState(
                        undo = history.undo.dropLast(1),
                        redo = history.redo + VideoSnapshot(project.assets, project.tracks),
                    ),
            )
            .also(DocumentSchema::requireRules)
    }
}

@Serializable
@SerialName("video.redo")
data object RedoVideoEdit : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject {
        DocumentSchema.requireRules(project)
        require(project.kind == ProjectKind.VIDEO) { "Redo needs a video project" }
        val history = project.videoHistory ?: return project
        val snapshot = history.redo.lastOrNull() ?: return project
        return project
            .copy(
                assets = snapshot.assets,
                tracks = snapshot.tracks,
                videoHistory =
                    VideoHistoryState(
                        undo = history.undo + VideoSnapshot(project.assets, project.tracks),
                        redo = history.redo.dropLast(1),
                    ),
            )
            .also(DocumentSchema::requireRules)
    }
}
