package dev.hearth.feature.video

import dev.hearth.core.model.AppLanguage

internal fun AppLanguage.videoText(en: String, ar: String, zh: String): String =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

internal fun videoTime(microseconds: Long): String {
    val value = microseconds.coerceAtLeast(0)
    val seconds = value / 1_000_000
    val hundredths = value % 1_000_000 / 10_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}.${hundredths.toString().padStart(2, '0')}"
}
