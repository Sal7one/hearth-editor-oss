package dev.hearth.craft

/** Blocking FilmCraft edits on saved snapshots. Call from an I/O dispatcher. */
object CraftExtras {
    init {
        System.loadLibrary("hearth_craft_extras")
    }

    /**
     * Writes a complete project to a new file in an existing directory.
     * Throws [IllegalStateException] on an invalid operation or I/O failure.
     */
    external fun transform(sourcePath: String, destinationPath: String, operationJson: String)
}
