package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhotoFilterEditTest {
    private val base = fixturePhoto.copy(redoEdits = emptyList())
    private val edits =
        listOf(
            PhotoAdjustments.hue(-30),
            PhotoAdjustments.sepia(40),
            PhotoAdjustments.invert(100),
            PhotoAdjustments.blur(25),
            PhotoAdjustments.sharpen(60),
        )
    private val percentFactories: Map<PhotoEditKind, (Int) -> PhotoEdit> =
        mapOf(
            PhotoEditKind.SEPIA to PhotoAdjustments::sepia,
            PhotoEditKind.INVERT to PhotoAdjustments::invert,
            PhotoEditKind.BLUR to PhotoAdjustments::blur,
            PhotoEditKind.SHARPEN to PhotoAdjustments::sharpen,
        )

    private fun shape(kind: String, amount: Int) =
        """
        "kind": "$kind",
        "x": 0,
        "y": 0,
        "width": 0,
        "height": 0,
        "amount": $amount
        """
            .trimIndent()
            .prependIndent("            ")

    @Test
    fun filterEditsAreOrdinaryHistoryEntriesWithAnAmount() {
        val doc = edits.fold(base) { d, e -> DocumentCommand.AddPhotoEdit(e).applyTo(d) }
        assertEquals(edits, doc.photoEdits.takeLast(5))
        assertEquals(edits, doc.basePhotoEdits().takeLast(5))
        assertTrue(edits.none { it.kind == PhotoEditKind.LAYER || it.layer != null })
        assertEquals(emptyList(), doc.photoLayers())
        assertFalse(PhotoLayers.usesLayers(doc))
        val mirror = ProjectCodec.encode(doc)
        assertEquals(doc, ProjectCodec.decode(mirror))
        assertEquals(mirror, ProjectCodec.encode(ProjectCodec.decode(mirror)))
        val checkpoint = ProjectCheckpoint(5, doc)
        val document = ProjectDocumentCodec.encode(checkpoint)
        assertEquals(DocumentRead.Opened(checkpoint, null), ProjectDocumentCodec.read(document))
        listOf("HUE" to -30, "SEPIA" to 40, "INVERT" to 100, "BLUR" to 25, "SHARPEN" to 60)
            .forEach { (kind, amount) -> assertTrue(shape(kind, amount) in mirror, kind) }
        // Edits older than the filter kinds keep the shape they always had.
        val toned = base.addPhotoEdit(PhotoAdjustments.exposure(35))
        assertTrue(shape("EXPOSURE", 35) in ProjectCodec.encode(toned))
    }

    @Test
    fun amountsMustStayInTheRangeOfTheirKind() {
        assertEquals(-180..180, PhotoAdjustments.HUE_RANGE)
        assertEquals(1..100, PhotoAdjustments.PERCENT_RANGE)
        listOf(-180, -179, -1, 1, 179, 180).forEach {
            assertEquals(PhotoEdit(PhotoEditKind.HUE, amount = it), PhotoAdjustments.hue(it))
        }
        listOf(-181, 0, 181, Int.MIN_VALUE, Int.MAX_VALUE).forEach {
            assertFailsWith<IllegalArgumentException>("hue $it") { PhotoAdjustments.hue(it) }
        }
        for ((kind, make) in percentFactories) {
            listOf(1, 2, 99, 100).forEach { assertEquals(PhotoEdit(kind, amount = it), make(it)) }
            listOf(Int.MIN_VALUE, -100, -1, 0, 101, 200).forEach {
                assertFailsWith<IllegalArgumentException>("$kind $it") { make(it) }
            }
        }
    }

    @Test
    fun filterEditsNeedAnAmountAndCarryNothingElse() {
        val layer = PhotoLayerEdit(PhotoLayerOp.ADD, PhotoLayer("l1", "layer-a", 0, 0, 100, true))
        for (kind in PhotoAdjustments.FILTER_KINDS) {
            listOf<() -> PhotoEdit>(
                    { PhotoEdit(kind) },
                    { PhotoEdit(kind, x = 1, amount = 10) },
                    { PhotoEdit(kind, y = 1, amount = 10) },
                    { PhotoEdit(kind, width = 1, amount = 10) },
                    { PhotoEdit(kind, height = 1, amount = 10) },
                    { PhotoEdit(kind, amount = 10, resizePolicy = PhotoResizePolicy()) },
                    { PhotoEdit(kind, amount = 10, layer = layer) },
                )
                .forEachIndexed { index, make ->
                    assertFailsWith<IllegalArgumentException>("$kind #$index") { make() }
                }
        }
        assertFailsWith<IllegalArgumentException> { PhotoEdit(PhotoEditKind.GRAYSCALE, amount = 5) }
        val good = ProjectCodec.encode(base.addPhotoEdit(PhotoAdjustments.sepia(40)))
        val damaged =
            listOf(
                good.replace("\"amount\": 40", "\"amount\": 101"),
                good.replace("\"amount\": 40", "\"amount\": 0"),
                good.replace("\"kind\": \"SEPIA\"", "\"kind\": \"VIGNETTE\""),
                good.replace(",\n            \"amount\": 40", ""),
            )
        damaged.forEach { text ->
            assertTrue(text != good)
            assertFailsWith<IllegalArgumentException>(text.takeLast(200)) {
                ProjectCodec.decode(text)
            }
        }
    }

    @Test
    fun layerFilterKindsShareTheNativeIdsAndRangesOfTheBaseEdits() {
        val natives =
            mapOf(
                "EXPOSURE" to 1,
                "CONTRAST" to 2,
                "HIGHLIGHTS" to 3,
                "SHADOWS" to 4,
                "SATURATION" to 5,
                "HUE" to 6,
                "SEPIA" to 7,
                "INVERT" to 8,
                "GRAYSCALE" to 9,
                "BLUR" to 10,
                "SHARPEN" to 11,
            )
        assertEquals(natives, PhotoFilterKind.entries.associate { it.name to it.native })
        for (kind in PhotoAdjustments.TONE_KINDS + PhotoAdjustments.FILTER_KINDS) {
            val range = PhotoFilterKind.valueOf(kind.name).range
            listOf(range.first, range.last).forEach { PhotoEdit(kind, amount = it) }
            listOf(range.first - 1, range.last + 1, 0).forEach {
                assertFailsWith<IllegalArgumentException>("$kind $it") {
                    PhotoEdit(kind, amount = it)
                }
            }
        }
    }

    @Test
    fun usesFiltersSeesOnlyFilterKindsInAppliedOrRedoHistory() {
        assertEquals(
            listOf(
                PhotoEditKind.HUE,
                PhotoEditKind.SEPIA,
                PhotoEditKind.INVERT,
                PhotoEditKind.BLUR,
                PhotoEditKind.SHARPEN,
            ),
            PhotoAdjustments.FILTER_KINDS,
        )
        assertTrue(PhotoAdjustments.FILTER_KINDS.none { it in PhotoAdjustments.TONE_KINDS })
        assertFalse(PhotoAdjustments.usesFilters(fixturePhoto))
        assertFalse(PhotoAdjustments.usesFilters(base.addPhotoEdit(PhotoAdjustments.exposure(10))))
        assertFalse(
            PhotoAdjustments.usesFilters(
                base.addPhotoEdit(PhotoAdjustments.straighten(600, 488, 300))
            )
        )
        val applied = base.addPhotoEdit(PhotoAdjustments.blur(20))
        assertTrue(PhotoAdjustments.usesFilters(applied))
        val undone = applied.undoPhotoEdit()
        assertEquals(PhotoEditKind.BLUR, undone.redoEdits.single().kind)
        assertTrue(PhotoAdjustments.usesFilters(undone))
        assertFalse(PhotoAdjustments.usesTone(applied))
        val kinds = PhotoEditKind.entries
        assertEquals(kinds.indexOf(PhotoEditKind.STRAIGHTEN) + 1, kinds.indexOf(PhotoEditKind.HUE))
        assertEquals(PhotoAdjustments.FILTER_KINDS, kinds.takeLast(5))
    }

    @Test
    fun theFiltersCapabilityIsRequiredExactlyWhenAFilterEditIsUsed() {
        val document = "document.schema.2"
        assertEquals(
            listOf(document, "photo.edit.v1"),
            ProjectBundleCodec.requiredCapabilities(base),
        )
        val filtered = base.addPhotoEdit(PhotoAdjustments.sepia(40))
        val required = listOf(document, "photo.edit.v1", "photo.filters.v1")
        assertEquals(required, ProjectBundleCodec.requiredCapabilities(filtered))
        assertEquals(required, ProjectBundleCodec.requiredCapabilities(filtered.undoPhotoEdit()))
        assertEquals(
            listOf(document, "photo.edit.v1", "photo.adjust.v1"),
            ProjectBundleCodec.requiredCapabilities(
                base.addPhotoEdit(PhotoAdjustments.exposure(5))
            ),
        )
        val everything =
            base
                .addPhotoEdit(PhotoAdjustments.straighten(600, 488, 300))
                .addPhotoEdit(PhotoAdjustments.hue(20))
                .addPhotoEdit(PhotoAdjustments.exposure(5))
        assertEquals(
            listOf(
                document,
                "photo.edit.v1",
                "photo.adjust.v1",
                "photo.filters.v1",
                "photo.straighten.v1",
            ),
            ProjectBundleCodec.requiredCapabilities(everything),
        )
        assertFalse("photo.layers.v3" in ProjectBundleCodec.requiredCapabilities(everything))
        assertEquals("photo.filters.v1", ProjectBundleFormat.CAPABILITY_PHOTO_FILTERS)
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_FILTERS in
                ProjectBundleFormat.READABLE_CAPABILITIES
        )

        val (manifest, entries) = photoManifestFor(filtered)
        val checkpoint = ProjectCheckpoint(7, filtered)
        assertEquals(manifest, ProjectBundleCodec.decode(ProjectBundleCodec.encode(manifest)))
        ProjectBundleCodec.validate(manifest, checkpoint, entries)
        val olderReader =
            ProjectBundleFormat.READABLE_CAPABILITIES - ProjectBundleFormat.CAPABILITY_PHOTO_FILTERS
        val refusal =
            assertFailsWith<BundleCapabilityException> {
                ProjectBundleCodec.checkCapabilities(manifest, olderReader)
            }
        assertEquals(setOf("photo.filters.v1"), refusal.missing)
        assertEquals(
            setOf("photo.filters.v1"),
            assertFailsWith<BundleCapabilityException> {
                    ProjectBundleCodec.validate(manifest, checkpoint, entries, olderReader)
                }
                .missing,
        )
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(
                manifest.copy(requiredCapabilities = required - "photo.filters.v1"),
                checkpoint,
                entries,
            )
        }
        // A document that never used a filter edit stays readable by that older reader.
        val (plain, plainEntries) = photoManifestFor(base)
        ProjectBundleCodec.validate(plain, ProjectCheckpoint(7, base), plainEntries, olderReader)
    }

    @Test
    fun filterEditsUndoRedoAndReplayThroughTheJournal() {
        val commands: List<DocumentCommand> =
            edits.map { DocumentCommand.AddPhotoEdit(it) } +
                DocumentCommand.UndoPhotoEdit +
                DocumentCommand.UndoPhotoEdit +
                DocumentCommand.RedoPhotoEdit
        val start = ProjectCheckpoint(0, base)
        var state = start
        var journal = ByteArray(0)
        for (command in commands) {
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, state.revision, command),
                    command.toString(),
                )
            journal += ready.record
            state = ready.next
        }
        assertEquals(edits.take(4), state.project.photoEdits.takeLast(4))
        assertEquals(listOf(edits[4]), state.project.redoEdits)
        val text = journal.decodeToString()
        assertTrue(
            "\"type\":\"photo.add\",\"edit\":{\"kind\":\"HUE\",\"x\":0,\"y\":0,\"width\":0," +
                "\"height\":0,\"amount\":-30}" in text,
            text,
        )
        val replay = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, journal))
        assertEquals(state, replay.state)
        assertEquals(commands.size, replay.applied)
        assertEquals(edits, state.project.redoPhotoEdit().photoEdits.takeLast(5))
    }

    @Test
    fun documentsWithoutFilterEditsKeepTheirBytes() {
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
        assertEquals(fixturePhoto, ProjectCodec.decode(SCHEMA1_PHOTO))
        assertFalse("\"amount\"" in ProjectCodec.encode(base))
        val toned =
            base
                .addPhotoEdit(PhotoAdjustments.exposure(35))
                .addPhotoEdit(PhotoAdjustments.straighten(600, 488, 300))
                .addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE_OFF))
        val text = ProjectCodec.encode(toned)
        assertEquals(2, Regex("\"amount\"").findAll(text).count())
        assertEquals(text, ProjectCodec.encode(ProjectCodec.decode(text)))
        val checkpoint = ProjectCheckpoint(3, toned)
        val document = ProjectDocumentCodec.encode(checkpoint)
        val reopened = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(document))
        assertEquals(document, ProjectDocumentCodec.encode(reopened.checkpoint))
    }
}
