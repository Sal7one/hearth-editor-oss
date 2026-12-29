package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftFilterGalleryTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `empty and all hidden stacks are neutral`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_FILTER_GALLERY))
        assertTrue(photoGalleryIsNeutral(params("{}")))
        assertTrue(photoGalleryIsNeutral(params("""{"effects":[{"filter":"glass","visible":false}]}""")))
        assertFalse(photoGalleryIsNeutral(params("""{"effects":[{"filter":"glass"}]}""")))
        assertFalse(photoGalleryIsNeutral(params("""{"effects":[{"filter":"unknown"}]}""")))
        assertNull(photoGalleryEffects(params("""{"effects":[{"filter":"unknown"}]}""")))
        assertNull(photoGalleryEffects(params("""{"list":true}""")))
    }

    @Test fun `reordering hiding and removing retain untouched peer entries`() {
        val initial = params("""{"target":"mask","layer":7,"effects":[{"filter":"glass","params":{"distortion":7},"future":3},{"filter":"watercolor","params":{"texture":2}}]}""")
        val effects = assertNotNull(photoGalleryEffects(initial))
        val hidden = photoGalleryVisible(effects.first(), false)
        assertEquals(JsonPrimitive(false), hidden["visible"])
        assertEquals(effects.first()["params"], hidden["params"])
        assertEquals(effects.first()["future"], hidden["future"])
        val changed = photoGalleryWithEffects(initial, listOf(effects.last(), hidden))
        assertEquals(effects.last(), photoGalleryEffects(changed)!!.first())
        assertEquals(initial["target"], changed["target"])
        assertEquals(initial["layer"], changed["layer"])
        assertFalse(photoGalleryIsNeutral(changed))
        assertTrue(photoGalleryIsNeutral(photoGalleryWithEffects(initial, emptyList())))
    }

    @Test fun `editing settings retains nested peers and flat fallback`() {
        val nested = params("""{"filter":"glass","distortion":99,"params":{"distortion":7,"texture":"frosted"},"visible":true}""")
        val changed = photoGalleryUpdateSetting(nested, "distortion", 9)
        assertEquals(JsonPrimitive(99), changed["distortion"])
        assertEquals(JsonPrimitive(9), changed["params"]!!.jsonObject["distortion"])
        assertEquals(JsonPrimitive("frosted"), changed["params"]!!.jsonObject["texture"])
        val flat = params("""{"filter":"glass","distortion":7,"texture":"canvas"}""")
        val changedFlat = photoGalleryUpdateSetting(flat, "distortion", 10)
        assertEquals(JsonPrimitive(10), changedFlat["distortion"])
        assertEquals(JsonPrimitive("canvas"), changedFlat["texture"])
        val settings = photoGallerySettings("watercolor")!!
        assertEquals(10f, settings.single { it.key == "shadowIntensity" }.max)
        assertNull(photoGallerySettingValues(params("""{"filter":"watercolor","shadowIntensity":"bad"}"""), settings))
    }

    @Test fun `additional effects expose source-backed numeric defaults`() {
        val filters = listOf("fresco", "posterEdges", "sponge", "accentedEdges", "angledStrokes", "crosshatch", "darkStrokes", "inkOutlines", "spatter", "oceanRipple", "chrome", "notePaper", "photocopy", "reticulation", "stamp", "tornEdges", "waterPaper", "craquelure", "mosaicTiles", "patchwork")
        filters.forEach { name ->
            val settings = assertNotNull(photoGallerySettings(name))
            val actual = assertNotNull(photoGallerySettingValues(params("""{"filter":"$name"}"""), settings))
            assertEquals(settings.map { it.initial }, actual)
            assertTrue(settings.all { it.initial in it.min..it.max })
        }
    }

    @Test fun `remaining effects expose numeric defaults without changing custom peers`() {
        val filters = listOf("neonGlow", "paintDaubs", "paletteKnife", "plasticWrap", "roughPastels", "smudgeStick", "underpainting", "sprayedStrokes", "sumiE", "diffuseGlow", "basRelief", "chalkCharcoal", "conteCrayon", "graphicPen", "halftonePattern", "plaster", "grain", "texturizer")
        filters.forEach { name ->
            val settings = assertNotNull(photoGallerySettings(name))
            assertEquals(settings.map { it.initial }, photoGallerySettingValues(params("""{"filter":"$name"}"""), settings))
            assertTrue(settings.all { it.initial in it.min..it.max })
        }
    }

    @Test fun `gallery choices and switches preserve native fields`() {
        val choice = photoGalleryChoices("glass").single()
        val effect = params("""{"filter":"glass","params":{"texture":"canvas","invert":false,"distortion":7},"visible":true}""")
        assertEquals("canvas", photoGalleryChoiceValue(effect, choice))
        assertEquals(false, photoGalleryBooleanValue(effect, "invert"))
        val changed = photoGalleryUpdateSetting(effect, "texture", JsonPrimitive("blocks"))
        val nested = changed["params"]!!.jsonObject
        assertEquals(JsonPrimitive("blocks"), nested["texture"])
        assertEquals(JsonPrimitive(false), nested["invert"])
        assertEquals(JsonPrimitive(7), nested["distortion"])
        assertEquals("canvas", photoGalleryChoiceValue(params("""{"filter":"glass","texture":2}"""), choice))
        assertNull(photoGalleryChoiceValue(params("""{"filter":"glass","texture":"other"}"""), choice))
        assertEquals(true, photoGalleryBooleanValue(params("""{"filter":"glass","invert":1}"""), "invert"))
    }

    @Test fun `colors preserve inherit defaults custom alpha and peer entries`() {
        val effect = params("""{"filter":"neonGlow","params":{"glowColor":[0.2,0.4,0.6,0.37],"glowSize":4},"visible":true}""")
        val gallery = params("""{"foreground":"#ff0000","background":"#ffffff"}""")
        assertEquals(listOf("foreground", "background", "glowColor"), photoGalleryColorKeys("neonGlow"))
        assertEquals(PhotoGalleryColor.SessionDefault, photoGalleryColor(effect, params("{}"), "foreground"))
        val inherited = photoGalleryColor(effect, gallery, "foreground") as PhotoGalleryColor.Known
        assertTrue(inherited.inherited)
        val custom = photoGalleryColor(effect, gallery, "glowColor") as PhotoGalleryColor.Known
        val channels = custom.channels.toMutableList()
        channels[0] = JsonPrimitive(.8)
        val changed = photoGalleryColorUpdate(effect, "glowColor", channels)
        val next = photoGalleryColor(changed, gallery, "glowColor") as PhotoGalleryColor.Known
        assertEquals(JsonPrimitive(.37), next.channels[3])
        assertEquals(JsonPrimitive(4), changed["params"]!!.jsonObject["glowSize"])
        assertEquals(PhotoGalleryColor.Unsupported, photoGalleryColor(params("""{"foreground":"hsl(10)"}"""), params("{}"), "foreground"))
        assertEquals(PhotoGalleryColor.Unsupported, photoGalleryColor(params("""{"foreground":[2,0,0]}"""), params("{}"), "foreground"))
    }
}
