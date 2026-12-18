package com.sanka.app.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.sanka.app.data.model.PointInputDto

data class QueuedPoint(val rowId: Long, val point: PointInputDto)

/**
 * Persistent SQLite queue buffering GPS + activity points while offline or in tunnels. They are
 * sent oldest first as soon as the network is back.
 */
class OfflineLocationQueue(context: Context) :
    SQLiteOpenHelper(context, "sanka_offline_queue.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE queued_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                accuracy_m REAL NOT NULL,
                altitude_m REAL NOT NULL,
                speed_mps REAL NOT NULL,
                heading_deg REAL NOT NULL,
                activity_type TEXT NOT NULL,
                activity_confidence TEXT NOT NULL,
                recorded_at TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun enqueue(point: PointInputDto) {
        val cv = ContentValues().apply {
            put("latitude", point.latitude)
            put("longitude", point.longitude)
            put("accuracy_m", point.accuracyM)
            put("altitude_m", point.altitudeM)
            put("speed_mps", point.speedMps)
            put("heading_deg", point.headingDeg)
            put("activity_type", point.activityType)
            put("activity_confidence", point.activityConfidence)
            put("recorded_at", point.recordedAt)
        }
        val id = writableDatabase.insert("queued_points", null, cv)
        // Keep the newest 10,000 points (a day of driving without signal, about 1 MB).
        if (id > MAX_POINTS && id % 200 == 0L) {
            writableDatabase.execSQL("DELETE FROM queued_points WHERE id <= ?", arrayOf(id - MAX_POINTS))
        }
    }

    @Synchronized
    fun peekBatch(limit: Int = 100): List<QueuedPoint> {
        val out = mutableListOf<QueuedPoint>()
        readableDatabase.rawQuery(
            "SELECT id, latitude, longitude, accuracy_m, altitude_m, speed_mps, heading_deg, activity_type, activity_confidence, recorded_at FROM queued_points ORDER BY id ASC LIMIT ?",
            arrayOf(limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    QueuedPoint(
                        rowId = cursor.getLong(0),
                        point = PointInputDto(
                            latitude = cursor.getDouble(1),
                            longitude = cursor.getDouble(2),
                            accuracyM = cursor.getDouble(3),
                            altitudeM = cursor.getDouble(4),
                            speedMps = cursor.getDouble(5),
                            headingDeg = cursor.getDouble(6),
                            activityType = cursor.getString(7),
                            activityConfidence = cursor.getString(8),
                            recordedAt = cursor.getString(9)
                        )
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun deleteUpTo(maxRowId: Long) {
        writableDatabase.delete("queued_points", "id <= ?", arrayOf(maxRowId.toString()))
    }

    companion object {
        const val MAX_POINTS = 10_000L
    }

    @Synchronized
    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM queued_points", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }
}
