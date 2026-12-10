package carefull.data.sql

internal enum class SqlValueKind { Null, Integer, Text, Other }

/** One result row at a time, by column name. Valid only inside the `query` callback. */
internal interface SqlCursor {
    fun next(): Boolean
    fun kind(column: String): SqlValueKind
    fun text(column: String): String
    fun integer(column: String): Long
}

/**
 * The only SQL surface the shared codec/store use. Bound values are `null`, `String`, `Long`; statements are plain
 * text with `?` placeholders, there is no query builder, ORM or JSON column. Both native drivers (Android SQLCipher,
 * iOS SQLCipher C API) implement exactly this.
 */
internal interface SqlSession {
    /** Runs one statement and returns the changed-row count (meaningful for INSERT/UPDATE/DELETE). Throws on any error. */
    fun execute(sql: String, args: List<Any?> = emptyList()): Int

    fun <T> query(sql: String, args: List<Any?> = emptyList(), read: (SqlCursor) -> T): T

    fun begin()
    fun commit()
    fun rollback()
    fun close()
}
