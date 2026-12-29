package dev.hearth.feature.home

import dev.hearth.core.common.MediaTime
import dev.hearth.core.model.AppLanguage

/**
 * Presentation of verified saved document values; filenames and media time are never translated.
 */
object HomeProjectDetails {
    fun photo(editCount: Int, language: AppLanguage): String {
        require(editCount >= 0)
        return when (language) {
            AppLanguage.EN -> "${if (editCount == 1) "1 edit" else "$editCount edits"} · saved"
            AppLanguage.AR ->
                "${when (editCount) {
                0 -> "دون تعديلات"
                1 -> "تعديل واحد"
                2 -> "تعديلان"
                in 3..10 -> "${arabicDigits(editCount)} تعديلات"
                else -> "${arabicDigits(editCount)} تعديلًا"
            }} · محفوظ"
            AppLanguage.ZH -> "$editCount 项修改 · 已保存"
        }
    }

    fun video(durationUs: Long, language: AppLanguage): String {
        require(durationUs >= 0)
        val time = MediaTime.clock(durationUs)
        return when (language) {
            AppLanguage.EN -> "$time · saved"
            AppLanguage.AR -> "\u2066$time\u2069 · محفوظ"
            AppLanguage.ZH -> "$time · 已保存"
        }
    }

    private fun arabicDigits(value: Int) =
        value.toString().map { "٠١٢٣٤٥٦٧٨٩"[it - '0'] }.joinToString("")
}
