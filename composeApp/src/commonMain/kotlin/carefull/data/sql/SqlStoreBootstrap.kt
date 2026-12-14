package carefull.data.sql

import carefull.core.time.SystemAppClock
import carefull.data.APP_ZONE
import carefull.data.engine.CareState
import carefull.data.todayIn
import kotlinx.datetime.LocalDate
import carefull.platform.PersistenceFailure

class OpenedSqlStore internal constructor(val store: SqlCareStore, val cipherVersion: String)

/**
 * Shared open sequence once a native driver has opened the *keyed* handle (Architecture §5):
 * cipher version -> real encrypted page read -> (existing: [exact v1 -> add Q&A tables] + version witnesses + exact schema +
 * full strict load) or
 * (fresh: one schema transaction) -> security PRAGMAs with read-back. Nothing here creates, converts or repairs an
 * existing store that fails a check; the caller closes the handle on any thrown [SqlStoreException].
 */
internal object SqlStoreBootstrap {
    private class Pragma(val name: String, val value: String, val expected: String)

    // journal_mode=DELETE: crash-safe rollback journal without lingering WAL history; temp_store=MEMORY is about SQL
    // sort/temp tables, not the journal; secure_delete overwrites deleted content in the database file.
    private val SECURITY_PRAGMAS = listOf(
        Pragma("journal_mode", "DELETE", "delete"),
        Pragma("locking_mode", "NORMAL", "normal"),
        Pragma("synchronous", "EXTRA", "3"),
        Pragma("temp_store", "MEMORY", "2"),
        Pragma("secure_delete", "ON", "1"),
    )

    fun open(
        session: SqlSession,
        existingDatabase: Boolean,
        hooks: SqlStoreHooks,
        today: () -> LocalDate = todayIn(SystemAppClock(), APP_ZONE),
    ): OpenedSqlStore {
        val cipherVersion = try {
            session.query("PRAGMA cipher_version") { c -> if (c.next() && c.kind("cipher_version") == SqlValueKind.Text) c.text("cipher_version") else "" }
        } catch (e: Exception) {
            throw SqlStoreException(PersistenceFailure.CipherUnavailable, "cipher_version", e)
        }
        if (cipherVersion.isBlank()) throw SqlStoreException(PersistenceFailure.CipherUnavailable, "cipher_version_blank")
        // `sqlite3_key`/setKey success proves nothing: a wrong key only fails on a real page read.
        val objects = try {
            session.query("SELECT count(*) AS n FROM sqlite_master") { c -> if (c.next()) c.integer("n") else -1L }
        } catch (e: Exception) {
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "encrypted_read", e)
        }
        val state: CareState
        if (existingDatabase) {
            if (SqlStateCodec.userVersion(session) == 1L) SqlStateCodec.migrateV1ToV2(session, hooks.beforeCommit)
            if (SqlStateCodec.userVersion(session) == 2L) SqlStateCodec.migrateV2ToV3(session, hooks.beforeCommit)
            if (SqlStateCodec.userVersion(session) == 3L) SqlStateCodec.migrateV3ToV4(session, hooks.beforeCommit)
            if (SqlStateCodec.userVersion(session) == 4L) SqlStateCodec.migrateV4ToV5(session, hooks.beforeCommit)
            if (SqlStateCodec.userVersion(session) == 5L) SqlStateCodec.migrateV5ToV6(session, hooks.beforeCommit)
            if (SqlStateCodec.userVersion(session) == 6L) SqlStateCodec.migrateV6ToV7(session, hooks.beforeCommit)
            SqlStateCodec.verifyExistingSchema(session)
            state = SqlStateCodec.load(session)
            applySecurityPragmas(session)
            retireConditions(session, hooks.beforeCommit)
        } else {
            if (objects != 0L) throw SqlStoreException(PersistenceFailure.UnsupportedSchema, "fresh_not_empty")
            applySecurityPragmas(session)
            SqlStateCodec.createSchema(session, hooks.beforeCommit)
            state = CareState.Empty
        }
        return OpenedSqlStore(SqlCareStore(session, state, hooks, today), cipherVersion)
    }

    /**
     * "내 질환" was removed (현 2026-12-14): a store written by an older build loses its registered conditions here, once,
     * after secure_delete is on (so the freed pages are overwritten). Nothing is written when there is nothing to remove.
     * A failure leaves the store usable (nothing reads those rows) and the next open tries again.
     */
    fun retireConditions(session: SqlSession, beforeCommit: () -> Unit = {}) {
        try {
            if (SqlQaCodec.retiredConditionRows(session) == 0L) return
            session.begin()
            try {
                SqlQaCodec.RETIRE_CONDITIONS.forEach { session.execute(it) }
                beforeCommit()
                session.commit()
            } catch (e: Throwable) {
                runCatching { session.rollback() }
                throw e
            }
        } catch (_: Exception) {
            // retried at the next open
        }
    }

    /** Sets each PRAGMA and reads it back; a missing or different result fails the open. */
    fun applySecurityPragmas(session: SqlSession) {
        for (p in SECURITY_PRAGMAS) {
            try {
                session.query("PRAGMA ${p.name} = ${p.value}") { c -> while (c.next()) Unit }
            } catch (e: Exception) {
                throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "pragma_set_${p.name}", e)
            }
            val actual = try {
                session.query("PRAGMA ${p.name}") { c -> if (c.next()) c.text(p.name).lowercase() else null }
            } catch (e: Exception) {
                throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "pragma_read_${p.name}", e)
            }
            if (actual != p.expected) throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "pragma_${p.name}")
        }
    }
}
