package com.sal7one.heartheditor

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CraftTracePrivacyTest {
    @Test fun preservesSemanticSettingsButNeverFreeTextPathsOrErrors() {
        val input = buildJsonObject {
            put("brightness", 15)
            put("visible", true)
            put("text", "Private title")
            put("path", "/private/Pictures/example.jpg")
            put("error", "provider /private/Pictures/example.jpg failed")
            put("layer", "secret-layer-name")
        }
        val result = CraftTracePrivacy.filter(input)
        assertEquals(15, result.getValue("brightness").jsonPrimitive.int)
        assertTrue(result.getValue("visible").jsonPrimitive.boolean)
        assertTrue(result.getValue("redacted").jsonPrimitive.boolean)
        assertFalse(result.toString().contains("Private"))
        assertFalse(result.toString().contains("example.jpg"))
        assertFalse(result.toString().contains("secret-layer-name"))
    }

    @Test fun groupedEditsKeepOrderAndOnlyApprovedParameterTypes() {
        val input = buildJsonObject {
            put("commands", buildJsonArray {
                add(buildJsonObject {
                    put("id", "type.create")
                    put("params", buildJsonObject { put("text", "private text"); put("size", 40); put("path", "/secret") })
                })
                add(buildJsonObject {
                    put("id", "image.crop")
                    put("params", buildJsonObject { put("width", 128); put("height", 64) })
                })
            })
        }
        val commands = CraftTracePrivacy.filter(input, setOf("type.create", "image.crop")).getValue("commands").jsonArray
        assertEquals(listOf("type.create", "image.crop"), commands.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        val first = commands.first().jsonObject.getValue("params").jsonObject
        assertEquals(40, first.getValue("size").jsonPrimitive.int)
        assertTrue(first.getValue("redacted").jsonPrimitive.boolean)
        assertFalse(commands.toString().contains("private text"))
        assertFalse(commands.toString().contains("/secret"))
    }

    @Test fun unknownCommandIdsAreRedactedWithoutChangingOrder() {
        val input = buildJsonObject {
            put("commands", buildJsonArray {
                add(buildJsonObject { put("id", "image.crop") })
                add(buildJsonObject { put("id", "Private_Project_Secret") })
                add(buildJsonObject { put("id", "type.create") })
            })
        }
        val allowed = setOf("image.crop", "type.create")
        val output = CraftTracePrivacy.filter(input, allowed)
        val commands = output.getValue("commands").jsonArray
        assertEquals(3, commands.size)
        assertEquals("image.crop", commands[0].jsonObject.getValue("id").jsonPrimitive.content)
        assertTrue(commands[1].jsonObject.getValue("redacted").jsonPrimitive.boolean)
        assertEquals("type.create", commands[2].jsonObject.getValue("id").jsonPrimitive.content)
        assertFalse(output.toString().contains("Private_Project_Secret"))
        assertNull(CraftTracePrivacy.command("Private_Project_Secret", allowed))
        assertEquals("hearth.place", CraftTracePrivacy.command("hearth.place", emptySet()))
        assertNull(CraftTracePrivacy.command("hearth.fake", emptySet()))
    }

    @Test fun detailsAreBoundedEvenForManyValidParameters() {
        val number = Json.parseToJsonElement("1.2345678901234567890123456789")
        val keys = listOf("time", "intensity", "brightness", "contrast", "exposure", "offset", "gamma", "vibrance", "saturation", "hue", "opacity", "fill", "width", "height", "x", "y", "left", "top", "right", "bottom", "radius", "amount", "size", "hardness", "flow", "angle", "rotation", "scale", "speed", "duration", "feather", "threshold", "levels")
        val input = buildJsonObject {
            put("commands", buildJsonArray {
                repeat(32) {
                    add(buildJsonObject {
                        put("id", "image.crop")
                        put("params", buildJsonObject { keys.forEach { key -> put(key, number) } })
                    })
                }
            })
        }
        val output = CraftTracePrivacy.filter(input, setOf("image.crop"))
        assertTrue(output.toString().encodeToByteArray().size <= 48 * 1024)
    }

    @Test fun arbitraryStringsAndExcessInputAreOmitted() {
        val input = buildJsonObject {
            put("panel", "my secret")
            put("candidate", "photo.secret.user-data")
            put("width", "500")
            repeat(100) { put("unknown$it", it) }
        }
        val result = CraftTracePrivacy.filter(input)
        assertTrue(result.getValue("redacted").jsonPrimitive.boolean)
        assertFalse(result.containsKey("panel"))
        assertFalse(result.containsKey("candidate"))
        assertFalse(result.containsKey("width"))
    }
}
