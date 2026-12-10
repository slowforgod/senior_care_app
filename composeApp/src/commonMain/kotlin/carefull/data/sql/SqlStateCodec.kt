package carefull.data.sql

import carefull.contract.AlarmType
import carefull.contract.MAX_SAFE_INTEGER
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SchemaVersion
import carefull.contract.SyncEvent
import carefull.contract.SyncEventCanonical
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.contract.requireUuid
import carefull.data.engine.CareState
import carefull.data.engine.CommandReceipt
import carefull.data.engine.EventReceipt
import carefull.data.engine.HistoryEntry
import carefull.data.engine.OccurrenceMeta
import carefull.data.engine.RecordCurrent
import carefull.domain.alarm.MAX_ALARM_OFFSET_MINUTES
import carefull.domain.care.MutationReceipt
import carefull.platform.PersistenceFailure
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * v2 (2026-11-27) adds the Q&A tables of [SqlQaCodec]; v3 (2026-11-30) adds `qa_condition`; v4 (2026-12-02) adds the
 * `start_date`/`end_date` payload columns of `medication_period` to record_current, record_history and outbox. Older
 * stores are migrated one step at a time by [SqlStateCodec.migrateV1ToV2], [SqlStateCodec.migrateV2ToV3] and
 * [SqlStateCodec.migrateV3ToV4]. v5 (2026-12-06, cloud-history) adds `cloud_state` ([SqlCloudCodec]), migrated by
 * [SqlStateCodec.migrateV4ToV5]. v6 (2026-12-07, check-in) adds `checkin_setting`, `checkin_day` and the nullable
 * `qa_turn.origin` / `qa_turn.prompt` ([SqlCheckinCodec]), migrated by [SqlStateCodec.migrateV5ToV6]. v7 (2026-12-09,
 * pill envelopes) adds the sync-event v1.1 payload columns `schedule_id`, `envelope_no`, `last_number` to record_current,
 * record_history and outbox, and `outbox.schema_version`; [SqlStateCodec.migrateV6ToV7] also gives the existing schedule
 * its envelope (`약봉투 1`, [carefull.data.engine.EnvelopeMigration]). No medicine name, syrup ml or storage column
 * exists (AC-22).
 */
internal const val SQL_SCHEMA_VERSION = 7

/** One bound statement and the number of rows it must change; a different count is a failed write. */
internal class SqlStatement(val sql: String, val args: List<Any?>, val expectedChanges: Int)

/** The statements of one table. Phases without statements are not written and never reported to checkpoints. */
internal class SqlPhase(val table: String, val statements: List<SqlStatement>)

/**
 * Typed seven-table representation of [CareState] (no JSON blobs, no free text), shared by both native drivers.
 * Schema v2 adds the separate Q&A tables of [SqlQaCodec] next to them.
 * Load is strict (anything unexpected rejects the whole store); persistence is an incremental diff of two immutable
 * states computed *before* BEGIN.
 */
@OptIn(ExperimentalTime::class)
internal object SqlStateCodec {
    val TABLES = listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "tombstone", "store_meta")

    private val PAYLOAD_COLUMNS = listOf(
        "kind", "meal_slot", "local_time", "time_zone", "alarm_type", "offset_minutes", "scheduled_at", "system_status", "user_result",
    )
    private val CURRENT_COLUMNS = listOf("record_id", "revision") + PAYLOAD_COLUMNS +
        listOf("logical_key", "meta_alarm_key", "meta_meal_date", "meta_zone", "updated_at")
    private val HISTORY_COLUMNS = listOf("id", "record_id", "revision") + PAYLOAD_COLUMNS + listOf("actor", "at")
    private val OUTBOX_COLUMNS = listOf("seq", "event_id", "record_id", "revision", "operation", "occurred_at") + PAYLOAD_COLUMNS

    /** v4: appended by ALTER TABLE (also on a fresh store, so both paths have the same column order). */
    private val DATE_COLUMNS = listOf("start_date", "end_date")
    private val PAYLOAD_TABLES = listOf("record_current", "record_history", "outbox")
    private val ALTER_V4 = PAYLOAD_TABLES.flatMap { t -> DATE_COLUMNS.map { c -> "ALTER TABLE $t ADD COLUMN $c TEXT" } }

    /** v7: the envelope fields of sync-event v1.1, appended the same way (and the version of each unsent event). */
    private val ENVELOPE_COLUMNS = listOf("schedule_id", "envelope_no", "last_number")
    private val ALTER_V7 = PAYLOAD_TABLES.flatMap { t ->
        listOf("ALTER TABLE $t ADD COLUMN schedule_id TEXT", "ALTER TABLE $t ADD COLUMN envelope_no INTEGER", "ALTER TABLE $t ADD COLUMN last_number INTEGER")
    } + "ALTER TABLE outbox ADD COLUMN schema_version TEXT NOT NULL DEFAULT '1.0'"

    private val CARE_COLUMNS: Map<String, List<String>> = mapOf(
        "record_current" to CURRENT_COLUMNS,
        "record_history" to HISTORY_COLUMNS,
        "event_receipt" to listOf("event_id", "fingerprint", "record_id", "revision"),
        "command_receipt" to listOf("operation_id", "fingerprint", "generation_after", "changed_ids"),
        "outbox" to OUTBOX_COLUMNS,
        "tombstone" to listOf("record_id", "last_revision"),
        "store_meta" to listOf("id", "generation", "schema_version"),
    )

    private fun expectedColumns(version: Int): Map<String, List<String>> = when {
        version >= 7 -> expectedColumns(6).mapValues { (t, cols) ->
            when (t) {
                "outbox" -> cols + ENVELOPE_COLUMNS + "schema_version"
                in PAYLOAD_TABLES -> cols + ENVELOPE_COLUMNS
                else -> cols
            }
        }
        version == 6 -> expectedColumns(5).toMutableMap().also {
            it["qa_turn"] = it.getValue("qa_turn") + SqlCheckinCodec.QA_TURN_V6_EXTRA
        } + SqlCheckinCodec.EXPECTED_COLUMNS_V6
        version == 5 -> expectedColumns(4) + SqlCloudCodec.EXPECTED_COLUMNS_V5
        version == 4 -> CARE_COLUMNS.mapValues { (t, cols) -> if (t in PAYLOAD_TABLES) cols + DATE_COLUMNS else cols } +
            SqlQaCodec.EXPECTED_COLUMNS + SqlQaCodec.EXPECTED_COLUMNS_V3
        version == 3 -> CARE_COLUMNS + SqlQaCodec.EXPECTED_COLUMNS + SqlQaCodec.EXPECTED_COLUMNS_V3
        version == 2 -> CARE_COLUMNS + SqlQaCodec.EXPECTED_COLUMNS
        else -> CARE_COLUMNS
    }

    private const val PAYLOAD_NOT_NULL = "kind TEXT NOT NULL, meal_slot TEXT, local_time TEXT, time_zone TEXT, alarm_type TEXT, " +
        "offset_minutes INTEGER, scheduled_at TEXT, system_status TEXT, user_result TEXT"
    private const val PAYLOAD_NULLABLE = "kind TEXT, meal_slot TEXT, local_time TEXT, time_zone TEXT, alarm_type TEXT, " +
        "offset_minutes INTEGER, scheduled_at TEXT, system_status TEXT, user_result TEXT"

    private val CREATE_CARE = listOf(
        "CREATE TABLE record_current(record_id TEXT PRIMARY KEY, revision INTEGER NOT NULL, $PAYLOAD_NOT_NULL, logical_key TEXT, " +
            "meta_alarm_key TEXT, meta_meal_date TEXT, meta_zone TEXT, updated_at TEXT NOT NULL)",
        "CREATE TABLE record_history(id INTEGER PRIMARY KEY AUTOINCREMENT, record_id TEXT NOT NULL, revision INTEGER NOT NULL, $PAYLOAD_NOT_NULL, actor TEXT NOT NULL, at TEXT NOT NULL)",
        "CREATE INDEX history_record ON record_history(record_id, revision)",
        "CREATE TABLE event_receipt(event_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, record_id TEXT NOT NULL, revision INTEGER NOT NULL)",
        "CREATE TABLE command_receipt(operation_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, generation_after INTEGER NOT NULL, changed_ids TEXT NOT NULL)",
        "CREATE TABLE outbox(seq INTEGER PRIMARY KEY AUTOINCREMENT, event_id TEXT NOT NULL, record_id TEXT NOT NULL, revision INTEGER NOT NULL, " +
            "operation TEXT NOT NULL, occurred_at TEXT NOT NULL, $PAYLOAD_NULLABLE)",
        "CREATE TABLE tombstone(record_id TEXT PRIMARY KEY, last_revision INTEGER NOT NULL)",
        "CREATE TABLE store_meta(id INTEGER PRIMARY KEY CHECK(id = 1), generation INTEGER NOT NULL, schema_version INTEGER NOT NULL)",
    )

    private val hex64 = Regex("^[0-9a-f]{64}$")

    // ---- schema ---------------------------------------------------------------------------------------------

    /** Creates schema v1 in one transaction. Only for a positively fresh database (the opener decides that). */
    fun createSchema(session: SqlSession, beforeCommit: () -> Unit = {}) {
        session.begin()
        try {
            (CREATE_CARE + SqlQaCodec.CREATE + SqlQaCodec.CREATE_V3 + ALTER_V4 + SqlCloudCodec.CREATE_V5 + SqlCheckinCodec.CREATE_V6 + ALTER_V7).forEach { session.execute(it) }
            check(session.execute("INSERT INTO store_meta(id, generation, schema_version) VALUES (1, 0, ?)", listOf(SQL_SCHEMA_VERSION.toLong())) == 1)
            session.execute("PRAGMA user_version = $SQL_SCHEMA_VERSION")
            beforeCommit() // the rollback journal exists now: file-security checks run before the schema becomes durable
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw e
        }
    }

    /** Version witnesses and the exact table/column set of an existing store. Reads only; never alters anything. */
    fun verifyExistingSchema(session: SqlSession, version: Int = SQL_SCHEMA_VERSION) {
        val expectedColumns = expectedColumns(version)
        val userVersion = session.query("PRAGMA user_version") { c -> if (c.next()) c.integer("user_version") else 0L }
        if (userVersion != version.toLong()) throw SqlStoreException(PersistenceFailure.UnsupportedSchema, "user_version")
        val tables = session.query("SELECT name FROM sqlite_master WHERE type = 'table'") { c ->
            buildList { while (c.next()) add(c.text("name")) }
        }.toSet() - "sqlite_sequence"
        if (tables != expectedColumns.keys) throw SqlStoreException(PersistenceFailure.UnsupportedSchema, "tables")
        for ((table, expected) in expectedColumns) {
            val actual = session.query("PRAGMA table_info($table)") { c -> buildList { while (c.next()) add(c.text("name")) } }
            if (actual != expected) throw SqlStoreException(PersistenceFailure.UnsupportedSchema, "columns")
        }
        val meta = session.query("SELECT id, generation, schema_version FROM store_meta") { c ->
            buildList { while (c.next()) add(Triple(c.integer("id"), c.integer("generation"), c.integer("schema_version"))) }
        }
        val only = meta.singleOrNull() ?: throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "store_meta")
        if (only.first != 1L || only.third != version.toLong()) {
            throw SqlStoreException(PersistenceFailure.UnsupportedSchema, "store_meta_version")
        }
        if (only.second < 0) throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "generation")
    }

    /** Reads the version witness only (no other checks). */
    fun userVersion(session: SqlSession): Long =
        session.query("PRAGMA user_version") { c -> if (c.next()) c.integer("user_version") else 0L }

    /**
     * The only migration: an exact v1 store gains the empty Q&A tables in one transaction. Anything that is not an
     * exact v1 store is rejected by [verifyExistingSchema] before a byte is written. Care rows are not touched.
     */
    fun migrateV1ToV2(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 1)
        session.begin()
        try {
            SqlQaCodec.CREATE.forEach { session.execute(it) }
            check(session.execute("UPDATE store_meta SET schema_version = 2 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 2")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v2", e)
        }
    }

    /** An exact v2 store gains the empty `qa_condition` table in one transaction; nothing else is touched. */
    fun migrateV2ToV3(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 2)
        session.begin()
        try {
            SqlQaCodec.CREATE_V3.forEach { session.execute(it) }
            check(session.execute("UPDATE store_meta SET schema_version = 3 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 3")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v3", e)
        }
    }

    /** An exact v3 store gains the two nullable period date columns in one transaction; existing rows stay as they are. */
    fun migrateV3ToV4(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 3)
        session.begin()
        try {
            ALTER_V4.forEach { session.execute(it) }
            check(session.execute("UPDATE store_meta SET schema_version = 4 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 4")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v4", e)
        }
    }

    /** An exact v4 store gains the empty `cloud_state` table in one transaction; nothing else is touched. */
    fun migrateV4ToV5(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 4)
        session.begin()
        try {
            SqlCloudCodec.CREATE_V5.forEach { session.execute(it) }
            check(session.execute("UPDATE store_meta SET schema_version = 5 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 5")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v5", e)
        }
    }

    /** An exact v5 store gains the empty check-in tables and the two nullable `qa_turn` columns; existing rows stay as they are. */
    fun migrateV5ToV6(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 5)
        session.begin()
        try {
            SqlCheckinCodec.CREATE_V6.forEach { session.execute(it) }
            check(session.execute("UPDATE store_meta SET schema_version = 6 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 6")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v6", e)
        }
    }

    /**
     * An exact v6 store gains the v1.1 envelope columns, and its one schedule becomes `약봉투 1` (AC-20): the pure
     * [EnvelopeMigration] re-keys the records, and only the changed record_current rows are rewritten. Payloads, history,
     * receipts and the outbox (its events stay v1.0, byte for byte) are not touched. One transaction: any failure, or a
     * store the old engine could not have written (two periods), rolls everything back and leaves the v6 store as it was.
     */
    fun migrateV6ToV7(session: SqlSession, beforeCommit: () -> Unit = {}) {
        verifyExistingSchema(session, version = 6)
        session.begin()
        try {
            ALTER_V7.forEach { session.execute(it) }
            val before = decode(session)
            validate(before)
            val after = carefull.data.engine.EnvelopeMigration.migrate(before)
            validate(after)
            apply(session, plan(before, after)) {}
            check(session.execute("UPDATE store_meta SET schema_version = 7 WHERE id = 1") == 1)
            session.execute("PRAGMA user_version = 7")
            beforeCommit()
            session.commit()
        } catch (e: Throwable) {
            runCatching { session.rollback() }
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "migrate_v7", e)
        }
    }

    // ---- load -----------------------------------------------------------------------------------------------

    /** Full strict decode + cross-state validation. Any problem rejects the entire store (nothing partial is exposed). */
    fun load(session: SqlSession): CareState {
        try {
            val state = decode(session)
            validate(state)
            return state
        } catch (e: SqlStoreException) {
            throw e
        } catch (e: Exception) {
            // ContractException, bad enum/date/zone text, driver read errors: all mean "this is not a valid store".
            throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "decode", e)
        }
    }

    private fun decode(session: SqlSession): CareState {
        val generation = session.query("SELECT generation FROM store_meta WHERE id = 1") { c ->
            if (!c.next()) corrupt("store_meta_missing")
            c.requireInteger("generation")
        }
        val records = LinkedHashMap<String, RecordCurrent>()
        session.query("SELECT * FROM record_current ORDER BY record_id") { c ->
            while (c.next()) {
                val id = c.requireText("record_id")
                val alarmKey = c.optText("meta_alarm_key")
                val mealDate = c.optText("meta_meal_date")
                val zone = c.optText("meta_zone")
                val meta = when {
                    alarmKey == null && mealDate == null && zone == null -> null
                    alarmKey != null && mealDate != null && zone != null -> OccurrenceMeta(alarmKey, LocalDate.parse(mealDate), zone)
                    else -> corrupt("meta_partial")
                }
                if (records.put(
                        id,
                        RecordCurrent(
                            id, c.requireInteger("revision"), readPayload(c, required = true)!!, c.optText("logical_key"), meta,
                            Instant.parse(c.requireText("updated_at")),
                        ),
                    ) != null
                ) corrupt("record_duplicate")
            }
        }
        val history = mutableListOf<HistoryEntry>()
        session.query("SELECT * FROM record_history ORDER BY id") { c ->
            while (c.next()) {
                history += HistoryEntry(
                    c.requireText("record_id"), c.requireInteger("revision"), readPayload(c, required = true)!!,
                    c.requireText("actor"), Instant.parse(c.requireText("at")),
                )
            }
        }
        val eventReceipts = LinkedHashMap<String, EventReceipt>()
        session.query("SELECT * FROM event_receipt ORDER BY event_id") { c ->
            while (c.next()) {
                val id = c.requireText("event_id")
                if (eventReceipts.put(id, EventReceipt(c.requireText("fingerprint"), c.requireText("record_id"), c.requireInteger("revision"))) != null) {
                    corrupt("event_receipt_duplicate")
                }
            }
        }
        val commands = LinkedHashMap<String, CommandReceipt>()
        session.query("SELECT * FROM command_receipt ORDER BY operation_id") { c ->
            while (c.next()) {
                val id = c.requireText("operation_id")
                val ids = c.requireText("changed_ids").let { if (it.isEmpty()) emptyList() else it.split(",") }
                if (commands.put(id, CommandReceipt(c.requireText("fingerprint"), MutationReceipt(id, c.requireInteger("generation_after"), ids))) != null) {
                    corrupt("command_receipt_duplicate")
                }
            }
        }
        val outbox = mutableListOf<SyncEvent>()
        session.query("SELECT * FROM outbox ORDER BY seq") { c ->
            while (c.next()) {
                val operation = Operation.fromWire("operation", c.requireText("operation"))
                val payload = readPayload(c, required = false)
                outbox += SyncEvent(
                    c.requireText("event_id"), c.requireText("record_id"), c.requireInteger("revision"), operation,
                    WireTimestamp.parse("occurred_at", c.requireText("occurred_at")), payload,
                    SchemaVersion.fromWire("schema_version", c.requireText("schema_version")),
                )
            }
        }
        val fences = LinkedHashMap<String, Long>()
        session.query("SELECT * FROM tombstone ORDER BY record_id") { c ->
            while (c.next()) if (fences.put(c.requireText("record_id"), c.requireInteger("last_revision")) != null) corrupt("tombstone_duplicate")
        }
        return CareState(generation, records, history, eventReceipts, commands, outbox, fences)
    }

    /** Cross-state invariants of every state the engine can produce. Pure; also run on each next state before BEGIN. */
    fun validate(s: CareState) {
        if (s.generation < 0) corrupt("generation")
        for ((id, r) in s.records) {
            requireUuid("record_id", id)
            if (r.recordId != id || r.revision !in 1..MAX_SAFE_INTEGER) corrupt("record")
            r.meta?.let { m ->
                if (m.alarmKey.isEmpty()) corrupt("meta")
                TimeZone.of(m.zoneId)
            }
            if (r.logicalKey != null && r.logicalKey.isEmpty()) corrupt("logical_key")
            // the UI projection converts this to an Int in 0..1440; a value outside it must not reach the snapshot
            (r.payload as? SyncPayload.AlarmRelative)?.let { if (it.offsetMinutes > MAX_ALARM_OFFSET_MINUTES) corrupt("alarm_offset") }
            if (id in s.fences) corrupt("live_fenced_record")
        }
        val seen = HashSet<Pair<String, Long>>()
        val maxRevision = HashMap<String, Long>()
        for (h in s.history) {
            requireUuid("record_id", h.recordId)
            val live = s.records[h.recordId] ?: corrupt("history_orphan")
            if (h.revision !in 1..live.revision || !seen.add(h.recordId to h.revision)) corrupt("history_revision")
            if (h.actor.isEmpty()) corrupt("actor")
            maxRevision[h.recordId] = maxOf(maxRevision[h.recordId] ?: 0L, h.revision)
        }
        for ((id, r) in s.records) if (maxRevision[id] != r.revision) corrupt("history_current_mismatch")
        for ((id, r) in s.eventReceipts) {
            requireUuid("event_id", id)
            requireUuid("record_id", r.recordId)
            if (!hex64.matches(r.fingerprint) || r.revision !in 1..MAX_SAFE_INTEGER) corrupt("event_receipt")
        }
        for ((id, r) in s.commandReceipts) {
            if (r.receipt.operationId != id || !hex64.matches(r.commandFingerprint)) corrupt("command_receipt")
            requireUuid("operation_id", id)
            if (r.receipt.generationAfter !in 0..s.generation) corrupt("command_generation")
            r.receipt.changedRecordIds.forEach { requireUuid("changed_id", it) }
        }
        val outboxIds = HashSet<String>()
        for (e in s.outbox) {
            val receipt = s.eventReceipts[e.eventId] ?: corrupt("outbox_without_receipt")
            if (receipt.fingerprint != SyncEventCanonical.fingerprint(e) || receipt.recordId != e.recordId || receipt.revision != e.revision) corrupt("outbox_receipt_mismatch")
            if (!outboxIds.add(e.eventId)) corrupt("outbox_duplicate")
        }
        for ((id, last) in s.fences) {
            requireUuid("record_id", id)
            if (last !in 1..MAX_SAFE_INTEGER) corrupt("fence_revision")
        }
    }

    private fun corrupt(code: String): Nothing = throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, code)

    // ---- typed payload columns ------------------------------------------------------------------------------

    /** The nine payload columns in [PAYLOAD_COLUMNS] order; columns that do not apply are explicit NULLs. */
    private fun payloadArgs(p: SyncPayload?): List<Any?> = when (p) {
        is SyncPayload.EnvelopeCounter -> listOf("envelope_counter", null, null, null, null, null, null, null, null)
        is SyncPayload.MedicationPeriod -> listOf("medication_period", null, null, p.timeZone, null, null, null, null, null)
        is SyncPayload.AlarmRelative -> listOf("alarm_relative", p.mealSlot.wire, null, p.timeZone, p.alarmType.wire, p.offsetMinutes, null, null, null)
        is SyncPayload.AlarmFixed -> listOf("alarm_fixed", null, p.localTime, p.timeZone, null, null, null, null, null)
        is SyncPayload.MedicationResult ->
            listOf("medication_result", null, null, null, null, null, p.scheduledAt.raw, p.systemStatus.wire, p.userResult?.wire)
        null -> List(9) { null }
        is SyncPayload.MealTime -> listOf("meal_time", p.mealSlot.wire, p.localTime, p.timeZone, null, null, null, null, null)
    }

    /** The three v7 envelope columns (after the v4 date columns); a v1.0 payload leaves them NULL. */
    private fun envelopeArgs(p: SyncPayload?): List<Any?> = when (p) {
        is SyncPayload.MedicationPeriod -> listOf(p.scheduleId, p.envelopeNo?.toLong(), null)
        is SyncPayload.AlarmRelative -> listOf(p.scheduleId, null, null)
        is SyncPayload.AlarmFixed -> listOf(p.scheduleId, null, null)
        is SyncPayload.MedicationResult -> listOf(p.scheduleId, null, null)
        is SyncPayload.EnvelopeCounter -> listOf(null, null, p.lastNumber.toLong())
        is SyncPayload.MealTime, null -> listOf(null, null, null)
    }

    /** The two v4 date columns (after every other column of the row); non-null only for `medication_period`. */
    private fun dateArgs(p: SyncPayload?): List<Any?> =
        if (p is SyncPayload.MedicationPeriod) listOf(p.startDate, p.endDate) else listOf(null, null)

    private fun readPayload(c: SqlCursor, required: Boolean): SyncPayload? {
        val kind = c.optText("kind")
        if (kind == null) {
            if (required) corrupt("payload_missing")
            for (col in PAYLOAD_COLUMNS + DATE_COLUMNS + ENVELOPE_COLUMNS) if (c.kind(col) != SqlValueKind.Null) corrupt("payload_without_kind")
            return null
        }
        fun only(vararg used: String) {
            for (col in PAYLOAD_COLUMNS.drop(1) + DATE_COLUMNS + ENVELOPE_COLUMNS) {
                if (col !in used && c.kind(col) != SqlValueKind.Null) corrupt("payload_extra_column")
            }
        }
        return when (kind) {
            "medication_period" -> {
                only("time_zone", "start_date", "end_date", "schedule_id", "envelope_no")
                SyncPayload.MedicationPeriod(
                    c.requireText("start_date"), c.optText("end_date"), c.requireText("time_zone"), c.optText("schedule_id"),
                    c.optInteger("envelope_no")?.let(::envelopeNumber),
                )
            }
            "meal_time" -> {
                only("meal_slot", "local_time", "time_zone")
                SyncPayload.MealTime(MealSlot.fromWire("meal_slot", c.requireText("meal_slot")), c.requireText("local_time"), c.requireText("time_zone"))
            }
            "alarm_relative" -> {
                only("meal_slot", "alarm_type", "offset_minutes", "time_zone", "schedule_id")
                SyncPayload.AlarmRelative(
                    AlarmType.fromWire("alarm_type", c.requireText("alarm_type")), MealSlot.fromWire("meal_slot", c.requireText("meal_slot")),
                    c.requireInteger("offset_minutes"), c.requireText("time_zone"), c.optText("schedule_id"),
                )
            }
            "alarm_fixed" -> {
                only("local_time", "time_zone", "schedule_id")
                SyncPayload.AlarmFixed(c.requireText("local_time"), c.requireText("time_zone"), c.optText("schedule_id"))
            }
            "medication_result" -> {
                only("scheduled_at", "system_status", "user_result", "schedule_id")
                SyncPayload.MedicationResult(
                    WireTimestamp.parse("scheduled_at", c.requireText("scheduled_at")),
                    SystemStatus.fromWire("system_status", c.requireText("system_status")),
                    c.optText("user_result")?.let { UserResult.fromWire("user_result", it) },
                    c.optText("schedule_id"),
                )
            }
            "envelope_counter" -> {
                only("last_number")
                SyncPayload.EnvelopeCounter(envelopeNumber(c.requireInteger("last_number")))
            }
            else -> corrupt("payload_kind")
        }
    }

    private fun SqlCursor.optText(column: String): String? = when (kind(column)) {
        SqlValueKind.Null -> null
        SqlValueKind.Text -> text(column)
        else -> throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "column_type")
    }

    private fun SqlCursor.requireText(column: String): String = optText(column) ?: corrupt("null_text")

    private fun SqlCursor.optInteger(column: String): Long? = when (kind(column)) {
        SqlValueKind.Null -> null
        SqlValueKind.Integer -> integer(column)
        else -> corrupt("column_type")
    }

    private fun envelopeNumber(v: Long): Int = if (v in 1..carefull.contract.MAX_ENVELOPE_NO.toLong()) v.toInt() else corrupt("envelope_number")

    private fun SqlCursor.requireInteger(column: String): Long =
        if (kind(column) == SqlValueKind.Integer) integer(column) else corrupt("column_type")

    // ---- incremental persistence ----------------------------------------------------------------------------

    /**
     * The minimal writes that turn [before] into [after]: removed identities deleted, changed rows updated with every
     * typed column bound (obsolete optional fields are cleared with explicit NULLs), new rows inserted in engine
     * order. History and outbox keep their surviving rows and SQL order; nothing is rewritten. Pure: callable before BEGIN.
     */
    fun plan(before: CareState, after: CareState): List<SqlPhase> = buildList {
        add(SqlPhase("record_current", planRecords(before, after)))
        add(SqlPhase("record_history", planHistory(before, after)))
        add(SqlPhase("event_receipt", planEventReceipts(before, after)))
        add(SqlPhase("command_receipt", planCommandReceipts(before, after)))
        add(SqlPhase("outbox", planOutbox(before, after)))
        add(SqlPhase("tombstone", planFences(before, after)))
        add(SqlPhase("store_meta", planMeta(before, after)))
    }

    private const val CURRENT_INSERT = "INSERT INTO record_current(record_id, revision, kind, meal_slot, local_time, time_zone, alarm_type, " +
        "offset_minutes, scheduled_at, system_status, user_result, logical_key, meta_alarm_key, meta_meal_date, meta_zone, updated_at, " +
        "start_date, end_date, schedule_id, envelope_no, last_number) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
    private const val CURRENT_UPDATE = "UPDATE record_current SET revision = ?, kind = ?, meal_slot = ?, local_time = ?, time_zone = ?, " +
        "alarm_type = ?, offset_minutes = ?, scheduled_at = ?, system_status = ?, user_result = ?, logical_key = ?, meta_alarm_key = ?, " +
        "meta_meal_date = ?, meta_zone = ?, updated_at = ?, start_date = ?, end_date = ?, schedule_id = ?, envelope_no = ?, last_number = ? " +
        "WHERE record_id = ?"

    private fun currentColumns(r: RecordCurrent): List<Any?> =
        payloadArgs(r.payload) + listOf(r.logicalKey, r.meta?.alarmKey, r.meta?.mealDate?.toString(), r.meta?.zoneId, r.updatedAt.toString()) +
            dateArgs(r.payload) + envelopeArgs(r.payload)

    private fun planRecords(before: CareState, after: CareState): List<SqlStatement> = buildList {
        for (id in before.records.keys.sorted()) {
            if (id !in after.records) add(SqlStatement("DELETE FROM record_current WHERE record_id = ?", listOf(id), 1))
        }
        for (id in after.records.keys.sorted()) {
            val next = after.records.getValue(id)
            val prev = before.records[id]
            when {
                prev == null -> add(SqlStatement(CURRENT_INSERT, listOf(id, next.revision) + currentColumns(next), 1))
                prev != next -> add(SqlStatement(CURRENT_UPDATE, listOf(next.revision) + currentColumns(next) + id, 1))
            }
        }
    }

    private fun planHistory(before: CareState, after: CareState): List<SqlStatement> {
        fun key(h: HistoryEntry) = h.recordId to h.revision
        val afterKeys = after.history.map(::key).toSet()
        val beforeKeys = before.history.map(::key).toSet()
        val survivors = before.history.filter { key(it) in afterKeys }
        val added = after.history.filter { key(it) !in beforeKeys }
        // Survivors keep their SQL order and new rows get larger ids, so the after-list must be survivors + added.
        check(after.history == survivors + added) { "history is not an ordered append of the previous history" }
        return buildList {
            val removed = before.history.filter { key(it) !in afterKeys }
            val perRecord = before.history.groupingBy { it.recordId }.eachCount()
            for ((recordId, count) in removed.groupingBy { it.recordId }.eachCount().entries.sortedBy { it.key }) {
                if (count == perRecord.getValue(recordId)) {
                    add(SqlStatement("DELETE FROM record_history WHERE record_id = ?", listOf(recordId), count))
                } else {
                    removed.filter { it.recordId == recordId }.forEach {
                        add(SqlStatement("DELETE FROM record_history WHERE record_id = ? AND revision = ?", listOf(it.recordId, it.revision), 1))
                    }
                }
            }
            for (h in added) {
                add(
                    SqlStatement(
                        "INSERT INTO record_history(record_id, revision, kind, meal_slot, local_time, time_zone, alarm_type, offset_minutes, " +
                            "scheduled_at, system_status, user_result, actor, at, start_date, end_date, schedule_id, envelope_no, last_number) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        listOf(h.recordId, h.revision) + payloadArgs(h.payload) + listOf(h.actor, h.at.toString()) + dateArgs(h.payload) + envelopeArgs(h.payload), 1,
                    ),
                )
            }
        }
    }

    private fun planEventReceipts(before: CareState, after: CareState): List<SqlStatement> = buildList {
        for (id in before.eventReceipts.keys.sorted()) if (id !in after.eventReceipts) add(SqlStatement("DELETE FROM event_receipt WHERE event_id = ?", listOf(id), 1))
        for (id in after.eventReceipts.keys.sorted()) {
            val next = after.eventReceipts.getValue(id)
            val prev = before.eventReceipts[id]
            when {
                prev == null -> add(SqlStatement("INSERT INTO event_receipt(event_id, fingerprint, record_id, revision) VALUES (?, ?, ?, ?)", listOf(id, next.fingerprint, next.recordId, next.revision), 1))
                prev != next -> add(SqlStatement("UPDATE event_receipt SET fingerprint = ?, record_id = ?, revision = ? WHERE event_id = ?", listOf(next.fingerprint, next.recordId, next.revision, id), 1))
            }
        }
    }

    private fun planCommandReceipts(before: CareState, after: CareState): List<SqlStatement> = buildList {
        for (id in before.commandReceipts.keys.sorted()) if (id !in after.commandReceipts) add(SqlStatement("DELETE FROM command_receipt WHERE operation_id = ?", listOf(id), 1))
        for (id in after.commandReceipts.keys.sorted()) {
            val next = after.commandReceipts.getValue(id)
            val prev = before.commandReceipts[id]
            val changed = next.receipt.changedRecordIds.joinToString(",")
            when {
                prev == null -> add(SqlStatement("INSERT INTO command_receipt(operation_id, fingerprint, generation_after, changed_ids) VALUES (?, ?, ?, ?)", listOf(id, next.commandFingerprint, next.receipt.generationAfter, changed), 1))
                prev != next -> add(SqlStatement("UPDATE command_receipt SET fingerprint = ?, generation_after = ?, changed_ids = ? WHERE operation_id = ?", listOf(next.commandFingerprint, next.receipt.generationAfter, changed, id), 1))
            }
        }
    }

    private fun planOutbox(before: CareState, after: CareState): List<SqlStatement> {
        val afterIds = after.outbox.map { it.eventId }.toSet()
        val beforeIds = before.outbox.map { it.eventId }.toSet()
        val survivors = before.outbox.filter { it.eventId in afterIds }
        val added = after.outbox.filter { it.eventId !in beforeIds }
        check(after.outbox == survivors + added) { "outbox is not an ordered append of the previous outbox" }
        return buildList {
            for (e in before.outbox) if (e.eventId !in afterIds) add(SqlStatement("DELETE FROM outbox WHERE event_id = ?", listOf(e.eventId), 1))
            for (e in added) {
                add(
                    SqlStatement(
                        "INSERT INTO outbox(event_id, record_id, revision, operation, occurred_at, kind, meal_slot, local_time, time_zone, " +
                            "alarm_type, offset_minutes, scheduled_at, system_status, user_result, start_date, end_date, schedule_id, envelope_no, " +
                            "last_number, schema_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        listOf(e.eventId, e.recordId, e.revision, e.operation.wire, e.occurredAt.raw) + payloadArgs(e.payload) + dateArgs(e.payload) +
                            envelopeArgs(e.payload) + e.schemaVersion.wire, 1,
                    ),
                )
            }
        }
    }

    private fun planFences(before: CareState, after: CareState): List<SqlStatement> = buildList {
        for (id in before.fences.keys.sorted()) if (id !in after.fences) add(SqlStatement("DELETE FROM tombstone WHERE record_id = ?", listOf(id), 1))
        for (id in after.fences.keys.sorted()) {
            val next = after.fences.getValue(id)
            when (before.fences[id]) {
                null -> add(SqlStatement("INSERT INTO tombstone(record_id, last_revision) VALUES (?, ?)", listOf(id, next), 1))
                next -> Unit
                else -> add(SqlStatement("UPDATE tombstone SET last_revision = ? WHERE record_id = ?", listOf(next, id), 1))
            }
        }
    }

    private fun planMeta(before: CareState, after: CareState): List<SqlStatement> =
        if (before.generation == after.generation) emptyList()
        else listOf(SqlStatement("UPDATE store_meta SET generation = ?, schema_version = ? WHERE id = 1", listOf(after.generation, SQL_SCHEMA_VERSION.toLong()), 1))

    /** Runs the plan inside the caller's transaction. [afterTableWrite] fires after each phase that really wrote. */
    fun apply(session: SqlSession, plan: List<SqlPhase>, afterTableWrite: (String) -> Unit) {
        for (phase in plan) {
            if (phase.statements.isEmpty()) continue
            for (st in phase.statements) {
                val changed = session.execute(st.sql, st.args)
                if (changed != st.expectedChanges) throw SqlStoreException(PersistenceFailure.DatabaseReadFailed, "unexpected_row_count")
            }
            afterTableWrite(phase.table)
        }
    }
}
