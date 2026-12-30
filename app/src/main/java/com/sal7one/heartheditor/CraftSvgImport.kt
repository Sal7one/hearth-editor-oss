package com.sal7one.heartheditor

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** Only static, self-contained vector artwork belongs in the comparison panel. */
internal fun readCraftSvg(bytes: ByteArray): String {
    require(bytes.size in 1..8 * 1024 * 1024) { "Choose a nonempty SVG up to 8 MB." }
    val svg = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").trim()
    require(!svg.contains("<!DOCTYPE", ignoreCase = true) && !svg.contains("<!ENTITY", ignoreCase = true)) {
        "Save the SVG without a document type or custom entities."
    }
    val blocked = setOf("script", "foreignobject", "animate", "animatetransform", "animatemotion", "set", "style")
    val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
    val handler = object : DefaultHandler() {
        var depth = 0
        var elements = 0
        override fun resolveEntity(publicId: String?, systemId: String?) = error("External entities are unsupported.")
        override fun processingInstruction(target: String?, data: String?) = error("Unsupported SVG instruction.")
        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (depth == 0) {
                require(qName == "svg" && (uri.isEmpty() || uri == "http://www.w3.org/2000/svg")) {
                    "Choose an SVG document."
                }
            }
            require(++depth <= 96 && ++elements <= 50_000) { "SVG is too complex." }
            require(localName.lowercase() !in blocked) { "Use static artwork with inline presentation attributes." }
            for (i in 0 until attributes.length) {
                val key = attributes.getLocalName(i).lowercase()
                val value = attributes.getValue(i).trim()
                require(!key.startsWith("on") && key != "base" && (key !in setOf("src", "href") || value.startsWith('#'))) {
                    "Remove external links and event handlers from the SVG."
                }
                require(!value.contains("@import", true) && !externalPaint.containsMatchIn(value)) {
                    "Only local SVG paint references are supported."
                }
            }
        }
        override fun endElement(uri: String, localName: String, qName: String) { depth-- }
    }
    reader.parse(InputSource(StringReader(svg)), handler)
    return svg
}

private val externalPaint = Regex("""url\s*\((?!\s*['"]?#)""", RegexOption.IGNORE_CASE)
