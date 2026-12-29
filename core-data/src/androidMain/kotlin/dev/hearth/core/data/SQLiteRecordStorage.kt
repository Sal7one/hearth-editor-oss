package dev.hearth.core.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper

internal class SQLiteRecordStorage(context: Context, name: String) : RecordStorage {
    private val helper =
        object : SQLiteOpenHelper(context, name, null, AndroidHearthStore.SCHEMA_VERSION) {
            override fun onConfigure(db: SQLiteDatabase) {
                // There are no long-running media operations in database transactions.
                db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            }

            override fun onOpen(db: SQLiteDatabase) {
                // Keep legacy rows and user_version readable by previously installed APKs.
                if (!db.isReadOnly)
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS $CRAFT_RECIPES (collection TEXT NOT NULL CHECK(collection = '$CRAFT_RECIPES'), " +
                            "id TEXT NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(collection,id))"
                    )
            }

            override fun onCreate(db: SQLiteDatabase) {
                createCurrentTable(db, "records")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                check(oldVersion == 1 && newVersion == 2) {
                    "Unsupported library schema migration $oldVersion to $newVersion"
                }
                // v1 supported only the project index and preferences. Rebuild its CHECK constraint
                // to add independent job/preset/template/workflow/proposal collections without data
                // loss.
                // SQLiteOpenHelper wraps onUpgrade and the user_version change in one transaction.
                createCurrentTable(db, "records_v2")
                db.execSQL(
                    "INSERT INTO records_v2(collection,id,payload) SELECT collection,id,payload FROM records"
                )
                db.execSQL("DROP TABLE records")
                db.execSQL("ALTER TABLE records_v2 RENAME TO records")
            }

            override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                throw SQLiteException(
                    "Library database version $oldVersion is newer than supported version $newVersion"
                )
            }
        }

    private fun createCurrentTable(db: SQLiteDatabase, name: String) {
        val permitted = (collections - CRAFT_RECIPES).joinToString(",") { "'$it'" }
        db.execSQL(
            "CREATE TABLE $name (collection TEXT NOT NULL CHECK(collection IN ($permitted)), " +
                "id TEXT NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(collection,id))"
        )
    }

    override fun readAll(): List<StoredRecord> {
        val db = helper.writableDatabase
        return read(db, "records") + read(db, CRAFT_RECIPES)
    }

    private fun read(db: SQLiteDatabase, table: String): List<StoredRecord> =
        db.query(
                table,
                arrayOf("collection", "id", "payload"),
                null,
                null,
                null,
                null,
                "collection,id",
            )
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(
                        StoredRecord(cursor.getString(0), cursor.getString(1), cursor.getString(2))
                    )
                }
            }

    override fun apply(mutations: List<StorageMutation>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (mutation in mutations) when (mutation) {
                is StorageMutation.Put -> {
                    val record = mutation.record
                    val previous = payload(db, record.collection, record.id)
                    if (
                        mutation.requireAbsent && previous != null ||
                            mutation.expectedPayload != null && previous != mutation.expectedPayload
                    ) {
                        fail(DataErrorCode.CONFLICT, "Record changed before commit")
                    }
                    val values =
                        ContentValues().apply {
                            put("collection", record.collection)
                            put("id", record.id)
                            put("payload", record.payload)
                        }
                    if (
                        db.insertWithOnConflict(
                            table(record.collection),
                            null,
                            values,
                            SQLiteDatabase.CONFLICT_REPLACE,
                        ) == -1L
                    ) {
                        throw SQLiteException("Cannot persist record")
                    }
                }
                is StorageMutation.Delete -> {
                    if (
                        mutation.expectedPayload != null &&
                            payload(db, mutation.collection, mutation.id) !=
                                mutation.expectedPayload
                    ) {
                        fail(DataErrorCode.CONFLICT, "Record changed before deletion")
                    }
                    db.delete(
                        table(mutation.collection),
                        "collection=? AND id=?",
                        arrayOf(mutation.collection, mutation.id),
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun payload(db: SQLiteDatabase, collection: String, id: String): String? =
        db.query(
                table(collection),
                arrayOf("payload"),
                "collection=? AND id=?",
                arrayOf(collection, id),
                null,
                null,
                null,
            )
            .use { if (it.moveToFirst()) it.getString(0) else null }

    private fun table(collection: String) =
        if (collection == CRAFT_RECIPES) CRAFT_RECIPES else "records"

    override fun close() {
        helper.close()
    }
}
