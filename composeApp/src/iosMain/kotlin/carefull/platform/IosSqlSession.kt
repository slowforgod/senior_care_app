@file:OptIn(ExperimentalForeignApi::class)

package carefull.platform

import carefull.data.sql.SqlCursor
import carefull.data.sql.SqlSession
import carefull.data.sql.SqlValueKind
import carefull.sqlcipher.SQLITE_DONE
import carefull.sqlcipher.SQLITE_INTEGER
import carefull.sqlcipher.SQLITE_NULL
import carefull.sqlcipher.SQLITE_OK
import carefull.sqlcipher.SQLITE_OPEN_CREATE
import carefull.sqlcipher.SQLITE_OPEN_FULLMUTEX
import carefull.sqlcipher.SQLITE_OPEN_READWRITE
import carefull.sqlcipher.SQLITE_ROW
import carefull.sqlcipher.SQLITE_TEXT
import carefull.sqlcipher.sqlite3_bind_int64
import carefull.sqlcipher.sqlite3_bind_null
import carefull.sqlcipher.sqlite3_bind_text
import carefull.sqlcipher.sqlite3_changes
import carefull.sqlcipher.sqlite3_close_v2
import carefull.sqlcipher.sqlite3_column_count
import carefull.sqlcipher.sqlite3_column_int64
import carefull.sqlcipher.sqlite3_column_name
import carefull.sqlcipher.sqlite3_column_text
import carefull.sqlcipher.sqlite3_column_type
import carefull.sqlcipher.sqlite3_finalize
import carefull.sqlcipher.sqlite3_get_autocommit
import carefull.sqlcipher.sqlite3_key
import carefull.sqlcipher.sqlite3_open_v2
import carefull.sqlcipher.sqlite3_prepare_v2
import carefull.sqlcipher.sqlite3_step
import cnames.structs.sqlite3
import cnames.structs.sqlite3_stmt
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

/** SQLite/SQLCipher error. Only the numeric code is kept: messages could echo SQL, paths or payload. */
internal class IosSqlException(val code: Int, val where: String) : Exception("sqlite error $code during $where")

/**
 * [SqlSession] over the SQLCipher C API linked from the pinned official XCFramework (never the system SQLite).
 * Opaque `sqlite3`/`sqlite3_stmt` come from `cnames.structs`. The raw key is handed to `sqlite3_key` before any other
 * statement; the caller zeroes its copy.
 */
internal class IosSqlSession private constructor(private var db: CPointer<sqlite3>?) : SqlSession {
    private fun handle(): CPointer<sqlite3> = db ?: throw IosSqlException(-1, "closed")

    override fun execute(sql: String, args: List<Any?>): Int {
        val statement = prepare(sql, args)
        try {
            var rc = sqlite3_step(statement)
            while (rc == SQLITE_ROW) rc = sqlite3_step(statement) // statements that return rows (PRAGMA) are drained
            if (rc != SQLITE_DONE) throw IosSqlException(rc, "execute")
            return sqlite3_changes(handle())
        } finally {
            sqlite3_finalize(statement)
        }
    }

    override fun <T> query(sql: String, args: List<Any?>, read: (SqlCursor) -> T): T {
        val statement = prepare(sql, args)
        try {
            return read(IosCursor(statement))
        } finally {
            sqlite3_finalize(statement)
        }
    }

    override fun begin() {
        execute("BEGIN IMMEDIATE")
    }

    override fun commit() {
        execute("COMMIT")
    }

    override fun rollback() {
        execute("ROLLBACK")
    }

    override fun close() {
        val h = db ?: return
        db = null
        // An unfinished transaction would be rolled back by close; do it explicitly first so the journal is gone.
        if (sqlite3_get_autocommit(h) == 0) runCatching { memScoped { stepOnce(h, "ROLLBACK") } }
        sqlite3_close_v2(h)
    }

    private fun stepOnce(h: CPointer<sqlite3>, sql: String) = memScoped {
        val out = alloc<CPointerVar<sqlite3_stmt>>()
        if (sqlite3_prepare_v2(h, sql, -1, out.ptr, null) == SQLITE_OK) {
            sqlite3_step(out.value)
            sqlite3_finalize(out.value)
        }
    }

    private fun prepare(sql: String, args: List<Any?>): CPointer<sqlite3_stmt> = memScoped {
        val out = alloc<CPointerVar<sqlite3_stmt>>()
        val rc = sqlite3_prepare_v2(handle(), sql, -1, out.ptr, null)
        val statement = out.value
        if (rc != SQLITE_OK || statement == null) {
            sqlite3_finalize(statement)
            throw IosSqlException(rc, "prepare")
        }
        try {
            args.forEachIndexed { i, v ->
                val bound = when (v) {
                    null -> sqlite3_bind_null(statement, i + 1)
                    is String -> sqlite3_bind_text(statement, i + 1, v, -1, TRANSIENT) // SQLite copies the text
                    is Long -> sqlite3_bind_int64(statement, i + 1, v)
                    is Int -> sqlite3_bind_int64(statement, i + 1, v.toLong())
                    else -> throw IllegalArgumentException("unsupported bound value")
                }
                if (bound != SQLITE_OK) throw IosSqlException(bound, "bind")
            }
        } catch (e: Throwable) {
            sqlite3_finalize(statement)
            throw e
        }
        statement
    }

    private class IosCursor(private val statement: CPointer<sqlite3_stmt>) : SqlCursor {
        private val names: Map<String, Int> = (0 until sqlite3_column_count(statement)).associate { sqlite3_column_name(statement, it)!!.toKString() to it }
        private var started = false

        private fun index(column: String) = names[column] ?: throw IosSqlException(-2, "column")

        override fun next(): Boolean {
            val rc = sqlite3_step(statement)
            started = true
            return when (rc) {
                SQLITE_ROW -> true
                SQLITE_DONE -> false
                else -> throw IosSqlException(rc, "step")
            }
        }

        override fun kind(column: String): SqlValueKind = when (sqlite3_column_type(statement, index(column))) {
            SQLITE_NULL -> SqlValueKind.Null
            SQLITE_INTEGER -> SqlValueKind.Integer
            SQLITE_TEXT -> SqlValueKind.Text
            else -> SqlValueKind.Other
        }

        override fun text(column: String): String =
            sqlite3_column_text(statement, index(column))?.reinterpret<ByteVar>()?.toKString() ?: ""

        override fun integer(column: String): Long = sqlite3_column_int64(statement, index(column))
    }

    companion object {
        private val TRANSIENT: CPointer<CFunction<(COpaquePointer?) -> Unit>>? = (-1L).toCPointer()

        /**
         * Opens [path] and applies [key] before anything else touches the file. [create] is only true for a positively
         * fresh location; an existing file is never opened with CREATE.
         */
        fun open(path: String, key: ByteArray, create: Boolean): IosSqlSession = memScoped {
            val out = alloc<CPointerVar<sqlite3>>()
            val flags = SQLITE_OPEN_READWRITE or SQLITE_OPEN_FULLMUTEX or (if (create) SQLITE_OPEN_CREATE else 0)
            val rc = sqlite3_open_v2(path, out.ptr, flags, null)
            val h = out.value
            if (rc != SQLITE_OK || h == null) {
                if (h != null) sqlite3_close_v2(h)
                throw IosSqlException(rc, "open")
            }
            val keyed = key.usePinned { sqlite3_key(h, it.addressOf(0), key.size) }
            if (keyed != SQLITE_OK) {
                sqlite3_close_v2(h)
                throw IosSqlException(keyed, "key")
            }
            IosSqlSession(h)
        }
    }
}
