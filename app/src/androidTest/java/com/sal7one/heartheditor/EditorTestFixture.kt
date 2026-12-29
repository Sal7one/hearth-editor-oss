package com.sal7one.heartheditor

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Each fixture owns its files, database and preference names; it never resets the installed app.
 */
internal class EditorTestFixture : AutoCloseable {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "editor-test-${UUID.randomUUID()}-"
    val directory = File(base.cacheDir, prefix).apply { check(mkdirs()) }
    private val databases = CopyOnWriteArrayList<SQLiteDatabase>()
    private val preferences = ConcurrentHashMap.newKeySet<String>()
    private var models = ViewModelStore()
    var resolver: ContentResolver? = null
    var databaseOpenFailure: RuntimeException? = null
    val databaseOpenAttempts = java.util.concurrent.atomic.AtomicInteger()
    val application =
        object : Application() {
            init {
                attachBaseContext(base)
            }

            override fun getApplicationContext(): Context = this

            override fun getFilesDir(): File = File(directory, "files").apply { mkdirs() }

            override fun getCacheDir(): File = File(directory, "cache").apply { mkdirs() }

            override fun getDatabasePath(name: String): File =
                File(directory, "databases/$name").apply {
                    parentFile!!.mkdirs()
                }

            override fun openOrCreateDatabase(
                name: String,
                mode: Int,
                factory: SQLiteDatabase.CursorFactory?,
            ): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)

            override fun openOrCreateDatabase(
                name: String,
                mode: Int,
                factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?,
            ): SQLiteDatabase {
                databaseOpenAttempts.incrementAndGet()
                databaseOpenFailure?.let { throw it }
                return SQLiteDatabase.openDatabase(
                        getDatabasePath(name).path,
                        factory,
                        SQLiteDatabase.CREATE_IF_NECESSARY,
                        errorHandler,
                    )
                    .also(databases::add)
            }

            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val isolated = prefix + name
                preferences += isolated
                return base.getSharedPreferences(isolated, mode)
            }

            override fun getContentResolver(): ContentResolver = resolver ?: base.contentResolver
        }

    /** Must run on main, as the production Activity does. */
    fun createModel(saved: SavedStateHandle = SavedStateHandle()): EditorViewModel =
        EditorViewModel(application, saved).also { models.put(UUID.randomUUID().toString(), it) }

    fun clearModels() {
        onEditorMain {
            models.clear()
            models = ViewModelStore()
        }
        awaitEditor { databases.none { it.isOpen } }
    }

    override fun close() {
        clearModels()
        preferences.forEach(base::deleteSharedPreferences)
        check(directory.deleteRecursively()) { "Cannot remove isolated editor test fixture" }
    }
}

internal fun <T> onEditorMain(block: () -> T): T {
    var outcome: Result<T>? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { outcome = runCatching(block) }
    return checkNotNull(outcome).getOrThrow()
}

internal fun awaitEditor(condition: () -> Boolean) = runBlocking {
    withTimeout(10_000) { while (!condition()) delay(10) }
}

internal inline fun <reified T : Throwable> expectEditorFailure(block: () -> Unit): T {
    try {
        block()
    } catch (error: Throwable) {
        if (error is T) return error
        throw AssertionError(
            "Expected ${T::class.java.simpleName}, got ${error::class.java.simpleName}",
            error,
        )
    }
    throw AssertionError("Expected ${T::class.java.simpleName}")
}
