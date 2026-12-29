package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Exhaustive unit tests verifying [buildPhotoExportOptionsJson] against every schema,
 * `deny_unknown_fields`, format mutual-exclusion, range, and enum validation rule in
 * `backends/craft-native/src/photo_export_options.rs`.
 */
class CraftExportPanelTest {

    private companion object {
        // Exact camelCase allowlist matching `struct Requested` in
        // `backends/craft-native/src/photo_export_options.rs`
        // (`#[serde(default, rename_all = "camelCase", deny_unknown_fields)]`).
        private val RUST_REQUESTED_ALLOWLIST =
            setOf(
                "quality",
                "jpegQuality",
                "jpegChromaSubsampling",
                "jpegFormat",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "webpQuality",
                "webpLossless",
                "tiffCompression",
                "tiffBigTiff",
                "tiffLayers",
                "exrCompression",
                "dpxBits",
                "ddsCompression",
                "ddsMipmaps",
                "embedIcc",
                "embedMetadata",
                "xmp",
                "tgaBits",
                "forcePsb",
                "imagePreviews",
                "psdMaximizeCompatibility",
            )

        private val RUST_U8_KEYS = setOf("quality", "jpegQuality", "webpQuality")
        private val RUST_U64_KEYS = setOf("dpxBits", "tgaBits")
        private val RUST_BOOL_KEYS =
            setOf(
                "jpegChromaSubsampling",
                "pngInterlaced",
                "webpLossless",
                "tiffBigTiff",
                "tiffLayers",
                "ddsMipmaps",
                "embedIcc",
                "embedMetadata",
                "forcePsb",
                "imagePreviews",
                "psdMaximizeCompatibility",
            )
        private val RUST_STRING_KEYS =
            setOf(
                "jpegFormat",
                "pngCompression",
                "pngStereo",
                "tiffCompression",
                "exrCompression",
                "ddsCompression",
                "xmp",
            )

        private val ALL_UI_PHOTO_FORMATS =
            listOf(
                "png",
                "jpg",
                "webp",
                "svg",
                "tiff",
                "pcraft",
                "psd",
                "psb",
                "ora",
                "pdf",
                "gif",
                "bmp",
                "tga",
                "ico",
                "dds",
                "exr",
                "hdr",
                "dpx",
                "cin",
                "fits",
                "jxl",
                "pnm",
                "qoi",
                "iff",
            )

        private val METADATA_FORMATS =
            listOf("png", "jpg", "jpeg", "webp", "tiff", "tif", "psd", "psb")

        private val OTHER_NON_OPTION_FORMATS =
            listOf(
                "svg",
                "gif",
                "bmp",
                "pcraft",
                "ora",
                "pdf",
                "jxl",
                "qoi",
                "exr",
                "tga",
                "ico",
                "dds",
                "hdr",
                "dpx",
                "cin",
                "fits",
                "pnm",
                "iff",
            )
    }

    private fun JsonObject.requireJsonString(key: String): String {
        val primitive = assertNotNull(this[key] as? JsonPrimitive, "Expected JSON string for '$key'")
        assertFalse(primitive is JsonNull, "Expected non-null JSON string for '$key'")
        assertTrue(primitive.isString, "Expected quoted JSON string for '$key', got $primitive")
        return primitive.content
    }

    private fun JsonObject.requireJsonBoolean(key: String): Boolean {
        val primitive = assertNotNull(this[key] as? JsonPrimitive, "Expected JSON boolean for '$key'")
        assertFalse(primitive is JsonNull, "Expected non-null JSON boolean for '$key'")
        assertFalse(primitive.isString, "Expected unquoted JSON boolean for '$key', got $primitive")
        return assertNotNull(
            primitive.booleanOrNull,
            "Expected JSON boolean literal for '$key', got $primitive",
        )
    }

    private fun JsonObject.requireJsonInt(key: String): Int {
        val primitive = assertNotNull(this[key] as? JsonPrimitive, "Expected JSON integer for '$key'")
        assertFalse(primitive is JsonNull, "Expected non-null JSON integer for '$key'")
        assertFalse(primitive.isString, "Expected unquoted JSON integer for '$key', got $primitive")
        return assertNotNull(
            primitive.intOrNull,
            "Expected JSON integer literal for '$key', got $primitive",
        )
    }

    private fun JsonObject.requireJsonLong(key: String): Long {
        val primitive = assertNotNull(this[key] as? JsonPrimitive, "Expected JSON u64 for '$key'")
        assertFalse(primitive is JsonNull, "Expected non-null JSON u64 for '$key'")
        assertFalse(primitive.isString, "Expected unquoted JSON u64 for '$key', got $primitive")
        return assertNotNull(
            primitive.longOrNull,
            "Expected JSON integer literal for '$key', got $primitive",
        )
    }

    /**
     * Faithful Kotlin mirror of every validation rule in
     * `backends/craft-native/src/photo_export_options.rs::parse`.
     */
    private fun parseAndValidateAgainstRust(format: String, rawJson: String): JsonObject {
        // photo_export_options.rs:25 — 64 KiB cap
        assertTrue(
            rawJson.encodeToByteArray().size <= 65_536,
            "Export options JSON exceeds 65,536-byte native limit for format='$format'",
        )

        val element = Json.parseToJsonElement(rawJson)
        val obj =
            assertNotNull(
                element as? JsonObject,
                "Export options must be a JSON object for format='$format', got: $rawJson",
            )

        // photo_export_options.rs:7 — #[serde(default, rename_all = "camelCase", deny_unknown_fields)]
        obj.keys.forEach { key ->
            assertTrue(
                key in RUST_REQUESTED_ALLOWLIST,
                "Unknown key '$key' rejected by deny_unknown_fields for format='$format' (raw=$rawJson)",
            )
            assertFalse(
                '_' in key,
                "Key '$key' must be camelCase, not snake_case (raw=$rawJson)",
            )
        }

        // Verify strict Rust JSON value types for every present field
        obj.keys.forEach { key ->
            when (key) {
                in RUST_U8_KEYS -> {
                    val value = obj.requireJsonInt(key)
                    assertTrue(
                        value in 0..255,
                        "u8 field '$key' out of 0..255 range: $value",
                    )
                }
                in RUST_U64_KEYS -> {
                    val value = obj.requireJsonLong(key)
                    assertTrue(value >= 0L, "u64 field '$key' must be non-negative: $value")
                }
                in RUST_BOOL_KEYS -> obj.requireJsonBoolean(key)
                in RUST_STRING_KEYS -> obj.requireJsonString(key)
                else -> error("Unhandled Rust Requested allowlist key '$key'")
            }
        }

        // photo_export_options.rs:27-30
        val ext = format.trimStart('.').lowercase()
        val png = ext in setOf("png", "apng")
        val jpeg = ext in setOf("jpg", "jpeg", "jpe", "jfif")
        val webp = ext == "webp"
        val tiff = ext in setOf("tif", "tiff")
        val tga = ext in setOf("tga", "icb", "vda", "vst")
        val psd = ext in setOf("psd", "psb")

        // photo_export_options.rs:31-40 — format mutual exclusion checks
        if ("quality" in obj) {
            assertTrue(jpeg || webp, "quality does not apply to '$ext'")
        }
        if ("jpegQuality" in obj || "jpegChromaSubsampling" in obj || "jpegFormat" in obj) {
            assertTrue(jpeg, "JPEG settings do not apply to '$ext'")
        }
        if ("pngCompression" in obj || "pngInterlaced" in obj || "pngStereo" in obj) {
            assertTrue(png, "PNG settings do not apply to '$ext'")
        }
        if ("webpQuality" in obj || "webpLossless" in obj) {
            assertTrue(webp, "WebP settings do not apply to '$ext'")
        }
        if ("tiffCompression" in obj || "tiffBigTiff" in obj || "tiffLayers" in obj) {
            assertTrue(tiff, "TIFF settings do not apply to '$ext'")
        }
        if ("exrCompression" in obj) {
            assertEquals("exr", ext, "OpenEXR settings do not apply to '$ext'")
        }
        if ("dpxBits" in obj) {
            assertEquals("dpx", ext, "DPX settings do not apply to '$ext'")
        }
        if ("ddsCompression" in obj || "ddsMipmaps" in obj) {
            assertEquals("dds", ext, "DDS settings do not apply to '$ext'")
        }
        if ("tgaBits" in obj) {
            assertTrue(tga, "TGA settings do not apply to '$ext'")
        }
        if ("forcePsb" in obj || "imagePreviews" in obj || "psdMaximizeCompatibility" in obj) {
            assertTrue(psd, "PSD settings do not apply to '$ext'")
        }

        // photo_export_options.rs:42-67 — per-field range & enum checks
        if (jpeg) {
            val jpegQ =
                when {
                    "jpegQuality" in obj -> obj.requireJsonInt("jpegQuality")
                    "quality" in obj -> obj.requireJsonInt("quality")
                    else -> null
                }
            if (jpegQ != null) {
                assertTrue(jpegQ in 1..100, "JPEG quality must be 1..100, got $jpegQ")
            }
        }
        if ("jpegFormat" in obj) {
            val value = obj.requireJsonString("jpegFormat")
            assertTrue(
                value in setOf("baseline", "optimized", "progressive"),
                "jpegFormat must be baseline, optimized or progressive, got '$value'",
            )
        }
        if ("pngCompression" in obj) {
            val value = obj.requireJsonString("pngCompression")
            assertTrue(
                value in setOf("none", "fast", "default", "best"),
                "pngCompression must be none, fast, default or best, got '$value'",
            )
        }
        if ("pngStereo" in obj) {
            val value = obj.requireJsonString("pngStereo")
            assertTrue(
                value in setOf("none", "crossFuse", "divergingFuse"),
                "pngStereo must be none, crossFuse or divergingFuse, got '$value'",
            )
        }
        if (webp) {
            val webpQ =
                when {
                    "webpQuality" in obj -> obj.requireJsonInt("webpQuality")
                    "quality" in obj -> obj.requireJsonInt("quality")
                    else -> null
                }
            if (webpQ != null) {
                assertTrue(webpQ in 0..100, "WebP quality must be 0..100, got $webpQ")
            }
            val effectiveLossless =
                if ("webpLossless" in obj) obj.requireJsonBoolean("webpLossless")
                else webpQ == null
            // photo_export_options.rs:52
            assertFalse(
                effectiveLossless && webpQ != null,
                "WebP quality applies only to lossy output; omit quality for lossless (raw=$rawJson)",
            )
        }
        if ("tiffCompression" in obj) {
            val value = obj.requireJsonString("tiffCompression")
            assertTrue(
                value in setOf("none", "lzw", "deflate", "packBits"),
                "tiffCompression must be none, lzw, deflate or packBits, got '$value'",
            )
        }
        if ("exrCompression" in obj) {
            val value = obj.requireJsonString("exrCompression")
            assertTrue(
                value in setOf("none", "rle", "zip1", "zip16", "piz"),
                "Invalid exrCompression '$value'",
            )
        }
        if ("dpxBits" in obj) {
            val value = obj.requireJsonLong("dpxBits")
            assertTrue(value in setOf(8L, 10L, 12L, 16L), "Invalid dpxBits $value")
        }
        if ("ddsCompression" in obj) {
            val value = obj.requireJsonString("ddsCompression")
            assertTrue(
                value in setOf("none", "bc1", "bc2", "bc3"),
                "Invalid ddsCompression '$value'",
            )
        }
        if ("xmp" in obj) {
            val value = obj.requireJsonString("xmp")
            assertTrue(value in setOf("all", "none"), "xmp must be all or none, got '$value'")
        }
        if ("tgaBits" in obj) {
            val value = obj.requireJsonLong("tgaBits")
            assertTrue(value in setOf(24L, 32L), "Invalid tgaBits $value")
        }

        return obj
    }

    @Test
    fun pngEmitsCompressionAndMetadataAndForbidsOtherFormatKeys() {
        val forbiddenKeys =
            setOf(
                "quality",
                "jpegQuality",
                "jpegFormat",
                "jpegChromaSubsampling",
                "webpQuality",
                "webpLossless",
                "psdMaximizeCompatibility",
                "forcePsb",
                "imagePreviews",
                "tiffCompression",
                "tiffLayers",
                "tiffBigTiff",
            )

        listOf("fast", "default", "best", "none").forEach { compression ->
            val raw =
                buildPhotoExportOptionsJson(
                    format = "png",
                    quality = 77,
                    webpLossless = true,
                    pngCompression = compression,
                    jpegFormat = "progressive",
                    psdMaximizeCompatibility = false,
                    tiffCompression = "deflate",
                    tiffLayers = true,
                    stripMetadata = false,
                    embedIcc = true,
                )
            val obj = parseAndValidateAgainstRust("png", raw)
            assertEquals(
                setOf("pngCompression", "embedMetadata", "xmp", "embedIcc"),
                obj.keys,
            )
            assertEquals(compression, obj.requireJsonString("pngCompression"))
            assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
            assertEquals("all", obj.requireJsonString("xmp"))
            assertEquals(true, obj.requireJsonBoolean("embedIcc"))
            forbiddenKeys.forEach { forbidden ->
                assertFalse(forbidden in obj, "PNG payload must never emit '$forbidden'")
            }
        }

        // Invalid pngCompression falls back safely to "default"
        listOf("ultra", "FAST", "Best", "", "invalid").forEach { invalid ->
            val raw = buildPhotoExportOptionsJson(format = "png", pngCompression = invalid)
            val obj = parseAndValidateAgainstRust("png", raw)
            assertEquals("default", obj.requireJsonString("pngCompression"))
        }

        // Dot/case normalization and apng alias
        val dottedUpper = buildPhotoExportOptionsJson(format = ".PNG", pngCompression = "best")
        val dottedObj = parseAndValidateAgainstRust(".PNG", dottedUpper)
        assertEquals("best", dottedObj.requireJsonString("pngCompression"))
        assertEquals(setOf("pngCompression", "embedMetadata", "xmp", "embedIcc"), dottedObj.keys)

        val apngRaw = buildPhotoExportOptionsJson(format = "apng", pngCompression = "fast")
        val apngObj = parseAndValidateAgainstRust("apng", apngRaw)
        assertEquals("fast", apngObj.requireJsonString("pngCompression"))
        forbiddenKeys.forEach { assertFalse(it in apngObj) }
    }

    @Test
    fun jpegEmitsClampedQualityEncodingAndMetadataAndForbidsOtherFormatKeys() {
        val forbiddenKeys =
            setOf(
                "quality",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "webpQuality",
                "webpLossless",
                "psdMaximizeCompatibility",
                "tiffCompression",
                "tiffLayers",
                "tiffBigTiff",
            )

        listOf("baseline", "optimized", "progressive").forEach { encoding ->
            val raw =
                buildPhotoExportOptionsJson(
                    format = "jpg",
                    quality = 85,
                    webpLossless = true,
                    pngCompression = "best",
                    jpegFormat = encoding,
                    psdMaximizeCompatibility = false,
                    tiffCompression = "deflate",
                    tiffLayers = true,
                    stripMetadata = false,
                    embedIcc = true,
                )
            val obj = parseAndValidateAgainstRust("jpg", raw)
            assertEquals(
                setOf("jpegQuality", "jpegFormat", "embedMetadata", "xmp", "embedIcc"),
                obj.keys,
            )
            assertEquals(85, obj.requireJsonInt("jpegQuality"))
            assertEquals(encoding, obj.requireJsonString("jpegFormat"))
            assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
            assertEquals("all", obj.requireJsonString("xmp"))
            assertEquals(true, obj.requireJsonBoolean("embedIcc"))
            forbiddenKeys.forEach { forbidden ->
                assertFalse(forbidden in obj, "JPEG payload must never emit '$forbidden'")
            }
        }

        // Quality strictly clamped to Rust's valid_quality(..., 1) range 1..100
        val clampCases =
            listOf(
                Int.MIN_VALUE to 1,
                -50 to 1,
                0 to 1,
                1 to 1,
                50 to 50,
                92 to 92,
                100 to 100,
                101 to 100,
                255 to 100,
                999 to 100,
                Int.MAX_VALUE to 100,
            )
        clampCases.forEach { (input, expected) ->
            val raw = buildPhotoExportOptionsJson(format = "jpg", quality = input)
            val obj = parseAndValidateAgainstRust("jpg", raw)
            assertEquals(
                expected,
                obj.requireJsonInt("jpegQuality"),
                "JPEG quality=$input should clamp to $expected",
            )
        }

        // Invalid jpegFormat falls back safely to "baseline"
        listOf("Baseline", "PROGRESSIVE", "lossless", "", "unknown").forEach { invalid ->
            val raw = buildPhotoExportOptionsJson(format = "jpg", jpegFormat = invalid)
            val obj = parseAndValidateAgainstRust("jpg", raw)
            assertEquals("baseline", obj.requireJsonString("jpegFormat"))
        }

        // Aliases recognized by photo_export_options.rs:29
        listOf("jpeg", ".JPG", "JPEG", "jpe", "jfif").forEach { alias ->
            val raw =
                buildPhotoExportOptionsJson(
                    format = alias,
                    quality = 88,
                    jpegFormat = "progressive",
                )
            val obj = parseAndValidateAgainstRust(alias, raw)
            assertEquals(88, obj.requireJsonInt("jpegQuality"))
            assertEquals("progressive", obj.requireJsonString("jpegFormat"))
            forbiddenKeys.forEach { assertFalse(it in obj) }
        }
    }

    @Test
    fun webpLosslessStrictlyOmitsQualityAndWebpQuality() {
        val forbiddenKeys =
            setOf(
                "quality",
                "webpQuality",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "jpegQuality",
                "jpegFormat",
                "jpegChromaSubsampling",
                "psdMaximizeCompatibility",
                "tiffCompression",
                "tiffLayers",
                "tiffBigTiff",
            )

        // Even when quality is set to arbitrary valid or out-of-range values, lossless WebP MUST
        // omit both `quality` and `webpQuality` per photo_export_options.rs:52.
        listOf(-10, 0, 1, 50, 92, 100, 150).forEach { quality ->
            val raw =
                buildPhotoExportOptionsJson(
                    format = "webp",
                    quality = quality,
                    webpLossless = true,
                    pngCompression = "best",
                    jpegFormat = "progressive",
                    psdMaximizeCompatibility = false,
                    tiffCompression = "deflate",
                    tiffLayers = true,
                    stripMetadata = false,
                    embedIcc = true,
                )
            val obj = parseAndValidateAgainstRust("webp", raw)
            assertEquals(
                setOf("webpLossless", "embedMetadata", "xmp", "embedIcc"),
                obj.keys,
            )
            assertEquals(true, obj.requireJsonBoolean("webpLossless"))
            assertFalse("quality" in obj, "Lossless WebP MUST strictly omit 'quality'")
            assertFalse("webpQuality" in obj, "Lossless WebP MUST strictly omit 'webpQuality'")
            assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
            assertEquals("all", obj.requireJsonString("xmp"))
            assertEquals(true, obj.requireJsonBoolean("embedIcc"))
            forbiddenKeys.forEach { forbidden ->
                assertFalse(forbidden in obj, "Lossless WebP payload must never emit '$forbidden'")
            }
        }

        // Case/dot normalization
        val upperRaw = buildPhotoExportOptionsJson(format = ".WEBP", quality = 80, webpLossless = true)
        val upperObj = parseAndValidateAgainstRust(".WEBP", upperRaw)
        assertEquals(true, upperObj.requireJsonBoolean("webpLossless"))
        assertFalse("webpQuality" in upperObj)
        assertFalse("quality" in upperObj)
    }

    @Test
    fun webpLossyEmitsLosslessFalseClampedWebpQualityAndMetadata() {
        val forbiddenKeys =
            setOf(
                "quality",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "jpegQuality",
                "jpegFormat",
                "jpegChromaSubsampling",
                "psdMaximizeCompatibility",
                "tiffCompression",
                "tiffLayers",
                "tiffBigTiff",
            )

        // WebP quality accepts 0..100 per photo_export_options.rs:50 (`valid_quality(q, "WebP quality", 0)`)
        val clampCases =
            listOf(
                Int.MIN_VALUE to 0,
                -25 to 0,
                0 to 0,
                1 to 1,
                75 to 75,
                92 to 92,
                100 to 100,
                101 to 100,
                300 to 100,
                Int.MAX_VALUE to 100,
            )
        clampCases.forEach { (input, expected) ->
            val raw =
                buildPhotoExportOptionsJson(
                    format = "webp",
                    quality = input,
                    webpLossless = false,
                    pngCompression = "best",
                    jpegFormat = "progressive",
                    psdMaximizeCompatibility = false,
                    tiffCompression = "deflate",
                    tiffLayers = true,
                    stripMetadata = false,
                    embedIcc = true,
                )
            val obj = parseAndValidateAgainstRust("webp", raw)
            assertEquals(
                setOf("webpLossless", "webpQuality", "embedMetadata", "xmp", "embedIcc"),
                obj.keys,
            )
            assertEquals(false, obj.requireJsonBoolean("webpLossless"))
            assertEquals(
                expected,
                obj.requireJsonInt("webpQuality"),
                "Lossy WebP quality=$input should clamp to $expected",
            )
            assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
            assertEquals("all", obj.requireJsonString("xmp"))
            assertEquals(true, obj.requireJsonBoolean("embedIcc"))
            forbiddenKeys.forEach { forbidden ->
                assertFalse(forbidden in obj, "Lossy WebP payload must never emit '$forbidden'")
            }
        }
    }

    @Test
    fun psdAndPsbEmitMaximizeCompatibilityAndMetadataAndForbidOtherFormatKeys() {
        val forbiddenKeys =
            setOf(
                "quality",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "jpegQuality",
                "jpegFormat",
                "jpegChromaSubsampling",
                "webpQuality",
                "webpLossless",
                "tiffCompression",
                "tiffLayers",
                "tiffBigTiff",
            )

        listOf("psd", "psb", ".PSD", "PSB").forEach { format ->
            listOf(true, false).forEach { maxCompat ->
                val raw =
                    buildPhotoExportOptionsJson(
                        format = format,
                        quality = 80,
                        webpLossless = true,
                        pngCompression = "best",
                        jpegFormat = "progressive",
                        psdMaximizeCompatibility = maxCompat,
                        tiffCompression = "deflate",
                        tiffLayers = true,
                        stripMetadata = false,
                        embedIcc = true,
                    )
                val obj = parseAndValidateAgainstRust(format, raw)
                assertEquals(
                    setOf("psdMaximizeCompatibility", "embedMetadata", "xmp", "embedIcc"),
                    obj.keys,
                    "Unexpected keys for format='$format'",
                )
                assertEquals(maxCompat, obj.requireJsonBoolean("psdMaximizeCompatibility"))
                assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
                assertEquals("all", obj.requireJsonString("xmp"))
                assertEquals(true, obj.requireJsonBoolean("embedIcc"))
                forbiddenKeys.forEach { forbidden ->
                    assertFalse(
                        forbidden in obj,
                        "PSD/PSB payload for '$format' must never emit '$forbidden'",
                    )
                }
            }
        }
    }

    @Test
    fun tiffEmitsCompressionLayersAndMetadataAndForbidsOtherFormatKeys() {
        val forbiddenKeys =
            setOf(
                "quality",
                "pngCompression",
                "pngInterlaced",
                "pngStereo",
                "jpegQuality",
                "jpegFormat",
                "jpegChromaSubsampling",
                "webpQuality",
                "webpLossless",
                "psdMaximizeCompatibility",
                "forcePsb",
                "imagePreviews",
            )

        listOf("tiff", "tif", ".TIFF", "TIF").forEach { format ->
            listOf("none", "lzw", "deflate", "packBits").forEach { compression ->
                listOf(false, true).forEach { preserveLayers ->
                    val raw =
                        buildPhotoExportOptionsJson(
                            format = format,
                            quality = 80,
                            webpLossless = true,
                            pngCompression = "best",
                            jpegFormat = "progressive",
                            psdMaximizeCompatibility = false,
                            tiffCompression = compression,
                            tiffLayers = preserveLayers,
                            stripMetadata = false,
                            embedIcc = true,
                        )
                    val obj = parseAndValidateAgainstRust(format, raw)
                    assertEquals(
                        setOf(
                            "tiffCompression",
                            "tiffLayers",
                            "embedMetadata",
                            "xmp",
                            "embedIcc",
                        ),
                        obj.keys,
                        "Unexpected keys for format='$format'",
                    )
                    assertEquals(compression, obj.requireJsonString("tiffCompression"))
                    assertEquals(preserveLayers, obj.requireJsonBoolean("tiffLayers"))
                    assertEquals(true, obj.requireJsonBoolean("embedMetadata"))
                    assertEquals("all", obj.requireJsonString("xmp"))
                    assertEquals(true, obj.requireJsonBoolean("embedIcc"))
                    forbiddenKeys.forEach { forbidden ->
                        assertFalse(
                            forbidden in obj,
                            "TIFF payload for '$format' must never emit '$forbidden'",
                        )
                    }
                }
            }
        }

        // Invalid or wrong-cased tiffCompression falls back safely to "lzw"
        listOf("LZW", "packbits", "PACKBITS", "zip", "", "jpeg").forEach { invalid ->
            val raw = buildPhotoExportOptionsJson(format = "tiff", tiffCompression = invalid)
            val obj = parseAndValidateAgainstRust("tiff", raw)
            assertEquals("lzw", obj.requireJsonString("tiffCompression"))
        }
    }

    @Test
    fun privacyMetadataStripAndEmbedIccToggleAcrossAllMetadataFormats() {
        METADATA_FORMATS.forEach { format ->
            val webpModes = if (format == "webp") listOf(false, true) else listOf(false)
            webpModes.forEach { lossless ->
                listOf(true, false).forEach { stripMetadata ->
                    listOf(true, false).forEach { embedIcc ->
                        val raw =
                            buildPhotoExportOptionsJson(
                                format = format,
                                webpLossless = lossless,
                                stripMetadata = stripMetadata,
                                embedIcc = embedIcc,
                            )
                        val obj = parseAndValidateAgainstRust(format, raw)
                        assertEquals(
                            !stripMetadata,
                            obj.requireJsonBoolean("embedMetadata"),
                            "embedMetadata mismatch for format='$format', stripMetadata=$stripMetadata",
                        )
                        assertEquals(
                            if (stripMetadata) "none" else "all",
                            obj.requireJsonString("xmp"),
                            "xmp mismatch for format='$format', stripMetadata=$stripMetadata",
                        )
                        assertEquals(
                            embedIcc,
                            obj.requireJsonBoolean("embedIcc"),
                            "embedIcc mismatch for format='$format', embedIcc=$embedIcc",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun otherFormatsReturnCleanEmptyJsonWithZeroFormatMismatchedKeys() {
        val allOtherCases =
            OTHER_NON_OPTION_FORMATS +
                listOf(".SVG", "EXR", ".PDF", "GIF", "JXL", "QOI", "icb", "vda", "vst", "", "unknown")

        allOtherCases.forEach { format ->
            // Default parameters
            val defaultRaw = buildPhotoExportOptionsJson(format = format)
            assertEquals("{}", defaultRaw, "Format '$format' with defaults must return exact '{}'")
            val defaultObj = parseAndValidateAgainstRust(format, defaultRaw)
            assertTrue(defaultObj.isEmpty(), "Format '$format' must emit zero keys")

            // Aggressive non-default parameters for every other codec must still yield clean "{}"
            val customizedRaw =
                buildPhotoExportOptionsJson(
                    format = format,
                    quality = 42,
                    webpLossless = true,
                    pngCompression = "best",
                    jpegFormat = "progressive",
                    psdMaximizeCompatibility = false,
                    tiffCompression = "deflate",
                    tiffLayers = true,
                    stripMetadata = true,
                    embedIcc = false,
                )
            assertEquals(
                "{}",
                customizedRaw,
                "Format '$format' with non-default options must return exact '{}'",
            )
            val customizedObj = parseAndValidateAgainstRust(format, customizedRaw)
            assertTrue(
                customizedObj.isEmpty(),
                "Format '$format' must emit zero keys even when other format toggles are active",
            )
        }
    }

    @Test
    fun defaultParametersProduceExactExpectedPayloadsForPrimaryFormats() {
        val expectedDefaults =
            mapOf(
                "png" to """{"pngCompression":"default","embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "jpg" to """{"jpegQuality":92,"jpegFormat":"baseline","embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "webp" to """{"webpLossless":false,"webpQuality":92,"embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "psd" to """{"psdMaximizeCompatibility":true,"embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "psb" to """{"psdMaximizeCompatibility":true,"embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "tiff" to """{"tiffCompression":"lzw","tiffLayers":false,"embedMetadata":true,"xmp":"all","embedIcc":true}""",
                "svg" to "{}",
                "pcraft" to "{}",
            )

        expectedDefaults.forEach { (format, expectedJson) ->
            val actualJson = buildPhotoExportOptionsJson(format)
            assertEquals(expectedJson, actualJson, "Default JSON mismatch for format='$format'")
            parseAndValidateAgainstRust(format, actualJson)
        }
    }

    @Test
    fun everyEmittedKeyAcrossAllFormatsAndPermutationsIsStrictlyInRustAllowlist() {
        val allFormatsToTest =
            (ALL_UI_PHOTO_FORMATS + listOf("apng", "jpeg", "jpe", "jfif", "tif", "icb", "vda", "vst"))
                .distinct()

        val observedKeys = mutableSetOf<String>()

        val qualities = listOf(-10, 0, 1, 85, 100, 150)
        val pngCompressions = listOf("none", "fast", "default", "best", "invalid")
        val jpegFormats = listOf("baseline", "optimized", "progressive", "invalid")
        val tiffCompressions = listOf("none", "lzw", "deflate", "packBits", "invalid")

        allFormatsToTest.forEach { format ->
            for (webpLossless in listOf(false, true)) {
                for (stripMetadata in listOf(false, true)) {
                    for (embedIcc in listOf(false, true)) {
                        for (i in qualities.indices) {
                            val raw =
                                buildPhotoExportOptionsJson(
                                    format = format,
                                    quality = qualities[i],
                                    webpLossless = webpLossless,
                                    pngCompression = pngCompressions[i % pngCompressions.size],
                                    jpegFormat = jpegFormats[i % jpegFormats.size],
                                    psdMaximizeCompatibility = i % 2 == 0,
                                    tiffCompression = tiffCompressions[i % tiffCompressions.size],
                                    tiffLayers = i % 2 == 1,
                                    stripMetadata = stripMetadata,
                                    embedIcc = embedIcc,
                                )
                            val obj = parseAndValidateAgainstRust(format, raw)
                            observedKeys += obj.keys
                        }
                    }
                }
            }
        }

        // Every emitted key must exist in `Requested` (photo_export_options.rs:8-16)
        assertTrue(
            observedKeys.all { it in RUST_REQUESTED_ALLOWLIST },
            "Emitted keys outside Rust allowlist: ${observedKeys - RUST_REQUESTED_ALLOWLIST}",
        )

        // Ensure the matrix actually exercised every single key that buildPhotoExportOptionsJson can emit
        val expectedEmittableKeys =
            setOf(
                "pngCompression",
                "jpegQuality",
                "jpegFormat",
                "webpLossless",
                "webpQuality",
                "psdMaximizeCompatibility",
                "tiffCompression",
                "tiffLayers",
                "embedMetadata",
                "xmp",
                "embedIcc",
            )
        assertEquals(expectedEmittableKeys, observedKeys)
    }
}
