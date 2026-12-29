package com.sal7one.heartheditor

import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectCodec
import java.security.MessageDigest

/** Content-addressed review guard; accepting a stale plan never changes a document. */
internal object ProjectRevision {
    fun of(project: EditorProject): String =
        MessageDigest.getInstance("SHA-256")
            .digest(ProjectCodec.encode(project).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
