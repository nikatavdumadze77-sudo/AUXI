package com.auxi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.auxi.app.HistoryEntry

interface TransferHistorySink {
    fun record(
        name: String,
        mime: String,
        size: Long,
        direction: String,
        peer: String,
        status: String,
        fileUri: String? = null
    )
}

class HistoryStore(context: Context) : SQLiteOpenHelper(context, "auxi-history.db", null, 2), TransferHistorySink {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE transfers (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL, " +
                "mime TEXT NOT NULL, " +
                "size INTEGER NOT NULL, " +
                "time INTEGER NOT NULL, " +
                "direction TEXT NOT NULL, " +
                "peer TEXT NOT NULL, " +
                "status TEXT NOT NULL, " +
                "uri TEXT" +
                ")"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE transfers ADD COLUMN uri TEXT")
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    override fun record(
        name: String,
        mime: String,
        size: Long,
        direction: String,
        peer: String,
        status: String,
        fileUri: String?
    ) {
        val values = ContentValues().apply {
            put("name", name.take(512))
            put("mime", mime.take(256))
            put("size", size.coerceAtLeast(0))
            put("time", System.currentTimeMillis())
            put("direction", direction)
            put("peer", peer.take(128))
            put("status", status)
            if (!fileUri.isNullOrBlank()) put("uri", fileUri.take(1024)) else putNull("uri")
        }
        writableDatabase.insert("transfers", null, values)
    }

    @Synchronized
    fun recent(limit: Int = 100): List<HistoryEntry> {
        val rows = mutableListOf<HistoryEntry>()
        readableDatabase.query(
            "transfers",
            arrayOf("id", "name", "mime", "size", "time", "direction", "peer", "status", "uri"),
            null,
            null,
            null,
            null,
            "time DESC",
            limit.coerceIn(1, 500).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = if (cursor.isNull(8)) null else cursor.getString(8)
                rows += HistoryEntry(
                    id = cursor.getLong(0),
                    name = cursor.getString(1),
                    mimeType = cursor.getString(2),
                    size = cursor.getLong(3),
                    timeMillis = cursor.getLong(4),
                    direction = cursor.getString(5),
                    peer = cursor.getString(6),
                    status = cursor.getString(7),
                    fileUri = uri
                )
            }
        }
        return rows
    }
}
