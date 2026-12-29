package com.sal7one.heartheditor

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IncomingMediaIntentTest {
    private val photo = Uri.parse("content://photos.example/1")
    private val video = Uri.parse("content://videos.example/2")

    @Test
    fun imageAndVideoSharesResolveToTheMatchingLocalImporter() {
        assertEquals(
            IncomingMediaIntent.Accepted(photo, ProjectKind.PHOTO),
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, photo)
            ),
        )
        assertEquals(
            IncomingMediaIntent.Accepted(video, ProjectKind.VIDEO),
            parseIncomingMediaIntent(Intent(Intent.ACTION_VIEW, video)) { "video/mp4" },
        )
    }

    @Test
    fun unsafeOrAmbiguousSharesAreRejectedBeforeOpeningAProject() {
        val multiple =
            ClipData.newRawUri("first", photo).apply {
                addItem(ClipData.Item(video))
            }
        listOf(
                Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, photo)
                    .apply { clipData = multiple },
                Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, photo)
                    .apply { clipData = ClipData.newRawUri("other", video) },
                Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///sdcard/private.png")),
                Intent(Intent.ACTION_VIEW).setDataAndType(photo, "application/pdf"),
            )
            .forEach { assertTrue(parseIncomingMediaIntent(it) is IncomingMediaIntent.Rejected) }
    }

    @Test
    fun genericSenderUsesProviderMimeButConflictsStayRejected() {
        assertEquals(
            IncomingMediaIntent.Accepted(photo, ProjectKind.PHOTO),
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_SEND)
                    .setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_STREAM, photo)
            ) {
                "IMAGE/PNG"
            },
        )
        assertEquals(ProjectKind.VIDEO, resolveLocalMediaKind(null, "video/mp4; codecs=avc1"))
        assertNull(resolveLocalMediaKind("image/png", "video/mp4"))
        assertNull(resolveLocalMediaKind("application/pdf", "image/png"))
    }

    @Test
    fun onlyExplicitHearthMimeRoutesExternalProjectFiles() {
        val bundle = Uri.parse("content://documents.example/project")
        assertEquals(
            IncomingMediaIntent.EditableProject(bundle),
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_VIEW).setDataAndType(bundle, ProjectBundleFormat.MIMETYPE)
            ) {
                "application/octet-stream"
            },
        )
        assertEquals(
            IncomingMediaIntent.EditableProject(bundle),
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_SEND)
                    .setType(ProjectBundleFormat.MIMETYPE)
                    .putExtra(Intent.EXTRA_STREAM, bundle)
            ) {
                ProjectBundleFormat.MIMETYPE
            },
        )
        assertTrue(
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_VIEW).setDataAndType(bundle, "application/zip")
            ) {
                "application/zip"
            }
                is IncomingMediaIntent.Rejected
        )
        assertTrue(
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(
                        Uri.parse("file:///sdcard/project.hearthproj"),
                        ProjectBundleFormat.MIMETYPE,
                    )
            )
                is IncomingMediaIntent.Rejected
        )
        assertTrue(
            parseIncomingMediaIntent(
                Intent(Intent.ACTION_VIEW).setDataAndType(bundle, "image/png")
            ) {
                ProjectBundleFormat.MIMETYPE
            }
                is IncomingMediaIntent.Rejected
        )
    }
}
