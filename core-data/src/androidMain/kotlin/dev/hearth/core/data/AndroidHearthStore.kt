package dev.hearth.core.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/**
 * Application-owned SQLite store. Open one instance per database and observe its repositories. It
 * indexes documents without reading, moving, migrating, or deleting any project/media file. iOS/JVM
 * use common contracts; this Android adapter is the only persistent runtime provided here.
 */
class AndroidHearthStore private constructor(private val delegate: RepositoryStore) : HearthStore {
    override val repositories: HearthRepositories
        get() = delegate.repositories

    override suspend fun close(): DataResult<Unit> = delegate.close()

    companion object {
        const val SCHEMA_VERSION = 2

        suspend fun open(
            context: Context,
            databaseName: String = "hearth-library.db",
            recoveryTimeEpochMs: Long = System.currentTimeMillis(),
        ): DataResult<AndroidHearthStore> {
            if (
                !databaseName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) ||
                    recoveryTimeEpochMs < 0
            ) {
                return DataResult.Failure(
                    DataError(DataErrorCode.INVALID, "Invalid database name or recovery time")
                )
            }
            var opened: SQLiteRecordStorage? = null
            return try {
                withContext(Dispatchers.IO) {
                    val storage = SQLiteRecordStorage(context.applicationContext, databaseName)
                    opened = storage
                    val delegate = RepositoryStore(storage, storage.readAll(), Dispatchers.IO)
                    when (val recovered = delegate.recoverInterrupted(recoveryTimeEpochMs)) {
                        is DataResult.Success -> DataResult.Success(AndroidHearthStore(delegate))
                        is DataResult.Failure -> {
                            storage.close()
                            recovered
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                // Also covers cancellation while the dispatcher is handing a newly opened store
                // back.
                withContext(NonCancellable + Dispatchers.IO) { runCatching { opened?.close() } }
                throw cancelled
            } catch (error: Exception) {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { opened?.close() } }
                val code =
                    when (error) {
                        is SerializationException,
                        is IllegalArgumentException -> DataErrorCode.CORRUPT
                        is DataException -> error.error.code
                        else -> DataErrorCode.STORAGE
                    }
                DataResult.Failure(DataError(code, error.message ?: "Cannot open library database"))
            }
        }
    }
}
