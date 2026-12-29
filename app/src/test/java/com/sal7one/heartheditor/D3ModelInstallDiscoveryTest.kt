package com.sal7one.heartheditor

import dev.hearth.core.ai.models.D3EdgeInstaller
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class D3ModelInstallDiscoveryTest {
    @Test fun onlyPublishedBundlesAreDiscoveredAndDiscoveryDoesNotVerifyOrDeleteThem() {
        val root = Files.createTempDirectory("d3-discovery").toFile()
        try {
            val complete = root.resolve("d3-edge-complete").apply { mkdir() }
            complete.resolve(D3EdgeInstaller.READY_FILE).writeText("marker alone is not verification")
            val incomplete = root.resolve("d3-edge-partial").apply { mkdir() }
            incomplete.resolve("partial").writeText("keep")
            root.resolve("other").apply { mkdir() }.resolve(D3EdgeInstaller.READY_FILE).writeText("not a bundle")
            assertEquals(listOf(complete), d3PublishedDirectories(root))
            assertEquals("keep", incomplete.resolve("partial").readText())
        } finally { root.deleteRecursively() }
    }
}
