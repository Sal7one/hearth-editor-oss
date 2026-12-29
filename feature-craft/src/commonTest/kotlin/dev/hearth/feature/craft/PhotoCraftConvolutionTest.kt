package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class PhotoCraftConvolutionTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `identity default and invalid forms`() {
        assertEquals(PhotoConvolutionValues(photoKernelPreset(PhotoKernelPreset.IDENTITY), 1f, 0f), photoConvolutionValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_CONVOLUTION))
        assertNull(photoConvolutionValues(params("""{"kernel":[1]}""")))
        assertNull(photoConvolutionValues(params("""{"scale":0}""")))
        assertNull(photoConvolutionValues(params("""{"offset":"2"}""")))
    }

    @Test fun `changing offset retains kernel scale and target`() {
        val rawKernel = photoKernelPreset(PhotoKernelPreset.SHARPEN).joinToString(",")
        val initial = params("""{"kernel":[$rawKernel],"scale":2,"layer":7,"target":"mask"}""")
        assertEquals(25, initial["kernel"]!!.jsonArray.size)
        val changed = photoConvolutionUpdate(initial, "offset", JsonPrimitive(5))
        assertEquals(JsonPrimitive(5), changed["offset"])
        for (key in listOf("kernel", "scale", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
