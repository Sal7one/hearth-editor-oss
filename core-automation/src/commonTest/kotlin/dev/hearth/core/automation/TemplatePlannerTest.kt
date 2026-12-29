package dev.hearth.core.automation

import dev.hearth.core.model.CanvasSpec
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProjectTemplate
import dev.hearth.core.model.WorkflowStep
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class TemplatePlannerTest {
    private val portrait =
        ProjectTemplate(
            "t1",
            "Portrait post",
            MediaProjectKind.PHOTO,
            canvas = CanvasSpec(1080, 1350),
            createdAtEpochMs = 10,
        )
    private val photo =
        EditorProject(
            id = "p1",
            title = "Red",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red.png")),
        )
    private val available = setOf(TemplateCapabilities.PHOTO_CROP)

    private fun ready(plan: TemplatePlan) = assertIs<TemplatePlan.Ready>(plan).candidate

    @Test
    fun squarePhotoGetsOneCentredCropToTheTemplateAspect() {
        val candidate =
            ready(TemplatePlanner.plan(portrait, photo, 4, PhotoFrame(600, 600), available))
        assertEquals(
            DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.CROP, 60, 0, 480, 600)),
            candidate.command,
        )
        assertEquals(PhotoFrame(480, 600), candidate.after)
        assertEquals(4 to 5, candidate.aspectWidth to candidate.aspectHeight)
        assertEquals(4L, candidate.baseRevision)
        assertEquals("template:t1@10/project:p1@r4/crop:60,0,480x600", candidate.id)
        assertEquals(
            PhotoFrame(480, 600),
            PhotoFrame(600, 600).after(photo.addPhotoEdit(candidate.command.edit).photoEdits),
        )
    }

    @Test
    fun tallPhotoIsCroppedVerticallyAndOddRemaindersStayInside() {
        val wide = portrait.copy(canvas = CanvasSpec(1920, 1080))
        val candidate = ready(TemplatePlanner.plan(wide, photo, 0, PhotoFrame(601, 999), available))
        assertEquals(PhotoEdit(PhotoEditKind.CROP, 0, 330, 601, 338), candidate.command.edit)
        assertEquals(16 to 9, candidate.aspectWidth to candidate.aspectHeight)
    }

    @Test
    fun unsupportedTemplatesAndTargetsAreBlockedWithAReason() {
        val video =
            photo.copy(
                kind = ProjectKind.VIDEO,
                assets = listOf(photo.assets.single().copy(kind = AssetKind.VIDEO)),
            )
        val resize =
            portrait.copy(steps = listOf(WorkflowStep.ResizePhoto("s1", CanvasSpec(1080, 1350))))
        listOf(
                TemplatePlanner.plan(
                    portrait.copy(kind = MediaProjectKind.VIDEO),
                    photo,
                    0,
                    PhotoFrame(600, 600),
                    available,
                ) to TemplateBlock.NotPhotoTemplate,
                TemplatePlanner.plan(portrait, video, 0, PhotoFrame(600, 600), available) to
                    TemplateBlock.NotPhotoProject,
                TemplatePlanner.plan(
                    portrait.copy(canvas = null),
                    photo,
                    0,
                    PhotoFrame(600, 600),
                    available,
                ) to TemplateBlock.NoCanvas,
                TemplatePlanner.plan(resize, photo, 0, PhotoFrame(600, 600), available) to
                    TemplateBlock.MissingCapabilities(setOf("photo.resize")),
                TemplatePlanner.plan(portrait, photo, 0, PhotoFrame(600, 600), emptySet()) to
                    TemplateBlock.MissingCapabilities(setOf(TemplateCapabilities.PHOTO_CROP)),
                TemplatePlanner.plan(portrait, photo, 0, PhotoFrame(480, 600), available) to
                    TemplateBlock.AlreadyMatches,
            )
            .forEach { (plan, reason) -> assertEquals(TemplatePlan.Blocked(reason), plan) }
    }

    @Test
    fun applyTimeChangesToRevisionTemplateOrFrameBlockTheReviewedCandidate() {
        val reviewed =
            ready(TemplatePlanner.plan(portrait, photo, 4, PhotoFrame(600, 600), available))
        assertEquals(
            TemplatePlan.Ready(reviewed),
            TemplatePlanner.revalidate(
                reviewed,
                portrait,
                photo,
                4,
                PhotoFrame(600, 600),
                available,
            ),
        )
        assertEquals(
            TemplatePlan.Blocked(TemplateBlock.StaleRevision(4, 5)),
            TemplatePlanner.revalidate(
                reviewed,
                portrait,
                photo,
                5,
                PhotoFrame(600, 600),
                available,
            ),
        )
        assertEquals(
            TemplatePlan.Blocked(TemplateBlock.TemplateChanged),
            TemplatePlanner.revalidate(
                reviewed,
                portrait.copy(updatedAtEpochMs = 11),
                photo,
                4,
                PhotoFrame(600, 600),
                available,
            ),
        )
        assertEquals(
            TemplatePlan.Blocked(TemplateBlock.PreviewChanged),
            TemplatePlanner.revalidate(
                reviewed,
                portrait,
                photo,
                4,
                PhotoFrame(800, 600),
                available,
            ),
        )
        assertEquals(
            TemplatePlan.Blocked(
                TemplateBlock.MissingCapabilities(setOf(TemplateCapabilities.PHOTO_CROP))
            ),
            TemplatePlanner.revalidate(
                reviewed,
                portrait,
                photo,
                4,
                PhotoFrame(600, 600),
                emptySet(),
            ),
        )
    }

    @Test
    fun frameFoldMatchesEngineSizeRules() {
        val edits =
            listOf(
                PhotoEdit(PhotoEditKind.ROTATE_90),
                PhotoEdit(PhotoEditKind.FLIP_HORIZONTAL),
                PhotoEdit(PhotoEditKind.CROP, 10, 20, 300, 400),
                PhotoEdit(PhotoEditKind.ROTATE_270),
                PhotoEdit(PhotoEditKind.GRAYSCALE),
            )
        assertEquals(PhotoFrame(400, 300), PhotoFrame(800, 600).after(edits))
        assertEquals(
            PhotoFrame(300, 400),
            PhotoFrame(800, 600)
                .after(
                    listOf(
                        PhotoEdit(
                            PhotoEditKind.RESIZE,
                            width = 300,
                            height = 400,
                            resizePolicy = dev.hearth.editor.core.PhotoResizePolicy(),
                        )
                    )
                ),
        )
        assertFailsWith<IllegalArgumentException> {
            PhotoFrame(100, 100).after(listOf(PhotoEdit(PhotoEditKind.CROP, 50, 0, 60, 10)))
        }
    }
}
