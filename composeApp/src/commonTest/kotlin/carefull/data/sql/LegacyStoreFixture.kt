package carefull.data.sql

import carefull.contract.SchemaVersion
import carefull.contract.SyncEvent
import carefull.contract.SyncEventCanonical
import carefull.contract.SyncPayload
import carefull.data.engine.CareState
import carefull.data.engine.EventReceipt

/**
 * Stores from before pill envelopes (schema v6 and older) for the migration tests. The current engine writes v1.1
 * events with envelope keys; [downgrade] turns its state into what the v6 engine wrote (sync-event v1.0 payloads,
 * `alarm:…` / `occ:alarm:…` / `period` keys, no envelope counter), and [seed] writes such a state into a fresh store
 * whose v7 columns the test then drops ([V7_DROP]).
 */
internal object LegacyStoreFixture {
    /** Turns a fresh v7 store back into the same store without the envelope columns (schema v7, 2026-12-09). */
    val V7_DROP: Array<String> = listOf("record_current", "record_history", "outbox").flatMap { t ->
        listOf("schedule_id", "envelope_no", "last_number").map { c -> "ALTER TABLE $t DROP COLUMN $c" }
    }.plus("ALTER TABLE outbox DROP COLUMN schema_version").toTypedArray()

    private val envScope = Regex("env:[0-9a-f-]{36}:")

    private fun strip(p: SyncPayload): SyncPayload = when (p) {
        is SyncPayload.MedicationPeriod -> p.copy(scheduleId = null, envelopeNo = null)
        is SyncPayload.AlarmRelative -> p.copy(scheduleId = null)
        is SyncPayload.AlarmFixed -> p.copy(scheduleId = null)
        is SyncPayload.MedicationResult -> p.copy(scheduleId = null)
        is SyncPayload.MealTime, is SyncPayload.EnvelopeCounter -> p
    }

    private fun unscope(key: String): String = envScope.replace(key, "")

    /**
     * The v1.0 form of [state] as the v6 engine wrote it. [keepPeriods] false: also without the period records (a store
     * from before 2026-12-02, schema v3 and older, had none).
     */
    fun downgrade(state: CareState, keepPeriods: Boolean = true): CareState {
        val dropped = state.records.values.filter { r ->
            r.payload is SyncPayload.EnvelopeCounter || (!keepPeriods && r.payload is SyncPayload.MedicationPeriod)
        }.map { it.recordId }.toSet()
        val outbox = state.outbox.filter { it.recordId !in dropped }.map { e ->
            SyncEvent(e.eventId, e.recordId, e.revision, e.operation, e.occurredAt, e.payload?.let(::strip), SchemaVersion.V1_0)
        }
        return state.copy(
            records = state.records.filterKeys { it !in dropped }.mapValues { (_, r) ->
                r.copy(payload = strip(r.payload), logicalKey = r.logicalKey?.let(::unscope), meta = r.meta?.let { it.copy(alarmKey = unscope(it.alarmKey)) })
            },
            history = state.history.filter { it.recordId !in dropped }.map { it.copy(payload = strip(it.payload)) },
            eventReceipts = state.eventReceipts.filterValues { it.recordId !in dropped } +
                outbox.associate { it.eventId to EventReceipt(SyncEventCanonical.fingerprint(it), it.recordId, it.revision) },
            outbox = outbox,
            fences = state.fences.filterKeys { it !in dropped },
        )
    }

    /** Writes [state] into the fresh store of [e] (still v7; the test drops the newer columns with [SqlNativeEnv.tamper]). */
    fun seed(e: SqlNativeEnv, state: CareState) {
        val f = e.openFixture()
        try {
            f.session.begin()
            SqlStateCodec.apply(f.session, SqlStateCodec.plan(CareState.Empty, state)) {}
            f.session.commit()
        } finally {
            f.close()
        }
    }

    /** [seed] and then make it an exact v6 store. */
    fun writeV6(e: SqlNativeEnv, state: CareState) {
        seed(e, state)
        e.tamper(*V7_DROP, "UPDATE store_meta SET schema_version = 6", "PRAGMA user_version = 6")
    }
}
