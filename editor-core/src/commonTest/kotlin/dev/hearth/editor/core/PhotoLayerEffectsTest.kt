package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoLayerEffectsTest {
    private val ranges: Map<PhotoFilterKind, IntRange> =
        mapOf(
            PhotoFilterKind.EXPOSURE to -200..200,
            PhotoFilterKind.CONTRAST to -100..100,
            PhotoFilterKind.HIGHLIGHTS to -100..100,
            PhotoFilterKind.SHADOWS to -100..100,
            PhotoFilterKind.SATURATION to -100..100,
            PhotoFilterKind.HUE to -180..180,
            PhotoFilterKind.SEPIA to 1..100,
            PhotoFilterKind.INVERT to 1..100,
            PhotoFilterKind.GRAYSCALE to 1..100,
            PhotoFilterKind.BLUR to 1..100,
            PhotoFilterKind.SHARPEN to 1..100,
        )

    private fun imageLayer(filters: List<PhotoLayerFilter>) =
        PhotoLayer("l1", "layer-a", 0, 0, 100, true, filters = filters)

    private fun filter(kind: PhotoFilterKind, amount: Int = 10) = PhotoLayerFilter(kind, amount)

    @Test
    fun everyFilterKindHasItsNativeIdAndRange() {
        assertEquals(ranges.keys.toList(), PhotoFilterKind.entries)
        assertEquals((1..11).toList(), PhotoFilterKind.entries.map { it.native })
        for ((kind, range) in ranges) assertEquals(range, kind.range, kind.name)
    }

    @Test
    fun filterAmountsAreNonzeroAndInsideTheRangeOfTheirKind() {
        for ((kind, range) in ranges) {
            listOf(range.first, range.last).forEach { assertEquals(it, filter(kind, it).amount) }
            listOf(range.first - 1, range.last + 1, 0, Int.MIN_VALUE, Int.MAX_VALUE).forEach {
                assertFailsWith<IllegalArgumentException>("$kind $it") { filter(kind, it) }
            }
        }
        assertEquals(
            "Choose a nonzero hue amount in -180..180",
            assertFailsWith<IllegalArgumentException> { filter(PhotoFilterKind.HUE, 181) }.message,
        )
        assertFailsWith<IllegalArgumentException> { filter(PhotoFilterKind.SEPIA, -1) }
    }

    @Test
    fun withFilterSetsReplacesAndRemovesInNativeOrder() {
        var filters = emptyList<PhotoLayerFilter>()
        filters = filters.withFilter(PhotoFilterKind.SHARPEN, 30)
        filters = filters.withFilter(PhotoFilterKind.EXPOSURE, -50)
        filters = filters.withFilter(PhotoFilterKind.BLUR, 20)
        filters = filters.withFilter(PhotoFilterKind.HUE, 90)
        assertEquals(
            listOf(
                filter(PhotoFilterKind.EXPOSURE, -50),
                filter(PhotoFilterKind.HUE, 90),
                filter(PhotoFilterKind.BLUR, 20),
                filter(PhotoFilterKind.SHARPEN, 30),
            ),
            filters,
        )
        filters = filters.withFilter(PhotoFilterKind.BLUR, 45)
        assertEquals(filter(PhotoFilterKind.BLUR, 45), filters[2])
        assertEquals(4, filters.size)
        filters = filters.withFilter(PhotoFilterKind.HUE, null)
        assertEquals(
            listOf(PhotoFilterKind.EXPOSURE, PhotoFilterKind.BLUR, PhotoFilterKind.SHARPEN),
            filters.map { it.kind },
        )
        assertEquals(filters, filters.withFilter(PhotoFilterKind.SEPIA, null))
        assertEquals(
            emptyList(),
            emptyList<PhotoLayerFilter>().withFilter(PhotoFilterKind.BLUR, null),
        )
        val all =
            PhotoFilterKind.entries.reversed().fold(emptyList<PhotoLayerFilter>()) { list, kind ->
                list.withFilter(kind, ranges.getValue(kind).last)
            }
        assertEquals(PhotoFilterKind.entries, all.map { it.kind })
        assertEquals(all, imageLayer(all).filters)
        assertFailsWith<IllegalArgumentException> {
            emptyList<PhotoLayerFilter>().withFilter(PhotoFilterKind.HUE, 0)
        }
    }

    @Test
    fun aLayerAcceptsOnlyUniqueFiltersInCanonicalOrder() {
        val canonical = listOf(filter(PhotoFilterKind.CONTRAST), filter(PhotoFilterKind.INVERT))
        assertEquals(canonical, imageLayer(canonical).filters)
        val everyKind = PhotoFilterKind.entries.map { filter(it) }
        assertEquals(11, imageLayer(everyKind).filters.size)
        val refused =
            listOf(
                canonical.reversed(),
                listOf(filter(PhotoFilterKind.INVERT), filter(PhotoFilterKind.GRAYSCALE))
                    .reversed(),
                listOf(filter(PhotoFilterKind.SEPIA, 10), filter(PhotoFilterKind.SEPIA, 20)),
                listOf(filter(PhotoFilterKind.SEPIA, 10), filter(PhotoFilterKind.SEPIA, 10)),
                everyKind + filter(PhotoFilterKind.SHARPEN),
                everyKind.reversed(),
            )
        for (filters in refused) {
            val error =
                assertFailsWith<IllegalArgumentException>(filters.toString()) {
                    imageLayer(filters)
                }
            assertEquals("Layer filters must be unique and in canonical order", error.message)
        }
    }

    @Test
    fun aTransformIsIdentityOnlyAtItsDefaults() {
        assertTrue(PhotoLayerTransform().isIdentity)
        assertEquals(PhotoLayerTransform(), PhotoLayerTransform(scalePercent = 100))
        listOf(
                PhotoLayerTransform(flipHorizontal = true),
                PhotoLayerTransform(flipVertical = true),
                PhotoLayerTransform(quarterTurns = 1),
                PhotoLayerTransform(quarterTurns = 2),
                PhotoLayerTransform(quarterTurns = 3),
                PhotoLayerTransform(scalePercent = 10),
                PhotoLayerTransform(scalePercent = 99),
                PhotoLayerTransform(scalePercent = 101),
                PhotoLayerTransform(scalePercent = 400),
            )
            .forEach { assertFalse(it.isIdentity, it.toString()) }
        assertEquals(10, PhotoLayerTransform.MIN_SCALE_PERCENT)
        assertEquals(400, PhotoLayerTransform.MAX_SCALE_PERCENT)
        listOf<() -> PhotoLayerTransform>(
                { PhotoLayerTransform(quarterTurns = -1) },
                { PhotoLayerTransform(quarterTurns = 4) },
                { PhotoLayerTransform(scalePercent = 0) },
                { PhotoLayerTransform(scalePercent = 9) },
                { PhotoLayerTransform(scalePercent = 401) },
                { PhotoLayerTransform(scalePercent = -100) },
            )
            .forEachIndexed { index, make ->
                assertFailsWith<IllegalArgumentException>("#$index") { make() }
            }
    }

    @Test
    fun footprintFollowsTheNativeScaleStep() {
        assertEquals(2 to 3, PhotoLayerTransform(quarterTurns = 1).footprint(3, 2))
        assertEquals(3 to 2, PhotoLayerTransform(quarterTurns = 2).footprint(3, 2))
        assertEquals(2 to 3, PhotoLayerTransform(quarterTurns = 3).footprint(3, 2))
        assertEquals(8 to 8, PhotoLayerTransform(scalePercent = 150).footprint(5, 5))
        assertEquals(1 to 1, PhotoLayerTransform(scalePercent = 10).footprint(1, 1))
        assertEquals(
            12000 to 16000,
            PhotoLayerTransform(quarterTurns = 1, scalePercent = 400).footprint(4000, 3000),
        )
        assertEquals(7 to 9, PhotoLayerTransform().footprint(7, 9))
        assertEquals(
            7 to 9,
            PhotoLayerTransform(flipHorizontal = true, flipVertical = true).footprint(7, 9),
        )
        // Each side is max(1, (side * percent + 50) / 100): halves round up, tiny sides stay 1.
        val half = PhotoLayerTransform(scalePercent = 150)
        assertEquals(5 to 2, half.footprint(3, 1))
        val tenth = PhotoLayerTransform(scalePercent = 10)
        assertEquals(1 to 1, tenth.footprint(4, 5))
        assertEquals(1 to 2, tenth.footprint(14, 15))
        assertEquals(
            Int.MAX_VALUE to 4,
            PhotoLayerTransform(scalePercent = 400).footprint(Int.MAX_VALUE, 1),
        )
    }

    @Test
    fun aPaintLayerCannotBeTransformedButTextAndImageLayersCan() {
        val turned = PhotoLayerTransform(flipVertical = true, quarterTurns = 1, scalePercent = 50)
        fun paint(transform: PhotoLayerTransform, filters: List<PhotoLayerFilter> = emptyList()) =
            PhotoLayer(
                "p1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
                filters = filters,
                transform = transform,
            )
        assertEquals(
            "A paint layer covers the photo and cannot be transformed",
            assertFailsWith<IllegalArgumentException> { paint(turned) }.message,
        )
        assertFailsWith<IllegalArgumentException> {
            paint(PhotoLayerTransform(flipHorizontal = true))
        }
        assertTrue(paint(PhotoLayerTransform()).transform.isIdentity)
        val filters = listOf(filter(PhotoFilterKind.BLUR))
        assertEquals(filters, paint(PhotoLayerTransform(), filters).filters)
        assertEquals(
            turned,
            PhotoLayer("l1", "layer-a", 0, 0, 100, true, transform = turned).transform,
        )
        val text = PhotoTextStyle("AlUla", 48, 0xFFFFFFFF.toInt())
        val textLayer =
            PhotoLayer(
                "t1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.TEXT,
                text = text,
                transform = turned,
            )
        assertEquals(turned, textLayer.transform)
    }

    @Test
    fun onlyADuplicateCarriesItsSourceLayer() {
        val layer = PhotoLayer("l2", "layer-a", 0, 0, 100, true)
        assertEquals("l1", PhotoLayerEdit(PhotoLayerOp.DUPLICATE, layer, sourceId = "l1").sourceId)
        assertEquals(null, PhotoLayerEdit(PhotoLayerOp.FILTER, layer).sourceId)
        assertEquals(null, PhotoLayerEdit(PhotoLayerOp.TRANSFORM, layer).sourceId)
        listOf<() -> PhotoLayerEdit>(
                { PhotoLayerEdit(PhotoLayerOp.DUPLICATE, layer) },
                { PhotoLayerEdit(PhotoLayerOp.ADD, layer, sourceId = "l1") },
                { PhotoLayerEdit(PhotoLayerOp.FILTER, layer, sourceId = "l1") },
                { PhotoLayerEdit(PhotoLayerOp.TRANSFORM, layer, sourceId = "l1") },
                { PhotoLayerEdit(PhotoLayerOp.DUPLICATE, layer, sourceId = "a/b") },
                { PhotoLayerEdit(PhotoLayerOp.DUPLICATE, layer, sourceId = "") },
                { PhotoLayerEdit(PhotoLayerOp.REORDER, layer, index = 1, sourceId = "l1") },
            )
            .forEachIndexed { index, make ->
                assertFailsWith<IllegalArgumentException>("#$index") { make() }
            }
        assertEquals(
            listOf(
                PhotoLayerOp.ADD,
                PhotoLayerOp.OPACITY,
                PhotoLayerOp.VISIBILITY,
                PhotoLayerOp.REMOVE,
                PhotoLayerOp.MOVE,
                PhotoLayerOp.BLEND,
                PhotoLayerOp.REORDER,
                PhotoLayerOp.MASK,
                PhotoLayerOp.STROKE,
                PhotoLayerOp.TEXT,
                PhotoLayerOp.FILTER,
                PhotoLayerOp.TRANSFORM,
                PhotoLayerOp.DUPLICATE,
            ),
            PhotoLayerOp.entries,
        )
    }
}
