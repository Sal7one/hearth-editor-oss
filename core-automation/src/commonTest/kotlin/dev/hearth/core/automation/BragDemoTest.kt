package dev.hearth.core.automation

import kotlinx.serialization.json.*
import kotlin.test.*

class BragDemoTest {
    private val demo = BragDemo.draft("Hearth Editor", "Adjust exposure\nOpen a photo\nDrag the slider\nCheck the result", listOf(false,true,false))

    @Test fun offlinePlanBuildsAnActionAndAResultFromTheSuppliedProduct() {
        assertEquals(listOf(3,1,2,3,3), demo.sources)
        assertEquals(listOf("Adjust exposure","Open a photo","Drag the slider","Check the result","Hearth Editor"),demo.beats)
        val edit = demo.copy(tap = listOf(25,750)).edit(100u,3,true)
        assertEquals("hearth.video.brag",edit.commandId)
        val direction = edit.parameters.getValue("demo").jsonObject
        assertEquals(setOf("sources","moments","sound","accent","tap"),direction.keys)
        assertEquals(true,direction.getValue("sound").jsonPrimitive.boolean)
        assertEquals("100", edit.parameters["sequence"].toString())
        assertFalse(edit.parameters.containsKey("share"))
    }

    @Test fun theDirectorCannotChooseOtherAssetsOrSendCommands() {
        val json = Json.encodeToJsonElement(BragDemo.serializer(), demo).jsonObject
        assertEquals(demo,BragDemo.parse(json.toString(),3))
        assertNull(BragDemo.parse(json.toString(),2))
        assertNull(BragDemo.parse(JsonObject(json+("path" to JsonPrimitive("/private"))).toString(),3))
        assertNull(BragDemo.parse(JsonObject(json+("command" to JsonPrimitive("file.save"))).toString(),3))
        assertNull(BragDemo.parse("{}",3))
        assertFalse(demo.copy(tap = listOf(9,1001)).valid(3))
        assertFalse(demo.copy(moments = listOf(2,1,1,1,-1)).valid(3))
        assertFalse(demo.copy(accent = "green").valid(3))
        assertFalse(demo.copy(beats = List(5) { "this sentence is too long" }).valid(3))
        assertFails { demo.edit(0u,3,false) }
    }

    @Test fun singleRecordingUsesDistinctWindowsAndRespectsTheBriefLanguage() {
        val short = BragDemo.draft("المحرر","افتح الصورة، حرّك المؤشر، راجع النتيجة",listOf(true))
        assertTrue(short.valid(1))
        assertEquals(List(5) {1},short.sources)
        assertEquals(listOf(0,1,2),short.moments.subList(1,4))
        assertEquals("المحرر",short.beats.last())
        assertTrue(BragDemo.draft("编辑器","导入图片。调整亮度。查看结果",listOf(false,true)).valid(2))
    }
}
