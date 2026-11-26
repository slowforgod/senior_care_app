package carefull.data.sql

import carefull.platform.PersistenceFailure

/** A store opened through the fixture (not the production opener) so tests can wrap the session and read PRAGMAs. */
class SqlFixture internal constructor(val store: SqlCareStore, internal val session: SqlSession, private val closer: () -> Unit) {
    fun close() = closer()
}

sealed interface ProductionResult {
    class Ready(val store: SqlCareStore, val cipherVersion: String, private val closer: () -> Unit) : ProductionResult {
        fun close() = closer()
    }

    class Failed(val failure: PersistenceFailure) : ProductionResult
}

/**
 * One isolated store location + key per instance. Each platform implements the raw pieces (keyed open, files, key
 * handling, the production opener); the shared suite never touches platform APIs. Fixtures never use production
 * test-only APIs: the open order is re-created here from the same internal [SqlStoreBootstrap].
 */
abstract class SqlNativeEnv {
    /** File name of the main database inside the store directory (sidecars are this name plus a suffix). */
    abstract val databaseName: String
    internal abstract fun openKeyedSession(create: Boolean): SqlSession
    abstract fun openProduction(hooks: SqlStoreHooks = SqlStoreHooks.None): ProductionResult

    /** Store-directory files by name (database and every sidecar that exists), with raw bytes. */
    abstract fun artifacts(): Map<String, ByteArray>

    /** Raw bytes of key envelopes/records kept by the platform for this env (empty where the OS keeps them). */
    abstract fun keyArtifacts(): Map<String, ByteArray>

    fun databaseBytes(): ByteArray? = artifacts()[databaseName]

    /** Replaces/creates the main DB file with raw bytes; the platform key is created first so only the file is odd. */
    abstract fun writeDbFile(bytes: ByteArray)
    abstract fun writeSidecar(suffix: String, bytes: ByteArray)

    /** Makes the database key unavailable without touching the database. */
    abstract fun removeKey()

    /** Replaces the stored key with a different valid secret (the database is still keyed with the old one). */
    abstract fun replaceKeyWithOtherSecret()

    /** The raw database secret for "key never appears in a file" scans (null when the key is already gone). */
    abstract fun secretForScan(): ByteArray?
    abstract fun cleanUp()

    internal fun openFixture(hooks: SqlStoreHooks = SqlStoreHooks.None, wrap: (SqlSession) -> SqlSession = { it }): SqlFixture {
        val existing = artifacts().isNotEmpty()
        val raw = openKeyedSession(create = !existing)
        val session = wrap(raw)
        val opened = try {
            SqlStoreBootstrap.open(session, existing, hooks)
        } catch (e: Throwable) {
            runCatching { raw.close() }
            throw e
        }
        return SqlFixture(opened.store, session) { raw.close() }
    }

    /** Plain statements on a correctly keyed raw connection, bypassing bootstrap/validation (corruption fixtures). */
    internal fun tamper(vararg statements: String) {
        val s = openKeyedSession(create = false)
        try {
            statements.forEach { sql -> s.query(sql) { c -> while (c.next()) Unit } }
        } finally {
            s.close()
        }
    }
}

/** Wraps a real session to script COMMIT/ROLLBACK failures and to record every statement. */
internal class FaultSession(private val delegate: SqlSession) : SqlSession {
    enum class CommitFault { None, FailBeforeCommit, FailAfterCommit }

    var commitFault = CommitFault.None
    var failRollback = false
    val statements = mutableListOf<String>()

    override fun execute(sql: String, args: List<Any?>): Int {
        statements += sql
        return delegate.execute(sql, args)
    }

    override fun <T> query(sql: String, args: List<Any?>, read: (SqlCursor) -> T): T = delegate.query(sql, args, read)
    override fun begin() = delegate.begin()

    override fun commit() {
        when (commitFault) {
            CommitFault.None -> delegate.commit()
            CommitFault.FailBeforeCommit -> {
                // the failing connection's transaction is gone (nothing was committed), but the caller is only told "error"
                delegate.rollback()
                throw IllegalStateException("scripted commit failure (nothing committed)")
            }
            CommitFault.FailAfterCommit -> {
                delegate.commit()
                throw IllegalStateException("scripted commit failure (after the commit happened)")
            }
        }
    }

    override fun rollback() {
        if (failRollback) throw IllegalStateException("scripted rollback failure")
        delegate.rollback()
    }

    override fun close() = delegate.close()
}
