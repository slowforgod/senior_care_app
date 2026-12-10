package carefull.data.sql

/**
 * Schema v5 (cloud-history, 2026-12-06): `cloud_state`, the device's pending cloud work and its account binding. Rows
 * hold no health content:
 * - `turn_delete` / <turn id>, or `*:<epoch ms>` for "every turn up to that device time" (`*` alone, from builds before
 *   round 2: every turn): a Q&A delete the server has not confirmed yet (written in the same transaction as the local
 *   delete)
 * - `conditions` / <change counter>: the registered conditions changed and are not on the server yet
 * - `owner` / <account ref>: the account (GET /v1/me `account_ref`) this store syncs with; set at login or first sync,
 *   cleared only by an erase (withdrawal, or erasing another account's records before a new login)
 * - `restore` / `pending`: set with the owner; the server's records have not been merged in yet, so nothing of this
 *   store may be sent until they are (CloudSync)
 * - `erase` / `pending` (review F9): a device erase started and has not finished; set alone (every other row dropped,
 *   with the outbox, in the same transaction) before the first erase step, cleared after the last one. While it is set
 *   nothing is sent and no account is bound until the erase is finished.
 */
internal object SqlCloudCodec {
    const val TURN_DELETE = "turn_delete"
    const val CONDITIONS = "conditions"
    const val OWNER = "owner"
    const val RESTORE = "restore"
    const val ERASE = "erase"
    const val PENDING = "pending"
    const val ALL_TURNS = "*"

    val EXPECTED_COLUMNS_V5: Map<String, List<String>> = mapOf("cloud_state" to listOf("kind", "item"))
    val CREATE_V5 = listOf("CREATE TABLE cloud_state(kind TEXT NOT NULL, item TEXT NOT NULL, PRIMARY KEY(kind, item))")

    fun items(session: SqlSession, kind: String): List<String> =
        session.query("SELECT item FROM cloud_state WHERE kind = ? ORDER BY item", listOf(kind)) { c -> buildList { while (c.next()) add(c.text("item")) } }

    /** A turn deleted after a pending delete-all was asked after its time, so the delete-all does not cover it. */
    fun queueTurnDelete(session: SqlSession, turnId: String) {
        session.execute("INSERT OR IGNORE INTO cloud_state(kind, item) VALUES (?, ?)", listOf(TURN_DELETE, turnId))
    }

    /** Every turn up to [atMs] (device clock): replaces the queued single deletes, which it covers. */
    fun queueDeleteAllTurns(session: SqlSession, atMs: Long) {
        session.execute("DELETE FROM cloud_state WHERE kind = ?", listOf(TURN_DELETE))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(TURN_DELETE, "$ALL_TURNS:$atMs"))
    }

    /** Replaces the conditions marker with the next counter value (a push in flight clears only the value it read). */
    fun markConditionsDirty(session: SqlSession) {
        val next = (items(session, CONDITIONS).mapNotNull { it.toLongOrNull() }.maxOrNull() ?: 0L) + 1
        session.execute("DELETE FROM cloud_state WHERE kind = ?", listOf(CONDITIONS))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(CONDITIONS, next.toString()))
    }

    fun clear(session: SqlSession, kind: String, item: String) {
        session.execute("DELETE FROM cloud_state WHERE kind = ? AND item = ?", listOf(kind, item))
    }

    /** Binds the store to [ref] and marks the server restore as pending, in one transaction. */
    fun bindOwner(session: SqlSession, ref: String) {
        session.execute("DELETE FROM cloud_state WHERE kind IN (?, ?)", listOf(OWNER, RESTORE))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(OWNER, ref))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(RESTORE, PENDING))
    }

    /** Every row but the erase marker. */
    const val FORGET = "DELETE FROM cloud_state WHERE kind <> '$ERASE'"

    /** Drops every row and sets the erase marker (the caller drops the outbox in the same transaction). */
    fun beginErase(session: SqlSession) {
        session.execute("DELETE FROM cloud_state")
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(ERASE, PENDING))
    }
}
