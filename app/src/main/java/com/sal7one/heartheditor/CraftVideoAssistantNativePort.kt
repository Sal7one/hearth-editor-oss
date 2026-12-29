package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.craft.CraftCommand
import dev.hearth.craft.CraftEdit
import dev.hearth.craft.CraftEngine

/** In-process FilmCraft port. The coordinator's gate must also protect all ordinary editor actions. */
internal class CraftVideoAssistantNativePort(
    private val engine: CraftEngine,
    override val identity: CraftVideoAssistantIdentity,
    private val active: () -> Boolean,
) : CraftVideoAssistantPort<Bitmap> {
    init { require(!engine.photo) }
    override fun isCurrent(): Boolean = active()
    override suspend fun inspect(): String = engine.inspect()
    override suspend fun commands(): List<CraftCommand> = engine.commands()
    override suspend fun frame(time: Long): Bitmap = engine.frame(time, 720)
    override suspend fun preview(edits: List<CraftProposedEdit>, revision: ULong, time: Long): Bitmap =
        engine.preview(edits.map { CraftEdit(it.commandId, it.parameters) }, revision, time, 720)
    override suspend fun apply(edits: List<CraftProposedEdit>, revision: ULong): String =
        engine.apply(edits.map { CraftEdit(it.commandId, it.parameters) }, revision)
}
