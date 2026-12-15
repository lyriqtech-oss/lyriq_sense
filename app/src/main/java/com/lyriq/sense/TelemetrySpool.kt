package com.lyriq.sense

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Private, bounded store for telemetry generated while an enabled stream is disconnected. */
class TelemetrySpool(context: Context) : SQLiteOpenHelper(context, "mqtt-spool.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pending (id INTEGER PRIMARY KEY AUTOINCREMENT, destination TEXT NOT NULL, topic TEXT NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE INDEX pending_destination ON pending(destination, id)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS pending")
        onCreate(db)
    }

    @Synchronized
    fun enqueue(destination: String, topic: String, payload: String): Boolean {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("destination", destination)
            put("topic", topic)
            put("payload", payload)
        }
        if (db.insert("pending", null, values) < 0) return false
        // Bound private storage across destinations to 5000 records.
        db.execSQL("DELETE FROM pending WHERE id IN (SELECT id FROM pending ORDER BY id DESC LIMIT -1 OFFSET 5000)")
        return true
    }

    @Synchronized
    fun peek(destination: String): Triple<Long, String, String>? {
        readableDatabase.rawQuery(
            "SELECT id, topic, payload FROM pending WHERE destination = ? ORDER BY id LIMIT 1",
            arrayOf(destination)
        ).use { cursor ->
            return if (cursor.moveToFirst()) Triple(cursor.getLong(0), cursor.getString(1), cursor.getString(2)) else null
        }
    }

    @Synchronized
    fun remove(id: Long) {
        writableDatabase.delete("pending", "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun count(destination: String): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM pending WHERE destination = ?", arrayOf(destination)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }
}
