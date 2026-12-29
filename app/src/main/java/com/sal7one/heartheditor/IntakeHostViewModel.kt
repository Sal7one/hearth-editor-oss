package com.sal7one.heartheditor

import android.content.Context
import androidx.lifecycle.ViewModel

/** Keeps one intake job alive across rotation; process death restores its persisted Jobs state. */
internal class IntakeHostViewModel : ViewModel() {
    private var active: IntakeCoordinator? = null

    fun coordinator(context: Context, editor: EditorViewModel): IntakeCoordinator =
        active
            ?: IntakeCoordinator(
                    context.applicationContext,
                    editor.projectStore,
                    { editor.repositories.value },
                    editor::refresh,
                )
                .also { active = it }

    override fun onCleared() {
        active?.close()
        active = null
    }
}
