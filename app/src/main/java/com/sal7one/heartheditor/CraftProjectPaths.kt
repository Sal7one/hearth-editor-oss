package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Project-owned directories only. Never follow a link or replace an existing file. */
internal class CraftProjectPaths(private val root: File) {
    fun root(): File = ensureDirectory(root)

    fun project(id: String): File {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) {
            "Invalid project ID"
        }
        return ensureDirectory(File(root(), id))
    }

    fun assets(id: String): File = ensureDirectory(File(project(id), "assets"))

    fun exports(id: String): File = ensureDirectory(File(project(id), "exports"))

    private fun ensureDirectory(directory: File): File {
        val path = directory.toPath()
        check(!Files.isSymbolicLink(path)) { "Project storage contains a symbolic link" }
        if (!Files.exists(path)) {
            try {
                Files.createDirectory(path)
            } catch (e: java.nio.file.FileAlreadyExistsException) {
                // Another caller may have created it; check its type below.
            }
        }
        check(!Files.isSymbolicLink(path) && Files.isDirectory(path)) {
            "Project storage is not a safe directory"
        }
        return directory
    }
}
