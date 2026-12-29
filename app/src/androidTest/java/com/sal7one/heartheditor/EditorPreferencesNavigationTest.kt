package com.sal7one.heartheditor

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Preference/resource and saved-route boundary tests; these are not screenshot or process-kill UI
 * tests.
 */
@RunWith(AndroidJUnit4::class)
class EditorPreferencesNavigationTest {
    @Test
    fun explicitChoiceSurvivesNewPreferenceInstanceAndSystemLanguageChange() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "locale-test-${UUID.randomUUID()}"
        try {
            val preferences = EditorPreferences(context, name)
            assertEquals(
                EditorLanguage.ARABIC,
                preferences.language(Locale.forLanguageTag("ar-SA")),
            )
            assertEquals(
                EditorLanguage.CHINESE,
                preferences.language(Locale.forLanguageTag("zh-TW")),
            )
            assertEquals(EditorLanguage.ENGLISH, preferences.language(Locale.FRENCH))
            EditorLanguage.entries.forEach { choice ->
                preferences.saveLanguage(choice)
                assertEquals(choice, EditorPreferences(context, name).language(Locale.JAPANESE))
            }
            context
                .getSharedPreferences(name, Context.MODE_PRIVATE)
                .edit()
                .putString("language", "unsupported-or-corrupt")
                .commit()
            assertEquals(
                EditorLanguage.ENGLISH,
                EditorPreferences(context, name).language(Locale.US),
            )
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test
    fun selectedLocaleResolvesRealResourcesAndChromeDirectionWithoutChangingDeviceLocale() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deviceLocale = Locale.getDefault()
        val labels =
            mapOf(
                EditorLanguage.ENGLISH to "Language",
                EditorLanguage.ARABIC to "اللغة",
                EditorLanguage.CHINESE to "语言",
            )
        labels.forEach { (language, label) ->
            val localized = context.withEditorLanguage(language)
            assertEquals(label, localized.getString(R.string.locale_language))
            assertEquals(language.tag, localized.resources.configuration.locales[0].toLanguageTag())
            assertEquals(
                if (language == EditorLanguage.ARABIC) View.LAYOUT_DIRECTION_RTL
                else View.LAYOUT_DIRECTION_LTR,
                localized.resources.configuration.layoutDirection,
            )
            assertEquals(deviceLocale, Locale.getDefault())
        }
    }

    @Test
    fun everyRouteAndProjectIdSurvivesParcelRoundTrip() {
        val id = "00000000-0000-4000-8000-000000000001"
        val routes =
            listOf(
                EditorRoute.Home,
                EditorRoute.Library,
                EditorRoute.Jobs,
                EditorRoute.Link,
                EditorRoute.Photo(id),
                EditorRoute.Video(id),
            )
        routes.forEach { route ->
            val saved =
                Bundle().apply {
                    putString("route", route.savedValue)
                    putString("returnRoute", EditorRoute.Library.savedValue)
                }
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(saved)
                parcel.setDataPosition(0)
                val restored = parcel.readBundle(javaClass.classLoader)!!
                assertEquals(route, EditorRoute.restore(restored.getString("route")!!))
                assertEquals(
                    EditorRoute.Library,
                    EditorRoute.restore(restored.getString("returnRoute")!!).homeSection(),
                )
                assertEquals(
                    route.projectId,
                    EditorRoute.restore(restored.getString("route")!!).projectId,
                )
            } finally {
                parcel.recycle()
            }
        }
    }

    @Test
    fun malformedOrUnknownSavedRoutesNeverReachProjectStorage() {
        listOf(
                "",
                "unknown",
                "photo/../outside",
                "video/",
                "photo/not-an-id",
                "photo/00000000-0000-4000-8000-000000000001/extra",
                "other/00000000-0000-4000-8000-000000000001",
            )
            .forEach { value ->
                val restored = EditorRoute.restore(value)
                assertEquals(EditorRoute.Home, restored)
                assertNull(restored.projectId)
            }
        assertEquals(
            EditorRoute.Home,
            EditorRoute.Photo("00000000-0000-4000-8000-000000000001").homeSection(),
        )
        assertEquals(EditorRoute.Jobs, EditorRoute.Jobs.homeSection())
    }
}
