package dev.hearth.core.automation

import dev.hearth.editor.core.*
import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject

class LocalEditPlannerTest {
    private val photo =
        EditorProject(
            id = "photo",
            title = "Fixture",
            kind = ProjectKind.PHOTO,
            assets =
                listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/source.png", "source.png")),
        )

    private fun candidates() = LocalEditPlanner.photo(photo, "a".repeat(64), PhotoFrame(601, 400))

    @Test
    fun ambiguousHalfRequiresPersonAndUnknownIntentDoesNotSilentlyRunSubset() {
        assertEquals(
            QuickEdit.ChooseHalf,
            LocalEditPlanner.quickPhoto("Hey turn this photo black and white crop half of it"),
        )
        assertEquals(
            QuickEdit.Ready("photo.bw_half.right"),
            LocalEditPlanner.quickPhoto(
                "Hey turn this photo black and white crop half of it",
                HalfToKeep.RIGHT,
            ),
        )
        assertEquals(
            QuickEdit.Unsupported,
            LocalEditPlanner.quickPhoto("Make this photo black and white and upload it"),
        )
        assertEquals(
            QuickEdit.Unsupported,
            LocalEditPlanner.quickPhoto("crop the left and right half"),
        )
    }

    @Test
    fun requestedCompoundPersistsOnceAndUndoRestoresSourceAcrossReplay() {
        val candidate = candidates().single { it.id == "photo.bw_half.right" }
        val checkpoint = ProjectCheckpoint(0, photo)
        val appended =
            assertIs<AppendResult.Ready>(
                AutosaveJournal.prepareAppend(checkpoint, 0, candidate.command)
            )
        val recovered =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(checkpoint, appended.record))
                .state
        assertEquals(1L, recovered.revision)
        val document = ProjectCodec.decode(ProjectCodec.encode(recovered.project))
        assertTrue(document.blackAndWhiteEnabled())
        assertEquals(PhotoEdit(PhotoEditKind.CROP, 301, 0, 300, 400), document.photoEdits.last())
        assertEquals(
            photo,
            DocumentCommand.UndoPhotoEdit.applyTo(document)
                .copy(photoUndoGroups = null, photoRedoGroups = null, redoEdits = emptyList()),
        )
        assertEquals(
            document,
            DocumentCommand.RedoPhotoEdit.applyTo(DocumentCommand.UndoPhotoEdit.applyTo(document)),
        )
    }

    @Test
    fun candidateRefusesDifferentRevisionAndOnePixelCropIsNotOffered() {
        val command = candidates().first()
        assertFailsWith<IllegalArgumentException> { command.evaluate(photo, "b".repeat(64)) }
        assertFalse(LocalEditPlanner.photo(photo, "a", PhotoFrame(1, 1)).any { "half" in it.id })
    }

    @Test
    fun savedBlackWhiteIsNotStackedInCompoundCrop() {
        val grey = SetBlackAndWhite(true).applyTo(photo)
        val candidate =
            LocalEditPlanner.photo(grey, "a", PhotoFrame(601, 400)).single {
                it.id == "photo.bw_half.left"
            }
        val result = candidate.evaluate(grey, "a")
        assertEquals(1, result.photoEdits.count { it.kind == PhotoEditKind.GRAYSCALE })
        assertTrue(result.blackAndWhiteEnabled())
    }

    @Test
    fun videoCandidateTargetsSpecificSourceAndOneUndoRestoresTimeline() {
        val first = ProjectAsset("a", AssetKind.VIDEO, "assets/a.mp4", "a.mp4")
        val second = ProjectAsset("b", AssetKind.VIDEO, "assets/b.mp4", "b.mp4")
        val base =
            EditorProject(
                id = "video",
                title = "Video",
                kind = ProjectKind.VIDEO,
                assets = listOf(first, second),
                tracks =
                    listOf(
                        TimelineTrack(
                            "v1",
                            TrackKind.VIDEO,
                            listOf(
                                TimelineClip("one", "a", 0, 0, 2000000),
                                TimelineClip("two", "b", 2000000, 1000000, 5000000),
                            ),
                        )
                    ),
            )
        assertTrue(LocalEditPlanner.video(base, "a", "removed-clip").isEmpty())
        val candidate =
            LocalEditPlanner.video(base, "a", "two").single { it.id == "video.half.last" }
        val result = candidate.evaluate(base, "a")
        assertEquals(3000000L, result.timelineSequencePlan().clips.last().inUs)
        assertEquals(first, result.timelineSequencePlan().clips.first().asset)
        assertEquals(base, UndoVideoEdit.applyTo(result).copy(videoHistory = null))
    }

    private fun request() =
        DecisionRequest(
            requestId = "request",
            projectId = "photo",
            baseRevision = "a",
            instruction = "crop half",
            context = buildJsonObject {},
            candidates =
                listOf(
                    DecisionCandidate("left", "Keep left half"),
                    DecisionCandidate("keep_current", "Abstain"),
                ),
        )

    private fun result() =
        DecisionResult(
            requestId = "request",
            projectId = "photo",
            baseRevision = "a",
            backend =
                DecisionBackendInfo("model", "a".repeat(40), "b".repeat(64), "offline", "host"),
            scoreKind = "cosine_similarity",
            ranked = listOf(DecisionScore("left", .6), DecisionScore("keep_current", .2)),
            selectedCandidateId = "left",
            elapsedMs = 100,
        )

    @Test
    fun foreignIdsStaleResultsDuplicateScoresAndNonFiniteNumbersAreRejected() {
        val valid = result()
        assertEquals(valid, DecisionProtocol.validate(valid, request()))
        for (bad in
            listOf(
                valid.copy(baseRevision = "changed"),
                valid.copy(selectedCandidateId = "delete_everything"),
                valid.copy(ranked = listOf(DecisionScore("left", Double.NaN))),
                valid.copy(ranked = listOf(DecisionScore("left", .2), DecisionScore("left", .5))),
                valid.copy(scoreKind = "confidence"),
            )) assertFailsWith<IllegalArgumentException> {
            DecisionProtocol.validate(bad, request())
        }
    }

    @Test
    fun negativeCosineIsNotProbabilityAndAbstainCannotApply() {
        assertEquals(
            -.2,
            DecisionProtocol.validate(
                    result().copy(ranked = listOf(DecisionScore("left", -.2))),
                    request(),
                )
                .ranked
                .single()
                .score,
        )
        assertFailsWith<IllegalArgumentException> {
            DecisionProtocol.validate(
                result()
                    .copy(scoreKind = "probability", ranked = listOf(DecisionScore("left", -.2))),
                request(),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DecisionProtocol.validate(
                result().copy(selectedCandidateId = "keep_current"),
                request(),
            )
        }
    }
}
