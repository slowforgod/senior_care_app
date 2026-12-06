package carefull.data.sql

/**
 * Schema v5 (cloud-history, 2026-12-06): `cloud_state`, the device's pending cloud work and its account binding. Rows
 * hold no health content:
 * - `turn_delete` / <turn id> or `*`: a Q&A delete the server has not confirmed yet (written in the same transaction as
 *   the local delete)
 * - `conditions` / <change counter>: the registered conditions changed and are not on the server yet
 * - `owner` / <account ref>: the account (GET /v1/me `account_ref`) this store syncs with; set once, cleared only by
 *   withdrawal
 */
internal object SqlCloudCodec {
    const val TURN_DELETE = "turn_delete"
    const val CONDITIONS = "conditions"
    const val OWNER = "owner"
    const val ALL_TURNS = "*"

    val EXPECTED_COLUMNS_V5: Map<String, List<String>> = mapOf("cloud_state" to listOf("kind", "item"))
    val CREATE_V5 = listOf("CREATE TABLE cloud_state(kind TEXT NOT NULL, item TEXT NOT NULL, PRIMARY KEY(kind, item))")

    fun items(session: SqlSession, kind: String): List<String> =
        session.query("SELECT item FROM cloud_state WHERE kind = ? ORDER BY item", listOf(kind)) { c -> buildList { while (c.next()) add(c.text("item")) } }

    fun queueTurnDelete(session: SqlSession, turnId: String) {
        if (items(session, TURN_DELETE).contains(ALL_TURNS)) return // a pending delete-all covers it
        session.execute("INSERT OR IGNORE INTO cloud_state(kind, item) VALUES (?, ?)", listOf(TURN_DELETE, turnId))
    }

    fun queueDeleteAllTurns(session: SqlSession) {
        session.execute("DELETE FROM cloud_state WHERE kind = ?", listOf(TURN_DELETE))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(TURN_DELETE, ALL_TURNS))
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

    fun bindOwner(session: SqlSession, ref: String) {
        session.execute("DELETE FROM cloud_state WHERE kind = ?", listOf(OWNER))
        session.execute("INSERT INTO cloud_state(kind, item) VALUES (?, ?)", listOf(OWNER, ref))
    }

    const val WIPE = "DELETE FROM cloud_state"
}
