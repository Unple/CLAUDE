package com.galaxy.drivesync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 📓 "비교 장부"
 *
 * 이미 드라이브로 보낸 파일을 적어두는 수첩이에요.
 *  - files 표  : 파일 경로 → (크기, 수정시간, 드라이브 파일 번호)
 *  - folders 표: 폴더 경로 → 드라이브 폴더 번호
 *
 * 다음 동기화 때 크기·수정시간이 똑같으면 "이미 보냈네!" 하고 건너뜁니다.
 */
data class FileRecord(val size: Long, val modified: Long, val driveId: String)

class Ledger(ctx: Context) : SQLiteOpenHelper(ctx, "ledger.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE files (k TEXT PRIMARY KEY, size INTEGER, modified INTEGER, drive_id TEXT)")
        db.execSQL("CREATE TABLE folders (k TEXT PRIMARY KEY, drive_id TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldV: Int, newV: Int) {}

    // ----- 파일 -----
    fun getFile(key: String): FileRecord? =
        readableDatabase.rawQuery(
            "SELECT size, modified, drive_id FROM files WHERE k = ?", arrayOf(key)
        ).use { c -> if (c.moveToFirst()) FileRecord(c.getLong(0), c.getLong(1), c.getString(2)) else null }

    fun putFile(key: String, rec: FileRecord) {
        val v = ContentValues().apply {
            put("k", key); put("size", rec.size); put("modified", rec.modified); put("drive_id", rec.driveId)
        }
        writableDatabase.insertWithOnConflict("files", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ----- 폴더 -----
    fun getFolder(key: String): String? =
        readableDatabase.rawQuery("SELECT drive_id FROM folders WHERE k = ?", arrayOf(key))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    fun putFolder(key: String, driveId: String) {
        val v = ContentValues().apply { put("k", key); put("drive_id", driveId) }
        writableDatabase.insertWithOnConflict("folders", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearFolders() = writableDatabase.delete("folders", null, null)

    /** 폴더를 목록에서 뺄 때, 그 폴더 관련 기록만 지우기 */
    fun deleteByPrefix(prefix: String) {
        writableDatabase.delete("files", "k LIKE ?", arrayOf("$prefix%"))
        writableDatabase.delete("folders", "k LIKE ?", arrayOf("$prefix%"))
    }

    /** 전부 지우기 → 다음 동기화 때 처음부터 다시 올림 */
    fun clearAll() {
        writableDatabase.delete("files", null, null)
        writableDatabase.delete("folders", null, null)
    }
}
