package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage

/** A saved photo history count, shared by the editor, Layers and export presentations. */
internal fun photoEditCount(count: Int, language: AppLanguage): String {
    require(count >= 0)
    return when (language) {
        AppLanguage.EN -> if (count == 1) "1 edit" else "$count edits"
        AppLanguage.AR ->
            when (count) {
                0 -> "دون تعديلات"
                1 -> "تعديل واحد"
                2 -> "تعديلان"
                in 3..10 -> "${arabicDigits(count)} تعديلات"
                else -> "${arabicDigits(count)} تعديلًا"
            }
        AppLanguage.ZH -> "$count 次编辑"
    }
}

private fun arabicDigits(value: Int) =
    value.toString().map { "٠١٢٣٤٥٦٧٨٩"[it - '0'] }.joinToString("")
