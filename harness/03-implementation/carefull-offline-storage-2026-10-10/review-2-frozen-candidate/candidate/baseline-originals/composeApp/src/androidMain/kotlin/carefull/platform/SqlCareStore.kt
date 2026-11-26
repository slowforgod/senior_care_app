package carefull.platform

import android.content.ContentValues
import android.database.Cursor
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.data.ApplySyncResult
import carefull.data.CareRepository
import carefull.data.SyncEventStore
import carefull.data.engine.CareEngine
import carefull.data.engine.CareState
import carefull.data.engine.CommandReceipt
import carefull.data.engine.EventReceipt
import carefull.data.engine.HistoryEntry
import carefull.data.engine.OccurrenceMeta
import carefull.data.engine.RecordCurrent
import carefull.data.engine.Transition
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationReceipt
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import net.zetetic.database.sqlcipher.SQLiteDatabase
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

const val SQL_SCHEMA_VERSION = 1

/**
 * Encrypted-SQL adapter for the shared [CareEngine]: the same rules as the memory adapter, persisted with typed
 * columns (no JSON blobs, no free text) in one SQLCipher transaction per action. [afterTableWrite] runs after each
 * table is rewritten so a test can make a *real* mid-transaction write fail and observe the rollback.
 */
@OptIn(ExperimentalTime::class)
class SqlCareStore(
    private val db: SQLiteDatabase,
    private val afterTableWrite: (table: String) -> Unit = {},
) : CareRepository, SyncEventStore {
    private val mutex = Mutex()
    private var state: CareState = SqlStateCodec.load(db)
    private val snapshot = MutableStateFlow(CareEngine.snapshot(state))

    override fun observeSnapshot(): Flow<CareSnapshot> = snapshot
    override suspend fun saveSchedule(command: SaveScheduleCommand) = transact { CareEngine.saveSchedule(it, command) }
    override suspend fun recordResult(command: RecordResultCommand) = transact { CareEngine.recordResult(it, command) }
    override suspend fun deleteAll(command: DeleteAllCommand) = transact { CareEngine.deleteAll(it, command) }
    override suspend fun pending(limit: Int): List<SyncEvent> = mutex.withLock { state.outbox.take(limit) }
    override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = transact { CareEngine.applyRemote(it, event) }

    private suspend fun <R> transact(block: (CareState) -> Transition<R>): R = mutex.withLock {
        val transition = block(state)
        if (transition.state !== state) {
            try {
                SqlStateCodec.persist(db, transition.state, afterTableWrite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw PersistenceException("commit", e)
            }
            state = transition.state
            snapshot.value = CareEngine.snapshot(state)
        }
        transition.result
    }
}

@OptIn(ExperimentalTime::class)
internal object SqlStateCodec {
    private val CREATE = listOf(
        "CREATE TABLE record_current(record_id TEXT PRIMARY KEY, revision INTEGER NOT NULL, ${PAYLOAD_DDL}, logical_key TEXT, " +
            "meta_alarm_key TEXT, meta_meal_date TEXT, meta_zone TEXT, updated_at TEXT NOT NULL)",
        "CREATE TABLE record_history(id INTEGER PRIMARY KEY AUTOINCREMENT, record_id TEXT NOT NULL, revision INTEGER NOT NULL, ${PAYLOAD_DDL}, actor TEXT NOT NULL, at TEXT NOT NULL)",
        "CREATE INDEX history_record ON record_history(record_id, revision)",
        "CREATE TABLE event_receipt(event_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, record_id TEXT NOT NULL, revision INTEGER NOT NULL)",
        "CREATE TABLE command_receipt(operation_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, generation_after INTEGER NOT NULL, changed_ids TEXT NOT NULL)",
        "CREATE TABLE outbox(seq INTEGER PRIMARY KEY AUTOINCREMENT, event_id TEXT NOT NULL, record_id TEXT NOT NULL, revision INTEGER NOT NULL, " +
            "operation TEXT NOT NULL, occurred_at TEXT NOT NULL, ${PAYLOAD_DDL_NULLABLE})",
        "CREATE TABLE tombstone(record_id TEXT PRIMARY KEY, last_revision INTEGER NOT NULL)",
        "CREATE TABLE store_meta(id INTEGER PRIMARY KEY CHECK(id = 1), generation INTEGER NOT NULL, schema_version INTEGER NOT NULL)",
    )

    private val TABLES = listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "tombstone", "store_meta")

    /** Creates schema v1 when the database is brand new; otherwise verifies the version without altering anything. */
    fun ensureSchema(db: SQLiteDatabase): Boolean {
        val version = db.rawQuery("PRAGMA user_version", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        if (version == SQL_SCHEMA_VERSION) return true
        if (version != 0) return false // unsupported (older/newer): keep the data, report
        val hasTables = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='table'", null).use { c -> c.moveToFirst() && c.getInt(0) > 0 }
        if (hasTables) return false
        db.beginTransaction()
        try {
            CREATE.forEach { db.execSQL(it) }
            db.execSQL("INSERT INTO store_meta(id, generation, schema_version) VALUES (1, 0, $SQL_SCHEMA_VERSION)")
            db.execSQL("PRAGMA user_version = $SQL_SCHEMA_VERSION")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return true
    }

    fun persist(db: SQLiteDatabase, s: CareState, afterTableWrite: (String) -> Unit) {
        db.beginTransaction()
        try {
            for (table in TABLES) {
                db.execSQL("DELETE FROM $table")
                when (table) {
                    "record_current" -> s.records.values.forEach { r ->
                        val v = ContentValues()
                        v.put("record_id", r.recordId); v.put("revision", r.revision)
                        putPayload(v, r.payload)
                        v.put("logical_key", r.logicalKey)
                        v.put("meta_alarm_key", r.meta?.alarmKey); v.put("meta_meal_date", r.meta?.mealDate?.toString()); v.put("meta_zone", r.meta?.zoneId)
                        v.put("updated_at", r.updatedAt.toString())
                        check(db.insert("record_current", null, v) != -1L)
                    }
                    "record_history" -> s.history.forEach { h ->
                        val v = ContentValues()
                        v.put("record_id", h.recordId); v.put("revision", h.revision); putPayload(v, h.payload)
                        v.put("actor", h.actor); v.put("at", h.at.toString())
                        check(db.insert("record_history", null, v) != -1L)
                    }
                    "event_receipt" -> s.eventReceipts.forEach { (id, r) ->
                        val v = ContentValues()
                        v.put("event_id", id); v.put("fingerprint", r.fingerprint); v.put("record_id", r.recordId); v.put("revision", r.revision)
                        check(db.insert("event_receipt", null, v) != -1L)
                    }
                    "command_receipt" -> s.commandReceipts.forEach { (id, r) ->
                        val v = ContentValues()
                        v.put("operation_id", id); v.put("fingerprint", r.commandFingerprint)
                        v.put("generation_after", r.receipt.generationAfter); v.put("changed_ids", r.receipt.changedRecordIds.joinToString(","))
                        check(db.insert("command_receipt", null, v) != -1L)
                    }
                    "outbox" -> s.outbox.forEach { e ->
                        val v = ContentValues()
                        v.put("event_id", e.eventId); v.put("record_id", e.recordId); v.put("revision", e.revision)
                        v.put("operation", e.operation.wire); v.put("occurred_at", e.occurredAt.raw)
                        e.payload?.let { putPayload(v, it) }
                        check(db.insert("outbox", null, v) != -1L)
                    }
                    "tombstone" -> s.fences.forEach { (id, last) ->
                        val v = ContentValues()
                        v.put("record_id", id); v.put("last_revision", last)
                        check(db.insert("tombstone", null, v) != -1L)
                    }
                    "store_meta" -> {
                        val v = ContentValues()
                        v.put("id", 1); v.put("generation", s.generation); v.put("schema_version", SQL_SCHEMA_VERSION)
                        check(db.insert("store_meta", null, v) != -1L)
                    }
                }
                afterTableWrite(table)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun load(db: SQLiteDatabase): CareState {
        val generation = db.rawQuery("SELECT generation FROM store_meta WHERE id = 1", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val records = LinkedHashMap<String, RecordCurrent>()
        db.rawQuery("SELECT * FROM record_current ORDER BY record_id", null).use { c ->
            while (c.moveToNext()) {
                val id = c.str("record_id")
                val metaKey = c.strOrNull("meta_alarm_key")
                records[id] = RecordCurrent(
                    id, c.long("revision"), readPayload(c)!!, c.strOrNull("logical_key"),
                    metaKey?.let { OccurrenceMeta(it, LocalDate.parse(c.str("meta_meal_date")), c.str("meta_zone")) },
                    Instant.parse(c.str("updated_at")),
                )
            }
        }
        val history = mutableListOf<HistoryEntry>()
        db.rawQuery("SELECT * FROM record_history ORDER BY id", null).use { c ->
            while (c.moveToNext()) history += HistoryEntry(c.str("record_id"), c.long("revision"), readPayload(c)!!, c.str("actor"), Instant.parse(c.str("at")))
        }
        val eventReceipts = LinkedHashMap<String, EventReceipt>()
        db.rawQuery("SELECT * FROM event_receipt", null).use { c ->
            while (c.moveToNext()) eventReceipts[c.str("event_id")] = EventReceipt(c.str("fingerprint"), c.str("record_id"), c.long("revision"))
        }
        val commands = LinkedHashMap<String, CommandReceipt>()
        db.rawQuery("SELECT * FROM command_receipt", null).use { c ->
            while (c.moveToNext()) {
                val ids = c.str("changed_ids").let { if (it.isEmpty()) emptyList() else it.split(",") }
                commands[c.str("operation_id")] = CommandReceipt(c.str("fingerprint"), MutationReceipt(c.str("operation_id"), c.long("generation_after"), ids))
            }
        }
        val outbox = mutableListOf<SyncEvent>()
        db.rawQuery("SELECT * FROM outbox ORDER BY seq", null).use { c ->
            while (c.moveToNext()) {
                val op = Operation.fromWire("operation", c.str("operation"))
                outbox += SyncEvent(
                    c.str("event_id"), c.str("record_id"), c.long("revision"), op,
                    WireTimestamp.parse("occurred_at", c.str("occurred_at")), readPayload(c),
                )
            }
        }
        val fences = LinkedHashMap<String, Long>()
        db.rawQuery("SELECT * FROM tombstone", null).use { c ->
            while (c.moveToNext()) fences[c.str("record_id")] = c.long("last_revision")
        }
        return CareState(generation, records, history, eventReceipts, commands, outbox, fences)
    }

    // ---- typed payload columns -------------------------------------------------------------------------------

    private fun putPayload(v: ContentValues, p: SyncPayload) {
        when (p) {
            is SyncPayload.MealTime -> { v.put("kind", "meal_time"); v.put("meal_slot", p.mealSlot.wire); v.put("local_time", p.localTime); v.put("time_zone", p.timeZone) }
            is SyncPayload.AlarmRelative -> {
                v.put("kind", "alarm_relative"); v.put("alarm_type", p.alarmType.wire); v.put("meal_slot", p.mealSlot.wire)
                v.put("offset_minutes", p.offsetMinutes); v.put("time_zone", p.timeZone)
            }
            is SyncPayload.AlarmFixed -> { v.put("kind", "alarm_fixed"); v.put("local_time", p.localTime); v.put("time_zone", p.timeZone) }
            is SyncPayload.MedicationResult -> {
                v.put("kind", "medication_result"); v.put("scheduled_at", p.scheduledAt.raw); v.put("system_status", p.systemStatus.wire)
                p.userResult?.let { v.put("user_result", it.wire) }
            }
        }
    }

    private fun readPayload(c: Cursor): SyncPayload? = when (c.strOrNull("kind")) {
        null -> null
        "meal_time" -> SyncPayload.MealTime(MealSlot.fromWire("meal_slot", c.str("meal_slot")), c.str("local_time"), c.str("time_zone"))
        "alarm_relative" -> SyncPayload.AlarmRelative(
            AlarmType.fromWire("alarm_type", c.str("alarm_type")), MealSlot.fromWire("meal_slot", c.str("meal_slot")), c.long("offset_minutes"), c.str("time_zone"),
        )
        "alarm_fixed" -> SyncPayload.AlarmFixed(c.str("local_time"), c.str("time_zone"))
        "medication_result" -> SyncPayload.MedicationResult(
            WireTimestamp.parse("scheduled_at", c.str("scheduled_at")), SystemStatus.fromWire("system_status", c.str("system_status")),
            c.strOrNull("user_result")?.let { UserResult.fromWire("user_result", it) },
        )
        else -> error("unknown kind")
    }

    private fun Cursor.str(name: String) = getString(getColumnIndexOrThrow(name))
    private fun Cursor.strOrNull(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.long(name: String) = getLong(getColumnIndexOrThrow(name))
}

private const val PAYLOAD_COLUMNS = "kind TEXT%s, meal_slot TEXT, local_time TEXT, time_zone TEXT, alarm_type TEXT, offset_minutes INTEGER, scheduled_at TEXT, system_status TEXT, user_result TEXT"
private val PAYLOAD_DDL = PAYLOAD_COLUMNS.format(" NOT NULL")
private val PAYLOAD_DDL_NULLABLE = PAYLOAD_COLUMNS.format("")
