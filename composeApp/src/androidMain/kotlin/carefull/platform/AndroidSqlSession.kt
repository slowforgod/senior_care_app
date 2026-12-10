package carefull.platform

import android.database.Cursor
import carefull.data.sql.SqlCursor
import carefull.data.sql.SqlSession
import carefull.data.sql.SqlValueKind
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** [SqlSession] over the SQLCipher-for-Android handle: bound statements, one transaction at a time, nothing else. */
internal class AndroidSqlSession(private val db: SQLiteDatabase) : SqlSession {
    override fun execute(sql: String, args: List<Any?>): Int {
        val statement = db.compileStatement(sql)
        try {
            args.forEachIndexed { i, v ->
                when (v) {
                    null -> statement.bindNull(i + 1)
                    is String -> statement.bindString(i + 1, v)
                    is Long -> statement.bindLong(i + 1, v)
                    is Int -> statement.bindLong(i + 1, v.toLong())
                    else -> throw IllegalArgumentException("unsupported bound value")
                }
            }
            return statement.executeUpdateDelete()
        } finally {
            statement.close()
        }
    }

    override fun <T> query(sql: String, args: List<Any?>, read: (SqlCursor) -> T): T {
        val cursor = db.rawQuery(sql, Array(args.size) { i -> args[i]?.toString() ?: throw IllegalArgumentException("null query argument") })
        try {
            return read(AndroidCursor(cursor))
        } finally {
            cursor.close()
        }
    }

    override fun begin() = db.beginTransaction()

    override fun commit() {
        db.setTransactionSuccessful()
        db.endTransaction()
    }

    override fun rollback() = db.endTransaction() // not marked successful: ROLLBACK

    override fun close() {
        // An unfinished transaction would keep the file locked: end it (not successful = rollback) before closing.
        try {
            while (db.inTransaction()) db.endTransaction()
        } finally {
            db.close()
        }
    }

    private class AndroidCursor(private val c: Cursor) : SqlCursor {
        override fun next() = c.moveToNext()
        override fun kind(column: String) = when (c.getType(c.getColumnIndexOrThrow(column))) {
            Cursor.FIELD_TYPE_NULL -> SqlValueKind.Null
            Cursor.FIELD_TYPE_INTEGER -> SqlValueKind.Integer
            Cursor.FIELD_TYPE_STRING -> SqlValueKind.Text
            else -> SqlValueKind.Other
        }
        override fun text(column: String): String = c.getString(c.getColumnIndexOrThrow(column))
        override fun integer(column: String): Long = c.getLong(c.getColumnIndexOrThrow(column))
    }
}
