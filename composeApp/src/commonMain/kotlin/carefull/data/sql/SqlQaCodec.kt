package carefull.data.sql

import carefull.platform.PersistenceFailure
import carefull.qa.history.CitedChunk
import carefull.qa.history.QaInput
import carefull.qa.history.QaProfile
import carefull.qa.history.QaRetention
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.qa.history.TopicInterest
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Schema v2 Q&A tables (spec §10.8): conversations (`qa_turn` + `qa_segment`, 7-day retention) and the two-part
 * profile that survives conversation deletion (`qa_topic`, `qa_chunk`). Plain typed columns, no JSON. These tables are
 * not part of [carefull.data.engine.CareState] and never reach the sync outbox.
 */
@OptIn(ExperimentalTime::class)
internal object SqlQaCodec {
    val EXPECTED_COLUMNS: Map<String, List<String>> = mapOf(
        "qa_turn" to listOf("turn_id", "created_ms", "question", "input", "outcome", "rules_version", "bundle_sha256"),
        "qa_segment" to listOf("turn_id", "seq", "kind", "text", "chunk_ids", "source_label", "notice_code"),
        "qa_topic" to listOf("topic", "count", "last_ms"),
        "qa_chunk" to listOf("chunk_id", "count", "last_ms"),
    )

    /**
     * Schema v3 (2026-11-30): the user's registered conditions. Retired with "내 질환" (현 2026-12-14): nothing reads or
     * writes it any more and [RETIRE_CONDITIONS] empties it at every open; the table itself stays in the v3–v6 schema
     * shape until the next schema version drops it.
     */
    val EXPECTED_COLUMNS_V3: Map<String, List<String>> = mapOf("qa_condition" to listOf("code", "registered_ms"))

    val CREATE_V3 = listOf("CREATE TABLE qa_condition(code TEXT PRIMARY KEY, registered_ms INTEGER NOT NULL)")

    val CREATE = listOf(
        "CREATE TABLE qa_turn(turn_id TEXT PRIMARY KEY, created_ms INTEGER NOT NULL, question TEXT NOT NULL, input TEXT NOT NULL, " +
            "outcome TEXT NOT NULL, rules_version TEXT NOT NULL, bundle_sha256 TEXT NOT NULL)",
        "CREATE INDEX qa_turn_created ON qa_turn(created_ms)",
        "CREATE TABLE qa_segment(turn_id TEXT NOT NULL, seq INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT, chunk_ids TEXT, " +
            "source_label TEXT, notice_code TEXT, PRIMARY KEY(turn_id, seq))",
        "CREATE TABLE qa_topic(topic TEXT PRIMARY KEY, count INTEGER NOT NULL, last_ms INTEGER NOT NULL)",
        "CREATE TABLE qa_chunk(chunk_id TEXT PRIMARY KEY, count INTEGER NOT NULL, last_ms INTEGER NOT NULL)",
    )

    /** Wipes conversations and profile; part of "delete all data". */
    val WIPE_ALL = listOf(
        "DELETE FROM qa_segment", "DELETE FROM qa_turn", "DELETE FROM qa_topic", "DELETE FROM qa_chunk", "DELETE FROM qa_condition",
    )

    /**
     * Removes what "내 질환" left in a store written by an older build (현 2026-12-14): the registered condition codes
     * and the cloud marker of a conditions push that will never be sent.
     */
    val RETIRE_CONDITIONS = listOf("DELETE FROM qa_condition", "DELETE FROM cloud_state WHERE kind = '${SqlCloudCodec.RETIRED_CONDITIONS}'")

    /** Rows [RETIRE_CONDITIONS] would remove (0 on a store that never had any, so the open writes nothing). */
    fun retiredConditionRows(session: SqlSession): Long =
        session.query(
            "SELECT (SELECT count(*) FROM qa_condition) + (SELECT count(*) FROM cloud_state WHERE kind = '${SqlCloudCodec.RETIRED_CONDITIONS}') AS n",
        ) { c -> if (c.next()) c.integer("n") else 0L }

    private const val SEP = ","

    // ---- writes (run inside the caller's transaction) -------------------------------------------------------

    fun insertTurn(session: SqlSession, turn: QaTurn, retrievedTopics: List<String>) {
        validate(turn)
        val now = turn.createdAt.toEpochMilliseconds()
        check(
            session.execute(
                "INSERT INTO qa_turn(turn_id, created_ms, question, input, outcome, rules_version, bundle_sha256, origin, prompt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(turn.id, now, turn.question, turn.input.wire, turn.outcome, turn.rulesVersion, turn.bundleSha256, turn.origin, turn.prompt),
            ) == 1,
        )
        turn.segments.forEachIndexed { i, s ->
            val args: List<Any?> = when (s) {
                is StoredSegment.Sourced -> listOf("sourced", s.text, s.chunkIds.joinToString(SEP), s.sourceLabel, null)
                is StoredSegment.General -> listOf("general", s.text, null, null, null)
                is StoredSegment.Fixed -> listOf("fixed", null, null, null, s.noticeCode)
            }
            check(
                session.execute(
                    "INSERT INTO qa_segment(turn_id, seq, kind, text, chunk_ids, source_label, notice_code) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    listOf<Any?>(turn.id, i.toLong()) + args,
                ) == 1,
            )
        }
        for (topic in retrievedTopics.filter { it.isNotBlank() }) {
            session.execute(
                "INSERT INTO qa_topic(topic, count, last_ms) VALUES (?, 1, ?) ON CONFLICT(topic) DO UPDATE SET count = count + 1, last_ms = excluded.last_ms",
                listOf(topic, now),
            )
        }
        val cited = turn.segments.filterIsInstance<StoredSegment.Sourced>().flatMap { it.chunkIds }
        for (id in cited) {
            session.execute(
                "INSERT INTO qa_chunk(chunk_id, count, last_ms) VALUES (?, 1, ?) ON CONFLICT(chunk_id) DO UPDATE SET count = count + 1, last_ms = excluded.last_ms",
                listOf(id, now),
            )
        }
        if (cited.isNotEmpty()) {
            session.execute(
                "DELETE FROM qa_chunk WHERE chunk_id NOT IN (SELECT chunk_id FROM qa_chunk ORDER BY count DESC, last_ms DESC, chunk_id LIMIT ?)",
                listOf(QaRetention.MAX_CHUNKS.toLong()),
            )
        }
    }

    fun deleteTurn(session: SqlSession, id: String) {
        session.execute("DELETE FROM qa_segment WHERE turn_id = ?", listOf(id))
        session.execute("DELETE FROM qa_turn WHERE turn_id = ?", listOf(id))
    }

    fun deleteAllTurns(session: SqlSession) {
        session.execute("DELETE FROM qa_segment")
        session.execute("DELETE FROM qa_turn")
    }

    fun purgeBefore(session: SqlSession, cutoff: Instant): Int {
        val ms = cutoff.toEpochMilliseconds()
        session.execute("DELETE FROM qa_segment WHERE turn_id IN (SELECT turn_id FROM qa_turn WHERE created_ms < ?)", listOf(ms))
        return session.execute("DELETE FROM qa_turn WHERE created_ms < ?", listOf(ms))
    }

    // ---- reads ----------------------------------------------------------------------------------------------

    fun turnsSince(session: SqlSession, cutoff: Instant): List<QaTurn> {
        val ms = cutoff.toEpochMilliseconds()
        class Head(
            val id: String, val ms: Long, val q: String, val input: String, val outcome: String, val rules: String, val sha: String,
            val origin: String?, val prompt: String?,
        )
        val heads = session.query(
            "SELECT turn_id, created_ms, question, input, outcome, rules_version, bundle_sha256, origin, prompt FROM qa_turn WHERE created_ms >= ? ORDER BY created_ms DESC, turn_id",
            listOf(ms),
        ) { c ->
            buildList {
                while (c.next()) {
                    fun opt(col: String) = if (c.kind(col) == SqlValueKind.Null) null else c.text(col)
                    add(
                        Head(
                            c.text("turn_id"), c.integer("created_ms"), c.text("question"), c.text("input"), c.text("outcome"),
                            c.text("rules_version"), c.text("bundle_sha256"), opt("origin"), opt("prompt"),
                        ),
                    )
                }
            }
        }
        if (heads.isEmpty()) return emptyList()
        val segments = mutableMapOf<String, MutableList<StoredSegment>>()
        session.query(
            "SELECT s.turn_id, s.seq, s.kind, s.text, s.chunk_ids, s.source_label, s.notice_code FROM qa_segment s " +
                "JOIN qa_turn t ON t.turn_id = s.turn_id WHERE t.created_ms >= ? ORDER BY s.turn_id, s.seq",
            listOf(ms),
        ) { c ->
            while (c.next()) {
                fun opt(col: String) = if (c.kind(col) == SqlValueKind.Null) null else c.text(col)
                val seg = when (val kind = c.text("kind")) {
                    "sourced" -> StoredSegment.Sourced(
                        opt("text") ?: corrupt("sourced_text"),
                        (opt("chunk_ids") ?: "").split(SEP).filter { it.isNotEmpty() },
                        opt("source_label") ?: "",
                    )
                    "general" -> StoredSegment.General(opt("text") ?: corrupt("general_text"))
                    "fixed" -> StoredSegment.Fixed(opt("notice_code") ?: corrupt("notice_code"))
                    else -> corrupt("segment_kind:$kind")
                }
                segments.getOrPut(c.text("turn_id")) { mutableListOf() } += seg
            }
        }
        return heads.map {
            QaTurn(
                it.id, Instant.fromEpochMilliseconds(it.ms), it.q, QaInput.fromWire(it.input), segments[it.id].orEmpty(), it.outcome, it.rules, it.sha,
                it.origin, it.prompt,
            )
        }
    }

    fun profile(session: SqlSession): QaProfile {
        val topics = session.query("SELECT topic, count, last_ms FROM qa_topic ORDER BY count DESC, last_ms DESC, topic") { c ->
            buildList { while (c.next()) add(TopicInterest(c.text("topic"), c.integer("count"), Instant.fromEpochMilliseconds(c.integer("last_ms")))) }
        }
        val chunks = session.query("SELECT chunk_id, count, last_ms FROM qa_chunk ORDER BY count DESC, last_ms DESC, chunk_id") { c ->
            buildList { while (c.next()) add(CitedChunk(c.text("chunk_id"), c.integer("count"), Instant.fromEpochMilliseconds(c.integer("last_ms")))) }
        }
        return QaProfile(topics, chunks)
    }

    fun validate(turn: QaTurn) {
        require(turn.id.isNotBlank()) { "qa turn id" }
        require((turn.origin == null) == (turn.prompt == null)) { "qa turn origin" }
        require(turn.origin == null || carefull.checkin.CheckinSlot.fromOrigin(turn.origin) != null) { "qa turn origin" }
        for (s in turn.segments) if (s is StoredSegment.Sourced) {
            require(s.chunkIds.none { it.isEmpty() || it.contains(SEP) }) { "chunk id" }
        }
    }

    private fun corrupt(what: String): Nothing = throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "qa_$what")
}
