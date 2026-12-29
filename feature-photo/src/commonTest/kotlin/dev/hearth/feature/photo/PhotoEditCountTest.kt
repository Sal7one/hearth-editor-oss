package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals

class PhotoEditCountTest {
    @Test
    fun singularAndArabicNumberFormsMatchSavedHistory() {
        assertEquals("0 edits", photoEditCount(0, AppLanguage.EN))
        assertEquals("1 edit", photoEditCount(1, AppLanguage.EN))
        assertEquals("2 edits", photoEditCount(2, AppLanguage.EN))
        assertEquals("دون تعديلات", photoEditCount(0, AppLanguage.AR))
        assertEquals("تعديل واحد", photoEditCount(1, AppLanguage.AR))
        assertEquals("تعديلان", photoEditCount(2, AppLanguage.AR))
        assertEquals("٣ تعديلات", photoEditCount(3, AppLanguage.AR))
        assertEquals("١١ تعديلًا", photoEditCount(11, AppLanguage.AR))
        assertEquals("1 次编辑", photoEditCount(1, AppLanguage.ZH))
    }
}
