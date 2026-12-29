package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.listSaver
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditBatch
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoFilterKind
import dev.hearth.editor.core.blackAndWhiteEnabled

/** All unsaved adjustments own the same revision; selecting a control never replaces its peers. */
internal data class PhotoAdjustmentDraft(
    val projectId: String,
    val revision: String,
    val kind: PhotoFilterKind = PhotoFilterKind.EXPOSURE,
    val texts: Map<PhotoFilterKind, String> = emptyMap(),
    /** null means keep the saved base-photo choice. */
    val blackAndWhite: Boolean? = null,
) {
    init {
        require(kind in BASE_ADJUST_KINDS && texts.keys.all { it in BASE_ADJUST_KINDS })
    }

    val text: String
        get() = textFor(kind)

    val amount: Int?
        get() = amountFor(kind)

    val invalidKinds: List<PhotoFilterKind>
        get() = BASE_ADJUST_KINDS.filter { amountFor(it) == null }

    val changedKinds: List<PhotoFilterKind>
        get() = BASE_ADJUST_KINDS.filter { amountFor(it) != 0 }

    val valid: Boolean
        get() = invalidKinds.isEmpty()

    val dirty: Boolean
        get() = changedKinds.isNotEmpty() || blackAndWhite != null

    val edit: PhotoEdit?
        get() = amount?.let { baseAdjustEdit(kind, it) }

    fun belongsTo(projectId: String, revision: String): Boolean =
        this.projectId == projectId && this.revision == revision

    fun textFor(kind: PhotoFilterKind): String = texts[kind] ?: adjustmentInputText(kind, 0)

    fun amountFor(kind: PhotoFilterKind): Int? = parseAdjustmentAmount(kind, textFor(kind))

    fun withText(value: String): PhotoAdjustmentDraft = copy(texts = texts + (kind to value))

    fun withAmount(value: Int): PhotoAdjustmentDraft {
        require(value in kind.sliderRange)
        return withText(adjustmentInputText(kind, value))
    }

    fun withColor(enabled: Boolean, savedEnabled: Boolean): PhotoAdjustmentDraft =
        copy(blackAndWhite = enabled.takeIf { it != savedEnabled })

    /** A filter tap or slider never writes this command; only explicit Apply submits it. */
    fun command(project: EditorProject, revision: String): PhotoEditBatch? {
        if (!belongsTo(project.id, revision) || !valid) return null
        val edits = buildList {
            blackAndWhite
                ?.takeIf { it != project.blackAndWhiteEnabled() }
                ?.let {
                    add(PhotoEdit(if (it) PhotoEditKind.GRAYSCALE else PhotoEditKind.GRAYSCALE_OFF))
                }
            // Canonical order keeps preview/save identical regardless of chip-browsing order.
            BASE_ADJUST_KINDS.forEach { kind ->
                baseAdjustEdit(kind, checkNotNull(amountFor(kind)))?.let(::add)
            }
        }
        return edits.takeIf { it.isNotEmpty() }?.let(::PhotoEditBatch)
    }

    fun preview(project: EditorProject, revision: String): EditorProject? =
        command(project, revision)?.applyTo(project)

    fun reset(): PhotoAdjustmentDraft = copy(texts = emptyMap(), blackAndWhite = null)

    fun resetSelected(): PhotoAdjustmentDraft = copy(texts = texts - kind)

    /**
     * An untouched filter is neutral. Switching preserves all values, including unfinished text.
     */
    fun select(next: PhotoFilterKind): PhotoAdjustmentDraft {
        require(next in BASE_ADJUST_KINDS)
        return copy(kind = next)
    }

    fun save(): List<String> = buildList {
        add(projectId)
        add(revision)
        add(SAVE_VERSION)
        add(kind.name)
        add(blackAndWhite?.toString() ?: "")
        BASE_ADJUST_KINDS.filter { it in texts }
            .forEach {
                add(it.name)
                add(texts.getValue(it))
            }
    }

    companion object {
        fun saver(projectId: String, revision: String) =
            listSaver<PhotoAdjustmentDraft, String>(
                save = { it.save() },
                restore = { restore(it, projectId, revision) },
            )

        /** Restoration can retain typing, but cannot rebase it onto different source pixels. */
        fun restore(
            saved: List<String>,
            projectId: String,
            revision: String,
        ): PhotoAdjustmentDraft {
            val clean = PhotoAdjustmentDraft(projectId, revision)
            if (saved.size < 4 || saved[0] != projectId || saved[1] != revision) return clean
            if (saved[2] == SAVE_VERSION) {
                if (saved.size !in 5..(5 + BASE_ADJUST_KINDS.size * 2) || saved.size % 2 != 1)
                    return clean
                val kind = PhotoFilterKind.entries.firstOrNull { it.name == saved[3] }
                if (kind !in BASE_ADJUST_KINDS || saved[4] !in listOf("", "true", "false"))
                    return clean
                val texts = mutableMapOf<PhotoFilterKind, String>()
                for (index in 5 until saved.size step 2) {
                    val option = PhotoFilterKind.entries.firstOrNull { it.name == saved[index] }
                    val text = saved[index + 1]
                    if (
                        option !in BASE_ADJUST_KINDS ||
                            text.length > MAX_INPUT_LENGTH ||
                            option in texts
                    )
                        return clean
                    texts[checkNotNull(option)] = text
                }
                return clean.copy(
                    kind = checkNotNull(kind),
                    texts = texts.toMap(),
                    blackAndWhite = saved[4].toBooleanStrictOrNull(),
                )
            }
            // Upgrade a saved single-filter UI draft without enabling any new filter.
            if (saved.size !in 4..5) return clean
            val kind = PhotoFilterKind.entries.firstOrNull { it.name == saved[2] }
            if (kind !in BASE_ADJUST_KINDS || saved[3].length > MAX_INPUT_LENGTH) return clean
            val color = saved.getOrNull(4).orEmpty()
            if (color !in listOf("", "true", "false")) return clean
            return clean.copy(
                kind = checkNotNull(kind),
                texts = mapOf(checkNotNull(kind) to saved[3]),
                blackAndWhite = color.toBooleanStrictOrNull(),
            )
        }

        const val MAX_INPUT_LENGTH = 12
        private const val SAVE_VERSION = "adjustments-v2"
    }
}

/** Exposure uses stops with up to two decimal places; other kinds use exact integers. */
internal fun parseAdjustmentAmount(kind: PhotoFilterKind, input: String): Int? {
    if (input.length > PhotoAdjustmentDraft.MAX_INPUT_LENGTH) return null
    val text =
        input
            .trim()
            .map {
                when {
                    it == '−' -> '-'
                    it == '٫' -> '.'
                    it.digitToIntOrNull() != null -> '0' + checkNotNull(it.digitToIntOrNull())
                    else -> it
                }
            }
            .joinToString("")
    val amount =
        if (kind == PhotoFilterKind.EXPOSURE) {
            if (!Regex("[+-]?[0-9]+(?:\\.[0-9]{1,2})?").matches(text)) return null
            val negative = text.startsWith('-')
            val parts = text.removePrefix("-").removePrefix("+").split('.')
            val whole = parts[0].toLongOrNull() ?: return null
            if (whole > 2) return null
            val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.toInt() ?: 0
            ((whole * 100 + fraction) * if (negative) -1 else 1).toInt()
        } else {
            if (!Regex("[+-]?[0-9]+").matches(text)) return null
            text.toIntOrNull() ?: return null
        }
    return amount.takeIf { it in kind.sliderRange }
}

internal fun adjustmentInputText(kind: PhotoFilterKind, amount: Int): String =
    if (kind == PhotoFilterKind.EXPOSURE) {
        val magnitude = kotlin.math.abs(amount)
        "${if (amount < 0) "-" else ""}${magnitude / 100}.${(magnitude % 100).toString().padStart(2, '0')}"
    } else amount.toString()
