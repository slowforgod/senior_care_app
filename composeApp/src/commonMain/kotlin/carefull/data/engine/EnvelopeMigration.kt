package carefull.data.engine

import carefull.contract.SyncPayload
import carefull.contract.effectiveScheduleId

/**
 * The single schedule of a store from before pill envelopes becomes `약봉투 1` (AC-20, design I2 / T1 §4.6). Pure and
 * idempotent: only the local logical keys and dose links get the envelope (`env:<sid>:…`); payloads, revisions, history,
 * receipts and the outbox stay byte for byte (the server reads a v1.0 record as the legacy envelope by the same rule,
 * so nothing is sent again). A v1.0 record's envelope is [carefull.contract.LEGACY_SCHEDULE_ID], number 1.
 */
object EnvelopeMigration {
    class MigrationException(val code: String) : Exception(code)

    fun migrate(state: CareState): CareState {
        val periods = state.records.values.filter { it.payload is SyncPayload.MedicationPeriod }
        if (periods.groupBy { it.payload.effectiveScheduleId }.values.any { it.size > 1 }) {
            throw MigrationException("migration_multiple_periods") // the old engine never wrote two
        }
        val next = state.records.mapValues { (_, r) -> rekey(r) }
        return if (next == state.records) state else state.copy(records = next)
    }

    private fun rekey(r: RecordCurrent): RecordCurrent {
        val p = r.payload
        val sid = p.effectiveScheduleId ?: return r // meal and bedtime times, the envelope counter: the person's
        return when (p) {
            is SyncPayload.MedicationPeriod -> r.copy(logicalKey = CareEngine.periodKey(sid))
            is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed ->
                CareEngine.alarmSettingOf(p)?.let { r.copy(logicalKey = CareEngine.alarmKey(sid, it)) } ?: r
            is SyncPayload.MedicationResult -> {
                val meta = r.meta ?: return r // an unlinked dose keeps no key
                val alarmKey = "env:$sid:" + unscoped(meta.alarmKey)
                r.copy(logicalKey = CareEngine.occurrenceKey(alarmKey, meta.mealDate), meta = meta.copy(alarmKey = alarmKey))
            }
            else -> r
        }
    }

    private fun unscoped(key: String): String {
        val sid = CareEngine.scheduleIdOfKey(key) ?: return key
        return key.removePrefix("env:$sid:")
    }
}
