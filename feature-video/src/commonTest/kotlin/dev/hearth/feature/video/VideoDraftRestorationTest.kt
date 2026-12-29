package dev.hearth.feature.video

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoDraftRestorationTest {
    private val scope =
        object : SaverScope {
            override fun canBeSaved(value: Any) = true
        }

    private fun <T : Any> restore(saver: Saver<T, out Any>, original: T): T {
        @Suppress("UNCHECKED_CAST") val typed = saver as Saver<T, Any>
        val saved = with(typed) { scope.save(original) }!!
        return typed.restore(saved)!!
    }

    @Test
    fun restoresTextAndStyleWithoutReplacingUnicodeOrInProgressInput() {
        val draft =
            TextDraft(
                text = "سوق الجمعة · 星期五",
                font = VideoTextFont.READEX,
                sizePt = "48.",
                lineHeight = "1.234567",
                trackingPercent = "-2.5",
                color = VideoTextColor.ROSE,
                preset = VideoTextPreset.SHADOW,
            )
        assertEquals(draft, restore(TextDraftSaver, draft))
    }

    @Test
    fun restoresAudioAndOverlayPresentationDraftsExactly() {
        val audio = AudioDraft("-3.5", "0.510000", "", muted = true)
        val overlay = OverlayDraft("84.123456", "28", "31", "-90", "75.5")
        assertEquals(audio, restore(AudioDraftSaver, audio))
        assertEquals(overlay, restore(OverlayDraftSaver, overlay))
    }
}
