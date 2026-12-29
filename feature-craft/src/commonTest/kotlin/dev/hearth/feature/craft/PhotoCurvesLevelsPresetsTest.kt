package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PhotoCurvesLevelsPresetsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `curve presets match exact pro grading catalog with unique trilingual metadata`() {
        val expected =
            listOf(
                "linear" to listOf(PhotoCurvePoint(0, 0), PhotoCurvePoint(255, 255)),
                "soft_s_curve" to
                    listOf(
                        PhotoCurvePoint(0, 0),
                        PhotoCurvePoint(64, 54),
                        PhotoCurvePoint(192, 204),
                        PhotoCurvePoint(255, 255),
                    ),
                "strong_s_curve" to
                    listOf(
                        PhotoCurvePoint(0, 0),
                        PhotoCurvePoint(56, 38),
                        PhotoCurvePoint(198, 218),
                        PhotoCurvePoint(255, 255),
                    ),
                "matte_film" to
                    listOf(
                        PhotoCurvePoint(0, 24),
                        PhotoCurvePoint(64, 68),
                        PhotoCurvePoint(192, 196),
                        PhotoCurvePoint(255, 238),
                    ),
                "high_key" to
                    listOf(
                        PhotoCurvePoint(0, 0),
                        PhotoCurvePoint(105, 136),
                        PhotoCurvePoint(255, 255),
                    ),
                "moody_shadows" to
                    listOf(
                        PhotoCurvePoint(0, 0),
                        PhotoCurvePoint(80, 52),
                        PhotoCurvePoint(176, 162),
                        PhotoCurvePoint(255, 255),
                    ),
                "fade_blacks" to
                    listOf(
                        PhotoCurvePoint(0, 18),
                        PhotoCurvePoint(72, 72),
                        PhotoCurvePoint(255, 255),
                    ),
            )

        assertEquals(expected, photoCurvePresets.map { it.id to it.points })
        assertEquals(photoCurvePresets.size, photoCurvePresets.map { it.id }.distinct().size)
        photoCurvePresets.forEach { preset ->
            assertTrue(preset.id.isNotBlank(), preset.id)
            assertTrue(preset.en.isNotBlank(), preset.id)
            assertTrue(preset.ar.isNotBlank(), preset.id)
            assertTrue(preset.zh.isNotBlank(), preset.id)
        }
    }

    @Test
    fun `every curve preset round trips cleanly through strict parser with monotonic bounded coordinates`() {
        val base = params("{}")
        photoCurvePresets.forEach { preset ->
            assertTrue(
                preset.points.size in PHOTO_CURVE_MIN_POINTS..PHOTO_CURVE_MAX_POINTS,
                "${preset.id} point count out of native bounds",
            )
            preset.points.forEachIndexed { index, pt ->
                assertTrue(pt.x in 0..255, "${preset.id}[$index].x out of bounds")
                assertTrue(pt.y in 0..255, "${preset.id}[$index].y out of bounds")
                if (index > 0) {
                    assertTrue(
                        pt.x > preset.points[index - 1].x,
                        "${preset.id} X coordinates must be strictly monotonic",
                    )
                }
            }

            val updated = assertNotNull(photoCurvesApplyPreset(base, preset), preset.id)
            val reparsed = params(updated.toString())

            val rawPoints = reparsed["points"]!!.jsonArray
            val serializedPoints =
                rawPoints.map { pair ->
                    val arr = pair.jsonArray
                    PhotoCurvePoint(arr[0].jsonPrimitive.int, arr[1].jsonPrimitive.int)
                }
            assertEquals(preset.points, serializedPoints, preset.id)

            val studio = assertNotNull(photoCurvesParseStudioChannels(reparsed), preset.id)
            assertEquals(preset.points, studio["points"], preset.id)
            assertTrue(photoCurvesMatchesPreset(studio.getValue("points"), preset), preset.id)
            assertEquals(
                1,
                photoCurvePresets.count { photoCurvesMatchesPreset(studio.getValue("points"), it) },
                "${preset.id} should uniquely match itself",
            )

            if (preset.id == "linear") {
                assertTrue(photoCurvesIsNeutral(reparsed))
                assertEquals(128f, photoCurvesMidpoint(reparsed))
            } else {
                assertFalse(photoCurvesIsNeutral(reparsed), "${preset.id} must not be neutral")
            }
        }
    }

    @Test
    fun `curve presets support RGB channels preserve peers and fail closed on invalid or complex state`() {
        val softS = photoCurvePresets.first { it.id == "soft_s_curve" }
        val linear = photoCurvePresets.first { it.id == "linear" }
        val matte = photoCurvePresets.first { it.id == "matte_film" }

        val targetBase = params("{\"target\":\"mask\"}")
        val redUpdated = assertNotNull(photoCurvesApplyPreset(targetBase, softS, channel = "red"))
        assertEquals(JsonPrimitive("mask"), redUpdated["target"])
        val redStudio = assertNotNull(photoCurvesParseStudioChannels(redUpdated))
        assertEquals(softS.points, redStudio["red"])
        assertEquals(linear.points, redStudio["points"])
        assertNull(redUpdated["green"])
        assertNull(redUpdated["blue"])

        val combined = assertNotNull(photoCurvesApplyPreset(redUpdated, matte, channel = "points"))
        val combinedStudio = assertNotNull(photoCurvesParseStudioChannels(combined))
        assertEquals(matte.points, combinedStudio["points"])
        assertEquals(softS.points, combinedStudio["red"])

        val redReset = assertNotNull(photoCurvesApplyPreset(redUpdated, linear, channel = "red"))
        assertNull(redReset["red"])
        assertEquals(JsonPrimitive("mask"), redReset["target"])

        val bareRed = assertNotNull(photoCurvesApplyPreset(params("{}"), softS, channel = "red"))
        val bareReset = assertNotNull(photoCurvesApplyPreset(bareRed, linear, channel = "red"))
        assertTrue(photoCurvesIsNeutral(bareReset))

        // Fail closed on pencil, smoothing, non-RGB spaces, and invalid channel keys.
        assertNull(photoCurvesApplyPreset(params("{\"pencil\":true}"), softS))
        assertNull(photoCurvesApplyPreset(params("{\"smooth\":2}"), softS))
        assertNull(photoCurvesApplyPreset(params("{\"cyan\":[[0,0],[255,200]]}"), softS))
        assertNull(photoCurvesApplyPreset(params("{\"eyedropper\":{\"point\":\"white\",\"at\":[1,1]}}"), softS))
        assertNull(photoCurvesApplyPreset(params("{}"), softS, channel = "alpha"))

        // Strict parser rejects malformed, out-of-bounds, non-monotonic, and oversized curves.
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[0,0]]}")["points"]))
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[-1,0],[255,255]]}")["points"]))
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[0,0],[255,256]]}")["points"]))
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[0,0],[128,100],[128,150],[255,255]]}")["points"]))
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[0,0],[200,150],[100,100],[255,255]]}")["points"]))
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[[0,\"0\"],[255,255]]}")["points"]))
        val tooMany = (0..19).joinToString(",") { "[${it * 12},${it * 12}]" }
        assertNull(photoCurvesParseChannelPoints(params("{\"points\":[$tooMany]}")["points"]))
    }

    @Test
    fun `levels presets match exact pro grading catalog with unique trilingual metadata`() {
        val expected =
            listOf(
                "neutral" to listOf(0.0, 1.0, 255.0, 0.0, 255.0),
                "auto_punch" to listOf(14.0, 1.05, 242.0, 0.0, 255.0),
                "deep_shadows" to listOf(26.0, 0.85, 250.0, 0.0, 255.0),
                "bright_airy" to listOf(0.0, 1.25, 238.0, 8.0, 255.0),
                "matte_lift" to listOf(8.0, 0.95, 246.0, 22.0, 240.0),
                "high_contrast" to listOf(24.0, 1.0, 232.0, 0.0, 255.0),
            )

        assertEquals(
            expected,
            photoLevelsPresets.map {
                it.id to
                    listOf(
                        it.inBlack.toDouble(),
                        it.gamma,
                        it.inWhite.toDouble(),
                        it.outBlack.toDouble(),
                        it.outWhite.toDouble(),
                    )
            },
        )
        assertEquals(photoLevelsPresets.size, photoLevelsPresets.map { it.id }.distinct().size)
        photoLevelsPresets.forEach { preset ->
            assertTrue(preset.id.isNotBlank(), preset.id)
            assertTrue(preset.en.isNotBlank(), preset.id)
            assertTrue(preset.ar.isNotBlank(), preset.id)
            assertTrue(preset.zh.isNotBlank(), preset.id)
        }
    }

    @Test
    fun `every levels preset round trips cleanly through strict parser within native bounds`() {
        val base = params("{}")
        photoLevelsPresets.forEach { preset ->
            assertTrue(preset.inBlack in 0..253, "${preset.id}.inBlack out of native bounds")
            assertTrue(preset.gamma in 0.01..9.99, "${preset.id}.gamma out of native bounds")
            assertTrue(preset.inWhite in 2..255, "${preset.id}.inWhite out of native bounds")
            assertTrue(
                preset.inWhite >= preset.inBlack + 2,
                "${preset.id} must preserve minimum 2-level input separation",
            )
            assertTrue(preset.outBlack in 0..255, "${preset.id}.outBlack out of native bounds")
            assertTrue(preset.outWhite in 0..255, "${preset.id}.outWhite out of native bounds")

            val updated = assertNotNull(photoLevelsApplyPreset(base, preset), preset.id)
            val reparsed = params(updated.toString())
            val values = assertNotNull(photoLevelsValues(reparsed), preset.id)

            assertEquals(preset.inBlack.toFloat(), values["inBlack"], "${preset.id}.inBlack")
            assertEquals(preset.gamma.toFloat(), values["gamma"], "${preset.id}.gamma")
            assertEquals(preset.inWhite.toFloat(), values["inWhite"], "${preset.id}.inWhite")
            assertEquals(preset.outBlack.toFloat(), values["outBlack"], "${preset.id}.outBlack")
            assertEquals(preset.outWhite.toFloat(), values["outWhite"], "${preset.id}.outWhite")
            assertTrue(photoLevelsMatchesPreset(values, preset), preset.id)
            assertEquals(
                1,
                photoLevelsPresets.count { photoLevelsMatchesPreset(values, it) },
                "${preset.id} should uniquely match itself",
            )

            if (preset.id == "neutral") {
                assertTrue(photoLevelsIsNeutral(reparsed))
            } else {
                assertFalse(photoLevelsIsNeutral(reparsed), "${preset.id} must not be neutral")
            }
        }
    }

    @Test
    fun `levels presets preserve peer keys handle tight prior ranges and fail closed on complex state`() {
        val highContrast = photoLevelsPresets.first { it.id == "high_contrast" }
        val neutral = photoLevelsPresets.first { it.id == "neutral" }

        val tightBase = params("{\"inBlack\":0,\"inWhite\":10,\"target\":\"mask\"}")
        val updated = assertNotNull(photoLevelsApplyPreset(tightBase, highContrast))
        assertEquals(JsonPrimitive("mask"), updated["target"])
        val values = assertNotNull(photoLevelsValues(updated))
        assertEquals(24f, values["inBlack"])
        assertEquals(1.0f, values["gamma"])
        assertEquals(232f, values["inWhite"])
        assertEquals(0f, values["outBlack"])
        assertEquals(255f, values["outWhite"])

        val reset = assertNotNull(photoLevelsApplyPreset(params("{\"inBlack\":250,\"inWhite\":252}"), neutral))
        assertTrue(photoLevelsIsNeutral(reset))

        assertNull(photoLevelsApplyPreset(params("{\"red\":{\"gamma\":0.8}}"), highContrast))
        assertNull(photoLevelsApplyPreset(params("{\"eyedropper\":{\"point\":\"white\",\"at\":[1,1]}}"), highContrast))
        assertNull(photoLevelsApplyPreset(params("{\"gamma\":\"1\"}"), highContrast))
    }
}
