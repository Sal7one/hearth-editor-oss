package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage

internal fun PhotoState.text(english: String, arabic: String, chinese: String): String =
    when (language) {
        AppLanguage.EN -> english
        AppLanguage.AR -> arabic
        AppLanguage.ZH -> chinese
    }
