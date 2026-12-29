package com.sal7one.heartheditor

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.editor.core.ProjectKind
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedImportFailureTest {
    @Test
    fun missingProviderLeavesNoPartialProject() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            expectEditorFailure<Exception> {
                store.import(Uri.parse("content://missing.hearth.test/photo"), ProjectKind.PHOTO)
            }
            assertTrue(store.scan().projects.isEmpty())
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
        }
}
