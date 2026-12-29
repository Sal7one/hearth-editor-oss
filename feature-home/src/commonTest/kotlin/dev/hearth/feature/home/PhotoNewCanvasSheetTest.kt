package dev.hearth.feature.home

import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PhotoNewCanvasSheetTest {
    private val allowedFileNewKeys =
        setOf("width", "height", "mode", "depth", "resolution", "background", "name")

    @Test
    fun validatePhotoNewCanvasSizeAcceptsValidMobileBounds() {
        assertTrue(validatePhotoNewCanvasSize(16, 16))
        assertTrue(validatePhotoNewCanvasSize(1080, 1080))
        assertTrue(validatePhotoNewCanvasSize(1920, 1080))
        assertTrue(validatePhotoNewCanvasSize(3840, 2160))
        assertTrue(validatePhotoNewCanvasSize(2480, 3508))
        assertTrue(validatePhotoNewCanvasSize(6000, 6000)) // Exact 36,000,000 px limit
        assertTrue(validatePhotoNewCanvasSize(8192, 4394)) // 35,995,648 px <= 36 MP
        assertTrue(validatePhotoNewCanvasSize(4394, 8192))
        assertTrue(validatePhotoNewCanvasSize(8192, 16))
    }

    @Test
    fun validatePhotoNewCanvasSizeRejectsNullTooSmallTooLargeAndOverBudget() {
        assertFalse(validatePhotoNewCanvasSize(null, 1080))
        assertFalse(validatePhotoNewCanvasSize(1080, null))
        assertFalse(validatePhotoNewCanvasSize(null, null))

        assertFalse(validatePhotoNewCanvasSize(0, 1080))
        assertFalse(validatePhotoNewCanvasSize(-64, 1080))
        assertFalse(validatePhotoNewCanvasSize(15, 1080))
        assertFalse(validatePhotoNewCanvasSize(1080, 15))
        assertFalse(validatePhotoNewCanvasSize(15, 15))

        assertFalse(validatePhotoNewCanvasSize(8193, 16))
        assertFalse(validatePhotoNewCanvasSize(16, 8193))
        assertFalse(validatePhotoNewCanvasSize(10000, 1000))

        // Within side bounds (16..8192) but over 36,000,000 total pixels
        assertFalse(validatePhotoNewCanvasSize(6001, 6000))
        assertFalse(validatePhotoNewCanvasSize(8192, 4395))
        assertFalse(validatePhotoNewCanvasSize(8192, 8192))
    }

    @Test
    fun buildPhotoNewCanvasJsonMatchesPhotoCraftFileNewSchemaForAllBackgrounds() {
        val expectedBackgrounds =
            mapOf(
                PhotoCanvasBackground.TRANSPARENT to "transparent",
                PhotoCanvasBackground.WHITE to "white",
                PhotoCanvasBackground.BLACK to "black",
                PhotoCanvasBackground.DARK_STUDIO to "#1a1613",
            )
        assertEquals(PhotoCanvasBackground.entries.toSet(), expectedBackgrounds.keys)

        expectedBackgrounds.forEach { (bg, expectedNative) ->
            val raw =
                buildPhotoNewCanvasJson(
                    PhotoNewCanvasSpec(
                        title = "Poster Draft",
                        width = 1080,
                        height = 1350,
                        background = bg,
                    )
                )
            val obj = Json.parseToJsonElement(raw).jsonObject
            assertEquals(allowedFileNewKeys, obj.keys)
            assertEquals(1080, obj.getValue("width").jsonPrimitive.int)
            assertEquals(1350, obj.getValue("height").jsonPrimitive.int)
            assertEquals("rgb", obj.getValue("mode").jsonPrimitive.content)
            assertEquals(8, obj.getValue("depth").jsonPrimitive.int)
            assertEquals(72, obj.getValue("resolution").jsonPrimitive.int)
            assertEquals(expectedNative, obj.getValue("background").jsonPrimitive.content)
            assertEquals("Poster Draft", obj.getValue("name").jsonPrimitive.content)
        }
    }

    @Test
    fun buildPhotoNewCanvasJsonEscapesSpecialCharactersAndDefaultsBlankTitle() {
        val trickyTitle = "  \"Hero\\Banner\"\nLine 2\t{لوحة · 画布} 🎨  "
        val escapedRaw =
            buildPhotoNewCanvasJson(
                PhotoNewCanvasSpec(
                    title = trickyTitle,
                    width = 1920,
                    height = 1080,
                    background = PhotoCanvasBackground.TRANSPARENT,
                )
            )
        val escapedObj = Json.parseToJsonElement(escapedRaw).jsonObject
        assertEquals(trickyTitle.trim(), escapedObj.getValue("name").jsonPrimitive.content)

        val blankRaw =
            buildPhotoNewCanvasJson(
                PhotoNewCanvasSpec(
                    title = "   \t  ",
                    width = 512,
                    height = 512,
                    background = PhotoCanvasBackground.WHITE,
                )
            )
        val blankObj = Json.parseToJsonElement(blankRaw).jsonObject
        assertEquals(
            PHOTO_NEW_CANVAS_DEFAULT_TITLE,
            blankObj.getValue("name").jsonPrimitive.content,
        )
    }

    @Test
    fun buildPhotoNewCanvasJsonRejectsInvalidDimensions() {
        assertFailsWith<IllegalArgumentException> {
            buildPhotoNewCanvasJson(
                PhotoNewCanvasSpec("Too small", 8, 512, PhotoCanvasBackground.TRANSPARENT)
            )
        }
        assertFailsWith<IllegalArgumentException> {
            buildPhotoNewCanvasJson(
                PhotoNewCanvasSpec("Too many pixels", 8192, 8192, PhotoCanvasBackground.BLACK)
            )
        }
    }

    @Test
    fun everyPresetInPhotoNewCanvasPresetsIsValidAndBuildsStrictFileNewJson() {
        val expectedById =
            mapOf(
                "ig_square" to (1080 to 1080),
                "ig_portrait" to (1080 to 1350),
                "story_9_16" to (1080 to 1920),
                "full_hd" to (1920 to 1080),
                "x_header" to (1500 to 500),
                "sticker_512" to (512 to 512),
                "logo_2k" to (2048 to 2048),
                "uhd_4k" to (3840 to 2160),
                "a4_print" to (2480 to 3508),
            )
        assertEquals(expectedById.size, photoNewCanvasPresets.size)
        assertEquals(expectedById.keys, photoNewCanvasPresets.map { it.id }.toSet())

        photoNewCanvasPresets.forEach { preset ->
            val (expectedW, expectedH) = expectedById.getValue(preset.id)
            assertEquals(expectedW, preset.width, "Preset ${preset.id} width")
            assertEquals(expectedH, preset.height, "Preset ${preset.id} height")
            assertTrue(
                validatePhotoNewCanvasSize(preset.width, preset.height),
                "Preset ${preset.id} must pass validation",
            )
            AppLanguage.entries.forEach { lang ->
                assertTrue(
                    preset.label(lang).isNotBlank(),
                    "Preset ${preset.id} must have a non-blank $lang label",
                )
            }
            val raw =
                buildPhotoNewCanvasJson(
                    PhotoNewCanvasSpec(
                        title = preset.labelEn,
                        width = preset.width,
                        height = preset.height,
                        background = PhotoCanvasBackground.TRANSPARENT,
                    )
                )
            val obj = Json.parseToJsonElement(raw).jsonObject
            assertEquals(allowedFileNewKeys, obj.keys)
            assertEquals(preset.width, obj.getValue("width").jsonPrimitive.int)
            assertEquals(preset.height, obj.getValue("height").jsonPrimitive.int)
            assertEquals("transparent", obj.getValue("background").jsonPrimitive.content)
            assertEquals(preset.labelEn, obj.getValue("name").jsonPrimitive.content)
        }
    }

    @Test
    fun aspectRatioAndMegapixelFormattingHandlesCleanAndIsoRatios() {
        assertEquals("1:1", formatCanvasAspectRatio(1080, 1080))
        assertEquals("4:5", formatCanvasAspectRatio(1080, 1350))
        assertEquals("9:16", formatCanvasAspectRatio(1080, 1920))
        assertEquals("16:9", formatCanvasAspectRatio(1920, 1080))
        assertEquals("3:1", formatCanvasAspectRatio(1500, 500))
        assertEquals("1:1.41", formatCanvasAspectRatio(2480, 3508))
        assertEquals("1.41:1", formatCanvasAspectRatio(3508, 2480))

        assertEquals("1.2 MP", formatCanvasMegapixels(1080, 1080))
        assertEquals("1.5 MP", formatCanvasMegapixels(1080, 1350))
        assertEquals("2.1 MP", formatCanvasMegapixels(1080, 1920))
        assertEquals("0.8 MP", formatCanvasMegapixels(1500, 500))
        assertEquals("0.3 MP", formatCanvasMegapixels(512, 512))
        assertEquals("4.2 MP", formatCanvasMegapixels(2048, 2048))
        assertEquals("8.3 MP", formatCanvasMegapixels(3840, 2160))
        assertEquals("8.7 MP", formatCanvasMegapixels(2480, 3508))
        assertEquals("0.01 MP", formatCanvasMegapixels(16, 16))
        assertEquals("36.0 MP", formatCanvasMegapixels(6000, 6000))
    }
}
