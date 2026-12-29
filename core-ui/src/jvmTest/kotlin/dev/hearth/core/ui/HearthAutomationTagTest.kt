package dev.hearth.core.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class HearthAutomationTagTest {
    @Test fun literalTagsInEditorSurfacesSatisfyTheRuntimeContract() {
        // Invalid tags throw during composition, even on buttons the user never taps.
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { it.resolve("feature-craft/src").isDirectory }
        val literal = Regex("""\.hearthTag\(\s*"([^"$]*)"\s*\)""")
        val invalid = mutableListOf<String>()
        var examined = 0
        val modules = root.listFiles().orEmpty().filter {
            it.isDirectory && (it.name in setOf("app", "core-ui") || it.name.startsWith("feature-"))
        }
        for (module in modules) {
            for (file in module.resolve("src").walkTopDown().filter { it.extension == "kt" }) {
                for (match in literal.findAll(file.readText())) {
                    val tag = match.groupValues[1]
                    examined++
                    if (!isHearthAutomationTag(tag)) invalid += "${file.name}: $tag"
                }
            }
        }
        assertTrue(examined > 0)
        assertTrue(invalid.isEmpty(), invalid.joinToString())
    }
}
