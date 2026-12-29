package com.sal7one.heartheditor

import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMimeResolutionTest {
    @Test
    fun genericOrMissingSenderMimeUsesProviderType() {
        assertEquals(
            ProjectKind.PHOTO,
            resolveLocalMediaKind("application/octet-stream", "IMAGE/PNG"),
        )
        assertEquals(ProjectKind.VIDEO, resolveLocalMediaKind(null, "video/mp4; codecs=avc1"))
    }

    @Test
    fun contradictoryOrUnsupportedTypesDoNotChooseAnImporter() {
        assertNull(resolveLocalMediaKind("image/png", "video/mp4"))
        assertNull(resolveLocalMediaKind("application/pdf", "image/png"))
        assertNull(resolveLocalMediaKind(null, null))
    }

    @Test
    fun projectMimeNeedsAnExplicitNonConflictingRoute() {
        val hearth = ProjectBundleFormat.MIMETYPE
        org.junit.Assert.assertTrue(isEditableProjectMime(hearth, "application/zip"))
        org.junit.Assert.assertTrue(isEditableProjectMime("application/octet-stream", hearth))
        org.junit.Assert.assertFalse(isEditableProjectMime("image/png", hearth))
        org.junit.Assert.assertFalse(isEditableProjectMime("application/zip", "application/zip"))
        assertNull(resolveLocalMediaKind("image/png", hearth))
        assertNull(resolveLocalMediaKind(hearth, "image/png"))
    }
}
