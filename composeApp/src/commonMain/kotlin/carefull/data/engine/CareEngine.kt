package carefull.data.engine

import carefull.contract.AlarmType
import carefull.contract.ContractException
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncEventCanonical
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.WireTimestamp
import carefull.data.ApplySyncResult
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import carefull.domain.alarm.MAX_ALARM_OFFSET_MINUTES
import carefull.domain.care.AlarmEntry
import carefull.domain.care.CareCommand
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DEVELOPER_FIXTURE_ACTOR
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MealEntry
import carefull.domain.care.MutationReceipt
import carefull.domain.care.MutationResult
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class Transition<out R>(val state: CareState, val result: R)

/**
 * Pure rules shared by every adapter: input state + command -> next state + result. A rejected command returns
 * the *same* state object, so adapters can detect "nothing to commit" by identity.
 */
@OptIn(ExperimentalTime::class)
object CareEngine {
    /** Wire maximum revision (2^53 - 1); one past it is not representable in sync-event v1.0. */
    private const val MAX_REVISION = 9007199254740991L
    private const val REVISION_EXHAUSTED = "revision_exhausted"

    // ---- local commands -------------------------------------------------------------------------------------

    fun saveSchedule(state: CareState, cmd: SaveScheduleCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        val desired = try {
            planSchedule(cmd)
        } catch (e: DomainValidationException) {
            return reject(state, RejectionReason.ValidationFailed, e.code)
        }
        var s = state
        val changed = mutableListOf<String>()
        var eventIndex = 0
        for (item in desired) {
            val existing = s.records.values.firstOrNull { it.logicalKey == item.key }
            val recordId: String
            val revision: Long
            if (existing == null) {
                recordId = derivedUuid(cmd.operationId, "record:${item.key}")
                if (recordId in s.fences) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
                revision = 1
            } else {
                if (existing.payload == item.payload && existing.meta == item.meta) continue
                val current = existing.payload
                if (current is SyncPayload.MedicationResult &&
                    (current.systemStatus != SystemStatus.Scheduled || current.scheduledAt.instant <= cmd.occurredAt)
                ) continue // answered or already past: history is kept, never recalculated
                recordId = existing.recordId
                revision = existing.revision + 1
            }
            val event = try {
                SyncEvent(
                    derivedUuid(cmd.operationId, "event:${eventIndex++}"), recordId, revision, Operation.Upsert,
                    WireTimestamp.parse("occurred_at", cmd.occurredAt.toString()), item.payload,
                )
            } catch (e: ContractException) {
                return reject(state, RejectionReason.ValidationFailed, "contract_${e.path}")
            }
            s = s.withUpsert(event, item.key, item.meta, outbox = true)
            changed += recordId
        }
        return finish(state, s, cmd, changed)
    }

    fun recordResult(state: CareState, cmd: RecordResultCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        if (cmd.occurrenceRecordId in state.fences) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
        val existing = state.records[cmd.occurrenceRecordId] ?: return reject(state, RejectionReason.RecordNotFound, "record_not_found")
        val current = existing.payload as? SyncPayload.MedicationResult
            ?: return reject(state, RejectionReason.ValidationFailed, "not_an_occurrence")
        if (existing.revision >= MAX_REVISION) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val event = SyncEvent(
            derivedUuid(cmd.operationId, "event:0"), existing.recordId, existing.revision + 1, Operation.Upsert,
            WireTimestamp.parse("occurred_at", cmd.occurredAt.toString()),
            SyncPayload.MedicationResult(current.scheduledAt, SystemStatus.Responded, cmd.result),
        )
        val next = state.withUpsert(event, existing.logicalKey, existing.meta, outbox = true)
        return finish(state, next, cmd, listOf(existing.recordId))
    }

    fun deleteAll(state: CareState, cmd: DeleteAllCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        val at = WireTimestamp.parse("occurred_at", cmd.occurredAt.toString())
        val live = state.records.values.sortedBy { it.recordId }
        // A tombstone needs revision + 1 on the wire; never wrap, never delete only the lower-revision records.
        if (live.any { it.revision >= MAX_REVISION }) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val tombstones = live.mapIndexed { i, r ->
            SyncEvent(derivedUuid(cmd.operationId, "event:$i"), r.recordId, r.revision + 1, Operation.DeleteTombstone, at, null)
        }
        val purgedIds = live.map { it.recordId }.toSet()
        val receipts = state.eventReceipts + tombstones.associate { it.eventId to receiptOf(it) }
        val next = state.copy(
            generation = state.generation + 1,
            records = emptyMap(),
            history = emptyList(),
            eventReceipts = receipts,
            commandReceipts = emptyMap(), // earlier commands could carry pre-deletion intent
            outbox = state.outbox.filter { it.operation == Operation.DeleteTombstone && it.recordId !in purgedIds } + tombstones,
            fences = state.fences + live.associate { it.recordId to it.revision + 1 },
        )
        val receipt = MutationReceipt(cmd.operationId, next.generation, purgedIds.toList())
        return Transition(
            next.copy(commandReceipts = mapOf(cmd.operationId to CommandReceiptOf(cmd, receipt))),
            MutationResult.Success(receipt),
        )
    }

    // ---- synthetic remote apply -----------------------------------------------------------------------------

    fun applyRemote(state: CareState, event: SyncEvent): Transition<ApplySyncResult> {
        fun no(result: ApplySyncResult) = Transition(state, result)
        val payload = event.payload
        if (payload is SyncPayload.AlarmRelative && payload.offsetMinutes > MAX_ALARM_OFFSET_MINUTES) {
            return no(ApplySyncResult.ContractError("offset_exceeds_domain_limit"))
        }
        if (event.operation == Operation.Upsert && event.recordId in state.fences) return no(ApplySyncResult.RejectedByTombstone)

        state.eventReceipts[event.eventId]?.let {
            return no(if (it.fingerprint == SyncEventCanonical.fingerprint(event)) ApplySyncResult.DuplicateEvent else ApplySyncResult.ConflictEventBody)
        }
        state.fences[event.recordId]?.let { fence ->
            return no(
                when {
                    event.revision <= fence -> ApplySyncResult.RejectedStaleRevision
                    event.revision == fence + 1 -> ApplySyncResult.RejectedByTombstone
                    else -> ApplySyncResult.RejectedRevisionGap
                },
            )
        }
        val current = state.records[event.recordId]
        if (current != null && payload != null && kindOf(payload) != kindOf(current.payload)) {
            return no(ApplySyncResult.ContractError("record_type_change"))
        }
        val n = current?.revision ?: 0
        if (event.revision <= n) return no(ApplySyncResult.RejectedStaleRevision)
        if (event.revision >= n + 2) return no(ApplySyncResult.RejectedRevisionGap)

        val next = if (event.operation == Operation.Upsert) {
            state.withUpsert(event, current?.logicalKey, current?.meta, outbox = false)
        } else {
            state.copy(
                generation = state.generation + 1,
                records = state.records - event.recordId,
                history = state.history.filter { it.recordId != event.recordId },
                eventReceipts = state.eventReceipts + (event.eventId to receiptOf(event)),
                outbox = state.outbox.filter { it.recordId != event.recordId },
                fences = state.fences + (event.recordId to event.revision),
            )
        }
        return Transition(next, ApplySyncResult.Applied)
    }

    // ---- projection -----------------------------------------------------------------------------------------

    fun snapshot(state: CareState): CareSnapshot {
        val byKey = state.records.values.filter { it.logicalKey != null }.associateBy { it.logicalKey }
        val meals = mutableListOf<MealEntry>()
        val alarms = mutableListOf<AlarmEntry>()
        val occurrences = mutableListOf<OccurrenceEntry>()
        for (r in state.records.values.sortedBy { it.recordId }) {
            when (val p = r.payload) {
                is SyncPayload.MealTime -> meals += MealEntry(r.recordId, p.mealSlot, LocalTime.parse(p.localTime), TimeZone.of(p.timeZone), r.revision)
                is SyncPayload.AlarmRelative -> alarms += AlarmEntry(
                    r.recordId, AlarmSetting.Relative(p.alarmType, p.mealSlot, p.offsetMinutes.toInt()), TimeZone.of(p.timeZone), r.revision,
                )
                is SyncPayload.AlarmFixed -> alarms += AlarmEntry(r.recordId, AlarmSetting.Fixed(LocalTime.parse(p.localTime)), TimeZone.of(p.timeZone), r.revision)
                is SyncPayload.MedicationResult -> occurrences += OccurrenceEntry(
                    r.recordId, p.scheduledAt.instant, TimeZone.of(r.meta?.zoneId ?: "UTC"), p.systemStatus, p.userResult, r.revision,
                    r.meta?.let { byKey[it.alarmKey]?.recordId }, r.meta?.mealDate,
                )
            }
        }
        return CareSnapshot(
            state.generation,
            meals.sortedBy { it.slot.ordinal },
            alarms,
            occurrences.sortedBy { it.scheduledAt },
        )
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private class Desired(val key: String, val payload: SyncPayload, val meta: OccurrenceMeta?)

    private fun planSchedule(cmd: SaveScheduleCommand): List<Desired> {
        val zone = cmd.zone
        val out = mutableListOf<Desired>()
        for ((slot, time) in cmd.meals.entries.sortedBy { it.key.ordinal }) {
            out += Desired("meal:${slot.wire}", SyncPayload.MealTime(slot, formatTime(time), zone.id), null)
        }
        for (alarm in cmd.alarms) {
            val key = alarmKey(alarm)
            val payload = when (alarm) {
                is AlarmSetting.Relative -> SyncPayload.AlarmRelative(alarm.alarmType, alarm.mealSlot, alarm.offsetMinutes.toLong(), zone.id)
                is AlarmSetting.Fixed -> SyncPayload.AlarmFixed(formatTime(alarm.localTime), zone.id)
            }
            out += Desired(key, payload, null)
            for ((mealDate, occurrence) in AlarmCalculator.occurrencesOn(alarm, cmd.meals, cmd.scheduleDate, zone)) {
                out += Desired(
                    "occ:$key:$mealDate",
                    SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null),
                    OccurrenceMeta(key, mealDate, zone.id),
                )
            }
        }
        return out
    }

    private fun alarmKey(alarm: AlarmSetting) = when (alarm) {
        is AlarmSetting.Relative -> "alarm:${alarm.alarmType.wire}:${alarm.mealSlot.wire}"
        is AlarmSetting.Fixed -> "alarm:fixed_time:${formatTime(alarm.localTime)}"
    }

    private fun formatTime(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    private fun kindOf(p: SyncPayload) = when (p) {
        is SyncPayload.MealTime -> "meal_time"
        is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> "alarm_setting"
        is SyncPayload.MedicationResult -> "medication_result"
    }

    private fun receiptOf(e: SyncEvent) = EventReceipt(SyncEventCanonical.fingerprint(e), e.recordId, e.revision)

    @Suppress("FunctionName")
    private fun CommandReceiptOf(cmd: CareCommand, receipt: MutationReceipt) = CommandReceipt(cmd.fingerprint(), receipt)

    private fun reject(state: CareState, reason: RejectionReason, code: String) =
        Transition<MutationResult>(state, MutationResult.Rejected(reason, code))

    /** Retry detection first (same operation, same body = same receipt), then the generation fence. */
    private fun precheck(state: CareState, cmd: CareCommand): Transition<MutationResult>? {
        state.commandReceipts[cmd.operationId]?.let {
            return if (it.commandFingerprint == cmd.fingerprint()) Transition(state, MutationResult.Success(it.receipt))
            else reject(state, RejectionReason.CommandConflict, "command_conflict")
        }
        if (cmd.expectedGeneration != state.generation) return reject(state, RejectionReason.GenerationMismatch, "generation_mismatch")
        return null
    }

    private fun finish(before: CareState, after: CareState, cmd: CareCommand, changed: List<String>): Transition<MutationResult> {
        val generation = if (changed.isEmpty()) before.generation else before.generation + 1
        val receipt = MutationReceipt(cmd.operationId, generation, changed)
        val next = after.copy(
            generation = generation,
            commandReceipts = after.commandReceipts + (cmd.operationId to CommandReceipt(cmd.fingerprint(), receipt)),
        )
        return Transition(next, MutationResult.Success(receipt))
    }

    private fun CareState.withUpsert(event: SyncEvent, logicalKey: String?, meta: OccurrenceMeta?, outbox: Boolean): CareState {
        val payload = event.payload!!
        return copy(
            generation = generation + 1,
            records = records + (event.recordId to RecordCurrent(event.recordId, event.revision, payload, logicalKey, meta, event.occurredAt.instant)),
            history = history + HistoryEntry(event.recordId, event.revision, payload, DEVELOPER_FIXTURE_ACTOR, event.occurredAt.instant),
            eventReceipts = eventReceipts + (event.eventId to receiptOf(event)),
            outbox = if (outbox) this.outbox + event else this.outbox,
        )
    }
}
