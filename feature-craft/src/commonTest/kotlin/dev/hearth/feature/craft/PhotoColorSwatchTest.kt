package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PhotoColorSwatchTest {

    @Test fun doneAcceptsAChangedColorAndBlocksIncompleteEdits() {
        assertEquals(PhotoHexEdit("#aabbcc", true, true), photoHexEdit("#ABC", true, "#123456"))
        assertEquals(PhotoHexEdit("#aabbcc", true, true), photoHexEdit("aabbcc", true, null))
        for (input in listOf("", "#", "#12345", "#ggg")) {
            assertEquals(PhotoHexEdit(null, false, false), photoHexEdit(input, true, "#112233"))
        }
    }

    @Test fun doneSkipsUnchangedColorsAndUntouchedFallbacks() {
        assertEquals(PhotoHexEdit("#ff6b35", true, false), photoHexEdit("#FF6B35", false, null))
        assertEquals(PhotoHexEdit("#aabbcc", true, false), photoHexEdit("#ABC", true, "#aabbcc"))
        assertEquals(PhotoHexEdit("#123456", true, false), photoHexEdit("#123456", false, "#000000"))
    }

    @Test fun previewRejectsSignedHexNumbers() {
        assertNull(parseHexColorOrNull("#-12345"))
        assertNull(parseHexColorOrNull("+12345"))
    }

    @Test fun `normalizeHexColorInput accepts 6-digit hex with or without hash and normalizes case`() {
        assertEquals("#ff6b35", normalizeHexColorInput("#ff6b35"))
        assertEquals("#ff6b35", normalizeHexColorInput("ff6b35"))
        assertEquals("#ff6b35", normalizeHexColorInput("#FF6B35"))
        assertEquals("#ff6b35", normalizeHexColorInput("Ff6B35"))
        assertEquals("#000000", normalizeHexColorInput("#000000"))
        assertEquals("#ffffff", normalizeHexColorInput("FFFFFF"))
        assertEquals("#09af1c", normalizeHexColorInput("09aF1C"))
    }

    @Test fun `normalizeHexColorInput expands 3-digit shorthand to 6-digit lowercase hex`() {
        assertEquals("#ff6633", normalizeHexColorInput("f63"))
        assertEquals("#ff6633", normalizeHexColorInput("#f63"))
        assertEquals("#ff6633", normalizeHexColorInput("#F63"))
        assertEquals("#00aaff", normalizeHexColorInput("0Af"))
        assertEquals("#000000", normalizeHexColorInput("#000"))
        assertEquals("#ffffff", normalizeHexColorInput("FFF"))
    }

    @Test fun `normalizeHexColorInput trims surrounding whitespace`() {
        assertEquals("#ff6b35", normalizeHexColorInput("  #FF6B35  "))
        assertEquals("#ff6b35", normalizeHexColorInput("\tff6b35\n"))
        assertEquals("#aabbcc", normalizeHexColorInput("   #AbC \r\n"))
        assertEquals("#112233", normalizeHexColorInput(" 123 "))
    }

    @Test fun `normalizeHexColorInput rejects invalid characters, signs, and lengths`() {
        val invalidInputs = listOf(
            "",
            "   ",
            "#",
            "##ff6b35",
            "##f63",
            "#1",
            "#12",
            "#1234",
            "#12345",
            "#1234567",
            "#12345678",
            "12345678",
            "#gggggg",
            "#ff6b3z",
            "#12g",
            "+12345",
            "-12345",
            "+12",
            "-12",
            "#ff 6b35",
            "#f 63",
            "ff6b35#",
            "rgb(255,107,53)",
        )
        invalidInputs.forEach { raw ->
            assertNull(normalizeHexColorInput(raw), "Expected null for invalid input '$raw'")
        }
    }

    @Test fun `normalized hex outputs always parse with parseHexColorOrNull`() {
        val samples = listOf("#ff6b35", "00C2A8", "#f63", "  AbC  ", "000")
        samples.forEach { raw ->
            val normalized = normalizeHexColorInput(raw)
            assertNotNull(normalized)
            assertNotNull(parseHexColorOrNull(normalized))
        }
    }

    @Test fun `recordRecentHexColor adds normalized color to front of list`() {
        assertEquals(listOf("#123456"), recordRecentHexColor(emptyList(), "#123456"))
        assertEquals(listOf("#ff6633"), recordRecentHexColor(emptyList(), "  F63  "))
        assertEquals(
            listOf("#00cc88", "#123456"),
            recordRecentHexColor(listOf("#123456"), "00CC88"),
        )
    }

    @Test fun `recordRecentHexColor deduplicates case-insensitively and moves existing color to front`() {
        val initial = listOf("#112233", "#aabbcc", "#445566")
        assertEquals(
            listOf("#aabbcc", "#112233", "#445566"),
            recordRecentHexColor(initial, "#AABBCC"),
        )
        assertEquals(
            listOf("#aabbcc", "#112233", "#445566"),
            recordRecentHexColor(initial, "abc"),
        )
        assertEquals(
            listOf("#aabbcc", "#112233", "#445566"),
            recordRecentHexColor(listOf("#112233", "#AABBCC", "#445566"), "#aabbcc"),
        )
        assertEquals(
            listOf("#445566", "#112233", "#aabbcc"),
            recordRecentHexColor(initial, "  #445566  "),
        )
    }

    @Test fun `recordRecentHexColor enforces default cap of 6 and evicts oldest entry`() {
        val sixColors = listOf(
            "#111111",
            "#222222",
            "#333333",
            "#444444",
            "#555555",
            "#666666",
        )
        // Adding a 7th distinct color evicts the oldest (#666666)
        assertEquals(
            listOf("#777777", "#111111", "#222222", "#333333", "#444444", "#555555"),
            recordRecentHexColor(sixColors, "#777777"),
        )
        // Re-picking the oldest color moves it to front without losing any of the 6 entries
        assertEquals(
            listOf("#666666", "#111111", "#222222", "#333333", "#444444", "#555555"),
            recordRecentHexColor(sixColors, "#666666"),
        )
    }

    @Test fun `recordRecentHexColor supports custom maxSize limits`() {
        val initial = listOf("#111111", "#222222", "#333333")
        assertEquals(
            listOf("#444444", "#111111", "#222222"),
            recordRecentHexColor(initial, "#444444", maxSize = 3),
        )
        assertEquals(
            listOf("#444444"),
            recordRecentHexColor(initial, "#444444", maxSize = 1),
        )
        assertEquals(
            emptyList(),
            recordRecentHexColor(initial, "#444444", maxSize = 0),
        )
        assertEquals(
            emptyList(),
            recordRecentHexColor(initial, "#444444", maxSize = -2),
        )
    }

    @Test fun `recordRecentHexColor ignores invalid hex inputs without altering existing list`() {
        val initial = listOf("#112233", "#445566")
        assertEquals(initial, recordRecentHexColor(initial, ""))
        assertEquals(initial, recordRecentHexColor(initial, "   "))
        assertEquals(initial, recordRecentHexColor(initial, "#12345"))
        assertEquals(initial, recordRecentHexColor(initial, "#zzzzzz"))
        assertEquals(initial, recordRecentHexColor(initial, "##112233"))
        assertEquals(emptyList(), recordRecentHexColor(emptyList(), "invalid"))
    }
}
