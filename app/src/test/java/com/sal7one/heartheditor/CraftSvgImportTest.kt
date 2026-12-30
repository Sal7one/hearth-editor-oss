package com.sal7one.heartheditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftSvgImportTest {
    @Test fun acceptsLocalPaintAndUtf8() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg"><title>ملصق</title><path fill="url(#a)" d="M1 3L5 4Z"/></svg>"""
        assertEquals(svg, readCraftSvg(("\uFEFF" + svg).encodeToByteArray()))
    }

    @Test fun rejectsMalformedExternalOrUnboundedArt() {
        listOf(
            "<svg><path></svg>", "<html><svg/></html>", "<!DOCTYPE svg><svg/>",
            "<svg onload='go()'/>", "<svg><script/></svg>", "<svg><image href='file:///x'/></svg>",
            "<svg><path fill='url( https://example.org )'/></svg>",
            "<svg>" + "<g>".repeat(100) + "</g>".repeat(100) + "</svg>",
        ).forEach { assertTrue(it, runCatching { readCraftSvg(it.encodeToByteArray()) }.isFailure) }
        assertTrue(runCatching { readCraftSvg(byteArrayOf(-1)) }.isFailure)
    }
}
