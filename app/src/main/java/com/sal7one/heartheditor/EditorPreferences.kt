package com.sal7one.heartheditor

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

internal enum class EditorLanguage(val tag: String, val nativeName: String) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية"),
    CHINESE("zh-Hans", "简体中文");

    companion object {
        fun fromTag(tag: String?): EditorLanguage? = entries.firstOrNull { it.tag == tag }

        fun forSystem(locale: Locale): EditorLanguage =
            when (locale.language) {
                "ar" -> ARABIC
                "zh" -> CHINESE
                else -> ENGLISH
            }
    }
}

/** App-owned preference: choosing a language never changes the device locale. */
internal class EditorPreferences(context: Context, name: String = "editor-preferences") {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun language(systemLocale: Locale = Locale.getDefault()): EditorLanguage =
        EditorLanguage.fromTag(preferences.getString("language", null))
            ?: EditorLanguage.forSystem(systemLocale)

    /**
     * Call off the main thread; commit before recreating so process death cannot lose the choice.
     */
    fun saveLanguage(language: EditorLanguage) {
        check(preferences.edit().putString("language", language.tag).commit()) {
            "Cannot save the language preference"
        }
    }
}

internal fun Context.withEditorLanguage(language: EditorLanguage): Context {
    val locale = Locale.forLanguageTag(language.tag)
    val configuration =
        Configuration(resources.configuration).apply {
            setLocales(LocaleList(locale))
            setLayoutDirection(locale)
        }
    return createConfigurationContext(configuration)
}
