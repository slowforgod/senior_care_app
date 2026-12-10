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
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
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
    private const val PERIOD_KEY = "period"

    /** An unanswered occurrence becomes `no_response` this long after its scheduled time. */
    val NO_RESPONSE_AFTER: Duration = 3.hours

    /** A notification response is matched to the occurrence of its alarm scheduled closest to the fire time, within this. */
    private val MATCH_WINDOW: Duration = 2.hours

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
        if (cmd.period != null) {
            // Period path: settings that are no longer part of the schedule, and their future not-yet-answered
            // occurrences, are removed (tombstoned). Answered or past occurrences are history and stay.
            val desiredKeys = desired.map { it.key }.toSet()
            for (r in state.records.values.sortedBy { it.recordId }) {
                val key = r.logicalKey ?: continue
                if (key in desiredKeys) continue
                val p = r.payload
                val remove = when (p) {
                    is SyncPayload.MedicationResult -> isRecalculable(p, cmd.occurredAt)
                    else -> key == PERIOD_KEY || key.startsWith("meal:") || key.startsWith("alarm:")
                }
                if (!remove) continue
                if (r.revision >= MAX_REVISION) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
                val tombstone = SyncEvent(
                    derivedUuid(cmd.operationId, "event:${eventIndex++}"), r.recordId, r.revision + 1, Operation.DeleteTombstone,
                    WireTimestamp.parse("occurred_at", cmd.occurredAt.toString()), null,
                )
                s = s.withTombstone(tombstone)
                changed += r.recordId
            }
        }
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
                if (current is SyncPayload.MedicationResult && !isRecalculable(current, cmd.occurredAt)) {
                    continue // answered or already past: history is kept, never recalculated
                }
                if (current is SyncPayload.MedicationResult && cmd.period == null && current.systemStatus != SystemStatus.Scheduled) continue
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

    // ---- maintenance (app start / foreground / notification response) ---------------------------------------

    /**
     * Keeps the occurrences of a period schedule current without the user: today's and tomorrow's occurrences inside
     * the period are created (never ones already in the past), unanswered occurrences [NO_RESPONSE_AFTER] past their
     * time become `no_response`, and the notification permission is reflected: denied -> today's scheduled ones become
     * `notification_failed`; allowed again -> future `notification_failed` ones are `scheduled` again.
     * System maintenance: no generation fence and no command receipt (it is recomputed from content every time).
     */
    fun refreshOccurrences(state: CareState, cmd: RefreshOccurrencesCommand): Transition<MutationResult> {
        val zone = cmd.zone
        val now = cmd.occurredAt
        val today = now.toLocalDateTime(zone).date
        val schedule = scheduleOf(state)
        val at = WireTimestamp.parse("occurred_at", now.toString())
        var s = state
        val changed = mutableListOf<String>()
        var eventIndex = 0
        if (schedule != null) {
            for ((key, alarm) in schedule.alarms) {
                val planned = try {
                    listOf(today, today.plus(1, DateTimeUnit.DAY)).flatMap { AlarmCalculator.occurrencesOn(alarm, schedule.meals, it, zone) }
                } catch (e: DomainValidationException) {
                    continue
                }
                for ((mealDate, occurrence) in planned) {
                    if (mealDate !in schedule.period || occurrence.scheduledAt <= now) continue
                    val occKey = "occ:$key:$mealDate"
                    if (s.records.values.any { it.logicalKey == occKey }) continue
                    val recordId = derivedUuid(cmd.operationId, "record:$occKey")
                    if (recordId in s.fences) continue
                    val payload = SyncPayload.MedicationResult(
                        WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null,
                    )
                    val event = SyncEvent(derivedUuid(cmd.operationId, "event:${eventIndex++}"), recordId, 1, Operation.Upsert, at, payload)
                    s = s.withUpsert(event, occKey, OccurrenceMeta(key, mealDate, zone.id), outbox = true)
                    changed += recordId
                }
            }
        }
        for (r in s.records.values.sortedBy { it.recordId }) {
            val p = r.payload as? SyncPayload.MedicationResult ?: continue
            if (r.revision >= MAX_REVISION) continue
            val occurrenceZone = TimeZone.of(r.meta?.zoneId ?: zone.id)
            val localDate = p.scheduledAt.instant.toLocalDateTime(occurrenceZone).date
            val next = when {
                p.systemStatus == SystemStatus.Scheduled && cmd.notificationsAllowed == false && localDate == today -> SystemStatus.NotificationFailed
                p.systemStatus == SystemStatus.Scheduled && p.scheduledAt.instant + NO_RESPONSE_AFTER <= now -> SystemStatus.NoResponse
                p.systemStatus == SystemStatus.NotificationFailed && cmd.notificationsAllowed == true && p.scheduledAt.instant > now -> SystemStatus.Scheduled
                else -> continue
            }
            val event = SyncEvent(
                derivedUuid(cmd.operationId, "event:${eventIndex++}"), r.recordId, r.revision + 1, Operation.Upsert, at,
                SyncPayload.MedicationResult(p.scheduledAt, next, null),
            )
            s = s.withUpsert(event, r.logicalKey, r.meta, outbox = true)
            changed += r.recordId
        }
        return maintenanceResult(state, s, cmd.operationId, changed)
    }

    /**
     * A `약 먹음 / 약 안 먹음` notification action: records [RecordAlarmResultCommand.result] on the occurrence of that alarm
     * scheduled closest to the fire time. If the app never materialized it (app not opened that day), it is created
     * first. No generation fence: the user answered that specific alarm, whatever the screen showed.
     */
    fun recordAlarmResult(state: CareState, cmd: RecordAlarmResultCommand): Transition<MutationResult> {
        val schedule = scheduleOf(state)
        val alarm = schedule?.alarms?.get(cmd.alarmKey)
            ?: state.records.values.firstOrNull { it.logicalKey == cmd.alarmKey }?.let { alarmSettingOf(it.payload) }
            ?: return reject(state, RejectionReason.RecordNotFound, "alarm_not_found")
        val at = WireTimestamp.parse("occurred_at", cmd.occurredAt.toString())
        val existing = state.records.values
            .filter { it.meta?.alarmKey == cmd.alarmKey && it.payload is SyncPayload.MedicationResult }
            .map { it to ((it.payload as SyncPayload.MedicationResult).scheduledAt.instant - cmd.firedAt).absoluteValue }
            .filter { it.second <= MATCH_WINDOW }
            .minByOrNull { it.second }?.first
        if (existing != null) {
            val current = existing.payload as SyncPayload.MedicationResult
            if (current.systemStatus == SystemStatus.Responded && current.userResult == cmd.result) {
                return Transition(state, MutationResult.Success(MutationReceipt(cmd.operationId, state.generation, emptyList())))
            }
            if (existing.revision >= MAX_REVISION) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
            val event = SyncEvent(
                derivedUuid(cmd.operationId, "event:0"), existing.recordId, existing.revision + 1, Operation.Upsert, at,
                SyncPayload.MedicationResult(current.scheduledAt, SystemStatus.Responded, cmd.result),
            )
            return maintenanceResult(state, state.withUpsert(event, existing.logicalKey, existing.meta, outbox = true), cmd.operationId, listOf(existing.recordId))
        }
        val meals = schedule?.meals ?: emptyMap()
        val fireDate = cmd.firedAt.toLocalDateTime(cmd.zone).date
        val candidate = try {
            listOf(fireDate.plus(-1, DateTimeUnit.DAY), fireDate, fireDate.plus(1, DateTimeUnit.DAY))
                .flatMap { AlarmCalculator.occurrencesOn(alarm, meals, it, cmd.zone) }
                .filter { schedule == null || it.first in schedule.period }
                .map { it to (it.second.scheduledAt - cmd.firedAt).absoluteValue }
                .filter { it.second <= MATCH_WINDOW }
                .minByOrNull { it.second }?.first
        } catch (e: DomainValidationException) {
            null
        } ?: return reject(state, RejectionReason.RecordNotFound, "occurrence_not_found")
        val (mealDate, occurrence) = candidate
        val occKey = "occ:${cmd.alarmKey}:$mealDate"
        val recordId = derivedUuid(cmd.operationId, "record:$occKey")
        if (recordId in state.fences) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
        val event = SyncEvent(
            derivedUuid(cmd.operationId, "event:0"), recordId, 1, Operation.Upsert, at,
            SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Responded, cmd.result),
        )
        val next = state.withUpsert(event, occKey, OccurrenceMeta(cmd.alarmKey, mealDate, cmd.zone.id), outbox = true)
        return maintenanceResult(state, next, cmd.operationId, listOf(recordId))
    }

    private class Schedule(val period: MedicationPeriod, val meals: Map<carefull.contract.MealSlot, LocalTime>, val alarms: Map<String, AlarmSetting>)

    /** The stored period schedule, or null when no period was saved (single-day schedules are never extended). */
    private fun scheduleOf(state: CareState): Schedule? {
        var period: MedicationPeriod? = null
        val meals = mutableMapOf<carefull.contract.MealSlot, LocalTime>()
        val alarms = linkedMapOf<String, AlarmSetting>()
        for (r in state.records.values.sortedBy { it.logicalKey ?: "" }) {
            when (val p = r.payload) {
                is SyncPayload.MedicationPeriod -> period = MedicationPeriod(LocalDate.parse(p.startDate), p.endDate?.let(LocalDate::parse))
                is SyncPayload.MealTime -> meals[p.mealSlot] = LocalTime.parse(p.localTime)
                is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> {
                    val setting = alarmSettingOf(p) ?: continue
                    alarms[r.logicalKey ?: alarmKey(setting)] = setting
                }
                is SyncPayload.MedicationResult -> Unit
            }
        }
        return period?.let { Schedule(it, meals, alarms) }
    }

    private fun alarmSettingOf(p: SyncPayload): AlarmSetting? = try {
        when (p) {
            is SyncPayload.AlarmRelative -> AlarmSetting.Relative(p.alarmType, p.mealSlot, p.offsetMinutes.toInt())
            is SyncPayload.AlarmFixed -> AlarmSetting.Fixed(LocalTime.parse(p.localTime))
            else -> null
        }
    } catch (e: DomainValidationException) {
        null
    }

    private fun maintenanceResult(before: CareState, after: CareState, operationId: String, changed: List<String>): Transition<MutationResult> {
        if (changed.isEmpty()) return Transition(before, MutationResult.Success(MutationReceipt(operationId, before.generation, emptyList())))
        val next = after.copy(generation = before.generation + 1)
        return Transition(next, MutationResult.Success(MutationReceipt(operationId, next.generation, changed)))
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

    // ---- cloud sync (cloud-history design §5) ----------------------------------------------------------------

    /**
     * Removes [eventIds] from the outbox: the server answered applied/duplicate, or refused them for good. Receipts
     * stay (a later echo of the same event is still a duplicate). Returns how many were removed.
     */
    fun acknowledge(state: CareState, eventIds: Set<String>): Transition<Int> {
        val kept = state.outbox.filter { it.eventId !in eventIds }
        if (kept.size == state.outbox.size) return Transition(state, 0)
        return Transition(state.copy(outbox = kept), state.outbox.size - kept.size)
    }

    /**
     * Restore after login on an empty device (AC-S05): takes the server's current records at their server revision
     * (normal [applyRemote] would refuse revision > 1 as a gap) and its tombstone fences. Only an empty store
     * (nothing ever written) accepts it; otherwise nothing changes and the result is null. Logical keys are rebuilt
     * as [saveSchedule] makes them; a dose result gets its alarm link when one restored alarm puts an occurrence at
     * exactly its scheduled time (so [refreshOccurrences] does not create it again), otherwise it is shown unlinked.
     * Nothing goes to the outbox (the server already has it). Returns the number of restored records.
     */
    fun restoreSnapshot(state: CareState, records: List<SyncEvent>, fences: Map<String, Long>): Transition<Int?> {
        val empty = state.generation == 0L && state.records.isEmpty() && state.history.isEmpty() && state.outbox.isEmpty() &&
            state.fences.isEmpty() && state.eventReceipts.isEmpty()
        if (!empty) return Transition(state, null)
        val live = records.filter { it.operation == Operation.Upsert && it.payload != null && it.recordId !in fences }
            .associateBy { it.recordId }.values.sortedBy { it.recordId }
        if (live.isEmpty() && fences.isEmpty()) return Transition(state, 0)
        val link = occurrenceLinker(live.map { it.payload!! })
        val current = live.associate { e ->
            val p = e.payload!!
            val (key, meta) = restoredKey(p, link)
            e.recordId to RecordCurrent(e.recordId, e.revision, p, key, meta, e.occurredAt.instant)
        }
        val next = CareState(
            generation = 1,
            records = current,
            history = live.map { HistoryEntry(it.recordId, it.revision, it.payload!!, DEVELOPER_FIXTURE_ACTOR, it.occurredAt.instant) },
            eventReceipts = live.associate { it.eventId to receiptOf(it) },
            fences = fences,
        )
        return Transition(next, live.size)
    }

    /**
     * Restore into a store that already holds records written on this device before its first sync (review F3: a
     * schedule set up on a new phone while the first sync was failing). Precondition (CloudSync): none of this
     * store's events was ever sent; nothing is sent while its restore is pending.
     *
     * - A server record the device already has or has fenced (an earlier, interrupted restore) stays as on the device.
     * - Schedule identity: one schedule per account. When the device has a schedule of its own (a period, meal time
     *   or alarm it created), that is the user's latest intent: the server's other schedule records and its future
     *   unanswered occurrences get tombstones in the outbox. Otherwise the server's schedule is restored.
     * - The server's dose results (answered or past) are restored. One is linked to its alarm when a current alarm puts
     *   an occurrence at exactly its time; a device occurrence for the same alarm and day that was not answered (and
     *   never sent) gives way to it, an answered one keeps its place and the server's is kept unlinked.
     * - Device events for records the server does not know and the device no longer has leave the outbox (nothing to
     *   tell the server); the server's fences are added; receipts of restored events are kept (an echo is a duplicate).
     *
     * Returns the number of restored records; an unchanged state is returned as the same object.
     */
    fun mergeSnapshot(state: CareState, records: List<SyncEvent>, fences: Map<String, Long>, now: Instant): Transition<Int> {
        val serverLive = records.filter { it.operation == Operation.Upsert && it.payload != null && it.recordId !in fences }
            .associateBy { it.recordId }.values.sortedBy { it.recordId }
        val serverIds = serverLive.map { it.recordId }.toSet() + fences.keys
        val incoming = serverLive.filter { it.recordId !in state.records && it.recordId !in state.fences }
        val ownSchedule = state.records.values.any { isSchedule(it.payload) && it.recordId !in serverIds }
        val (replaced, restore) = if (ownSchedule) {
            incoming.partition { e ->
                val p = e.payload!!
                isSchedule(p) || (p is SyncPayload.MedicationResult && isRecalculable(p, now))
            }
        } else {
            emptyList<SyncEvent>() to incoming
        }

        var records2 = state.records
        var history = state.history
        var receipts = state.eventReceipts
        var outbox = state.outbox
        var fences2 = state.fences + fences.filterKeys { it !in state.fences }
        val at = WireTimestamp.parse("occurred_at", now.toString())
        for (e in replaced) {
            if (e.revision >= MAX_REVISION) continue // cannot be tombstoned on the wire: the server copy stays
            val tombstone = SyncEvent(
                derivedUuid("merge:${e.recordId}", "tombstone:${e.revision + 1}"), e.recordId, e.revision + 1, Operation.DeleteTombstone, at, null,
            )
            receipts = receipts + (tombstone.eventId to receiptOf(tombstone))
            outbox = outbox + tombstone
            fences2 = fences2 + (e.recordId to tombstone.revision)
        }
        val link = occurrenceLinker(records2.values.map { it.payload } + restore.map { it.payload!! }.filter(::isSchedule))
        for (e in restore) {
            val p = e.payload!!
            var (key, meta) = restoredKey(p, link)
            if (p is SyncPayload.MedicationResult && key != null) {
                val local = records2.values.firstOrNull { it.logicalKey == key }
                if (local != null) {
                    val lp = local.payload as? SyncPayload.MedicationResult
                    if (lp != null && lp.systemStatus != SystemStatus.Responded && local.recordId !in serverIds) {
                        records2 = records2 - local.recordId
                        history = history.filter { it.recordId != local.recordId }
                    } else {
                        key = null
                        meta = null
                    }
                }
            }
            records2 = records2 + (e.recordId to RecordCurrent(e.recordId, e.revision, p, key, meta, e.occurredAt.instant))
            history = history + HistoryEntry(e.recordId, e.revision, p, DEVELOPER_FIXTURE_ACTOR, e.occurredAt.instant)
            receipts = receipts + (e.eventId to receiptOf(e))
        }
        outbox = outbox.filter { it.recordId in records2 || it.recordId in serverIds }
        val next = state.copy(records = records2, history = history, eventReceipts = receipts, outbox = outbox, fences = fences2)
        if (next == state) return Transition(state, 0)
        return Transition(next.copy(generation = state.generation + 1), restore.size)
    }

    private fun isSchedule(p: SyncPayload) =
        p is SyncPayload.MedicationPeriod || p is SyncPayload.MealTime || p is SyncPayload.AlarmRelative || p is SyncPayload.AlarmFixed

    /** The logical key (and occurrence link) of a restored record, as [saveSchedule] and [refreshOccurrences] make them. */
    private fun restoredKey(p: SyncPayload, link: (SyncPayload.MedicationResult) -> Pair<String, OccurrenceMeta>?): Pair<String?, OccurrenceMeta?> =
        when (p) {
            is SyncPayload.MedicationPeriod -> PERIOD_KEY to null
            is SyncPayload.MealTime -> "meal:${p.mealSlot.wire}" to null
            is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> (alarmSettingOf(p)?.let(::alarmKey)) to null
            is SyncPayload.MedicationResult -> link(p)?.let { it.first to it.second } ?: (null to null)
        }

    /** Links a dose result to the alarm (among [schedule]'s) that puts an occurrence at exactly its scheduled time. */
    private fun occurrenceLinker(schedule: Collection<SyncPayload>): (SyncPayload.MedicationResult) -> Pair<String, OccurrenceMeta>? {
        val meals = schedule.mapNotNull { it as? SyncPayload.MealTime }.associate { it.mealSlot to LocalTime.parse(it.localTime) }
        val alarms = schedule.mapNotNull { p ->
            val setting = alarmSettingOf(p) ?: return@mapNotNull null
            val zone = when (p) {
                is SyncPayload.AlarmRelative -> p.timeZone
                is SyncPayload.AlarmFixed -> p.timeZone
                else -> return@mapNotNull null
            }
            Triple(alarmKey(setting), setting, TimeZone.of(zone))
        }
        return link@{ p ->
            for ((key, setting, zone) in alarms) {
                val day = p.scheduledAt.instant.toLocalDateTime(zone).date
                val found = try {
                    AlarmCalculator.occurrencesOn(setting, meals, day, zone).firstOrNull { it.second.scheduledAt == p.scheduledAt.instant }
                } catch (e: DomainValidationException) {
                    null
                } ?: continue
                return@link "occ:$key:${found.first}" to OccurrenceMeta(key, found.first, zone.id)
            }
            null
        }
    }

    // ---- projection -----------------------------------------------------------------------------------------

    fun snapshot(state: CareState): CareSnapshot {
        val byKey = state.records.values.filter { it.logicalKey != null }.associateBy { it.logicalKey }
        val meals = mutableListOf<MealEntry>()
        val alarms = mutableListOf<AlarmEntry>()
        val occurrences = mutableListOf<OccurrenceEntry>()
        var period: MedicationPeriod? = null
        for (r in state.records.values.sortedBy { it.recordId }) {
            when (val p = r.payload) {
                is SyncPayload.MedicationPeriod -> period = MedicationPeriod(LocalDate.parse(p.startDate), p.endDate?.let(LocalDate::parse))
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
            period,
        )
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private class Desired(val key: String, val payload: SyncPayload, val meta: OccurrenceMeta?)

    private fun planSchedule(cmd: SaveScheduleCommand): List<Desired> {
        val zone = cmd.zone
        val out = mutableListOf<Desired>()
        val period = cmd.period
        if (period != null) {
            out += Desired(
                PERIOD_KEY,
                SyncPayload.MedicationPeriod(period.startDate.toString(), period.endDate?.toString(), zone.id),
                null,
            )
        }
        // Without a period: only the schedule date (original contract). With a period: today and tomorrow, inside the
        // period, and never an occurrence that is already in the past when the alarm is first set.
        val days = if (period == null) listOf(cmd.scheduleDate) else listOf(cmd.scheduleDate, cmd.scheduleDate.plus(1, DateTimeUnit.DAY))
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
            val planned = days.flatMap { AlarmCalculator.occurrencesOn(alarm, cmd.meals, it, zone) }
                .filter { (mealDate, occurrence) -> period == null || (mealDate in period && occurrence.scheduledAt > cmd.occurredAt) }
            for ((mealDate, occurrence) in planned) {
                out += Desired(
                    "occ:$key:$mealDate",
                    SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null),
                    OccurrenceMeta(key, mealDate, zone.id),
                )
            }
        }
        return out
    }

    /** Stable logical key of an alarm setting; also the iOS notification identifier suffix. */
    fun alarmKey(alarm: AlarmSetting) = when (alarm) {
        is AlarmSetting.Relative -> "alarm:${alarm.alarmType.wire}:${alarm.mealSlot.wire}"
        is AlarmSetting.Fixed -> "alarm:fixed_time:${formatTime(alarm.localTime)}"
    }

    private fun formatTime(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    private fun kindOf(p: SyncPayload) = when (p) {
        is SyncPayload.MedicationPeriod -> "medication_period"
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

    /** Future and not answered (scheduled, or notification failed): may be recalculated or removed. */
    private fun isRecalculable(p: SyncPayload.MedicationResult, now: Instant) =
        (p.systemStatus == SystemStatus.Scheduled || p.systemStatus == SystemStatus.NotificationFailed) && p.scheduledAt.instant > now

    private fun CareState.withTombstone(event: SyncEvent): CareState = copy(
        generation = generation + 1,
        records = records - event.recordId,
        history = history.filter { it.recordId != event.recordId },
        eventReceipts = eventReceipts + (event.eventId to receiptOf(event)),
        outbox = outbox + event,
        fences = fences + (event.recordId to event.revision),
    )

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
