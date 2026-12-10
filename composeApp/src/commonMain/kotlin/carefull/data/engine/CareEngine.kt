package carefull.data.engine

import carefull.contract.AlarmType
import carefull.contract.ContractException
import carefull.contract.LEGACY_SCHEDULE_ID
import carefull.contract.MAX_ENVELOPE_NO
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SchemaVersion
import carefull.contract.SyncEvent
import carefull.contract.SyncEventCanonical
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.WireTimestamp
import carefull.contract.effectiveScheduleId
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
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.EnvelopeEntry
import carefull.domain.care.MealEntry
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationReceipt
import carefull.domain.care.MutationResult
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveMealTimesCommand
import carefull.domain.care.SaveScheduleCommand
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
 *
 * Pill envelopes (2026-12-09, design T2 + integration I1–I4): every period/alarm/dose record belongs to one envelope,
 * its payload's [effectiveScheduleId] (a v1.0 payload: the legacy envelope `약봉투 1`). Meal/bedtime times are the
 * person's. Local logical keys carry the envelope: `env:<sid>:period`, `env:<sid>:alarm:<type>:<slot>`,
 * `occ:env:<sid>:alarm:…:<meal date>`; `meal:<slot>` and `envelope_counter` are person level. Every new event is
 * sync-event v1.1.
 */
@OptIn(ExperimentalTime::class)
object CareEngine {
    /** Wire maximum revision (2^53 - 1); one past it is not representable in sync-event v1.0. */
    private const val MAX_REVISION = 9007199254740991L
    private const val REVISION_EXHAUSTED = "revision_exhausted"
    const val COUNTER_KEY = "envelope_counter"
    private const val ENV_PREFIX = "env:"

    /**
     * Different times of day the active and upcoming envelopes may ring at (pill-envelope D-5): with check-ins and the
     * reminders this keeps the pending notifications under the iOS limit of 64 (NotificationPlanner budget).
     */
    const val MAX_DOSE_TIMES = 24

    /** An unanswered occurrence becomes `no_response` this long after its scheduled time. */
    val NO_RESPONSE_AFTER: Duration = 3.hours

    /** A notification response is matched to the occurrence of its alarm scheduled closest to the fire time, within this. */
    private val MATCH_WINDOW: Duration = 2.hours

    // ---- keys -----------------------------------------------------------------------------------------------

    /** Envelope-free alarm key (`alarm:after_meal:breakfast`): the form before pill envelopes, still on old notifications. */
    fun alarmKey(alarm: AlarmSetting) = when (alarm) {
        is AlarmSetting.Relative -> "alarm:${alarm.alarmType.wire}:${alarm.mealSlot.wire}"
        is AlarmSetting.Fixed -> "alarm:fixed_time:${formatTime(alarm.localTime)}"
    }

    /** Alarm key of an envelope's alarm; also the notification's answer key. */
    fun alarmKey(scheduleId: String, alarm: AlarmSetting) = "$ENV_PREFIX${scheduleId.lowercase()}:" + alarmKey(alarm)

    fun periodKey(scheduleId: String) = "$ENV_PREFIX${scheduleId.lowercase()}:period"

    fun mealKey(slot: MealSlot) = "meal:${slot.wire}"

    fun occurrenceKey(alarmKey: String, mealDate: LocalDate) = "occ:$alarmKey:$mealDate"

    /** The envelope an `env:<sid>:…` alarm key belongs to (null for an envelope-free key). */
    fun scheduleIdOfKey(key: String): String? {
        if (!key.startsWith(ENV_PREFIX)) return null
        val end = key.indexOf(':', ENV_PREFIX.length)
        return if (end < 0) null else key.substring(ENV_PREFIX.length, end)
    }

    // ---- envelopes ------------------------------------------------------------------------------------------

    internal class Envelope(
        val sid: String,
        val number: Int,
        val period: MedicationPeriod,
        val zone: TimeZone,
        val record: RecordCurrent,
        /** alarm key -> (record, setting) */
        val alarms: Map<String, Pair<RecordCurrent, AlarmSetting>>,
    ) {
        fun runsOn(today: LocalDate) = period.endDate == null || period.endDate >= today

        /** As [carefull.domain.care.EnvelopeEntry.mayRingOn]: the last night's dose can ring the day after the end. */
        fun mayRingOn(today: LocalDate) = period.endDate == null || period.endDate.plus(1, DateTimeUnit.DAY) >= today
    }

    /** Envelopes = live period records (one per schedule id); their alarms by payload schedule id. */
    internal fun envelopesOf(state: CareState): List<Envelope> {
        val alarms = HashMap<String, LinkedHashMap<String, Pair<RecordCurrent, AlarmSetting>>>()
        val periods = LinkedHashMap<String, RecordCurrent>()
        for (r in state.records.values.sortedBy { it.recordId }) {
            val p = r.payload
            val sid = p.effectiveScheduleId ?: continue
            when (p) {
                is SyncPayload.MedicationPeriod -> if (sid !in periods) periods[sid] = r
                is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> {
                    val setting = alarmSettingOf(p) ?: continue
                    alarms.getOrPut(sid) { LinkedHashMap() }[r.logicalKey ?: alarmKey(sid, setting)] = r to setting
                }
                else -> Unit
            }
        }
        return periods.map { (sid, r) ->
            val p = r.payload as SyncPayload.MedicationPeriod
            Envelope(
                sid, p.envelopeNo ?: 1, MedicationPeriod(LocalDate.parse(p.startDate), p.endDate?.let(LocalDate::parse)),
                TimeZone.of(p.timeZone), r, alarms[sid].orEmpty(),
            )
        }.sortedWith(compareBy({ it.number }, { it.sid }))
    }

    /** The person's meal and bedtime times. */
    private fun mealsOf(state: CareState): Map<MealSlot, LocalTime> {
        val out = HashMap<MealSlot, LocalTime>()
        for (r in state.records.values.sortedBy { it.recordId }) {
            val p = r.payload as? SyncPayload.MealTime ?: continue
            if (p.mealSlot !in out) out[p.mealSlot] = LocalTime.parse(p.localTime)
        }
        return out
    }

    /** One more than any number used so far (live periods and envelope counters); 1 for an empty store (AC-17). */
    fun nextLabelNumber(state: CareState): Int {
        var max = 0
        for (r in state.records.values) {
            when (val p = r.payload) {
                is SyncPayload.MedicationPeriod -> max = maxOf(max, p.envelopeNo ?: 1)
                is SyncPayload.EnvelopeCounter -> max = maxOf(max, p.lastNumber)
                else -> Unit
            }
        }
        return max + 1
    }

    // ---- local commands -------------------------------------------------------------------------------------

    /** A rule rejection inside a command (the command then returns the unchanged state). */
    private class Refused(val reason: RejectionReason, val code: String) : Exception(code)

    fun saveSchedule(state: CareState, cmd: SaveScheduleCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        return guarded(state) {
            val envelopes = envelopesOf(state)
            val existing = cmd.scheduleId?.let { id ->
                envelopes.firstOrNull { it.sid == id.lowercase() } ?: throw Refused(RejectionReason.RecordNotFound, "schedule_not_found")
            }
            val sid = existing?.sid ?: derivedUuid(cmd.operationId, "schedule")
            val number = existing?.number ?: nextLabelNumber(state)
            if (number > MAX_ENVELOPE_NO) throw Refused(RejectionReason.ValidationFailed, "envelope_no_exhausted")
            val oldMeals = mealsOf(state)
            val meals = oldMeals + cmd.meals
            val desired = planEnvelope(cmd, sid, number, meals)
            checkTimeCap(envelopes.filter { it.sid != sid }, cmd.alarms, meals, cmd.scheduleDate)

            val w = Writer(cmd.operationId, cmd.occurredAt, state)
            if (existing != null) {
                // Alarms that are no longer part of this envelope, and their future not-yet-answered doses, are removed.
                // Answered or past doses are history and stay; other envelopes and the meal times are not touched.
                val desiredKeys = desired.map { it.key }.toSet()
                for (r in state.records.values.sortedBy { it.recordId }) {
                    val key = r.logicalKey ?: continue
                    val p = r.payload
                    if (key in desiredKeys || p.effectiveScheduleId != sid) continue
                    val remove = when (p) {
                        is SyncPayload.MedicationResult -> isRecalculable(p, cmd.occurredAt)
                        is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> true
                        else -> false
                    }
                    if (remove) w.tombstone(r)
                }
            }
            // The period first: an interrupted upload never leaves alarms or doses of an envelope the server lacks.
            desired.first().let { w.upsertByKey(it.key, it.payload, it.meta) }
            if (existing == null) w.raiseCounter(number)
            for ((slot, time) in cmd.meals.entries.sortedBy { it.key.ordinal }) {
                w.upsertByKey(mealKey(slot), SyncPayload.MealTime(slot, formatTime(time), cmd.zone.id), null)
            }
            for (item in desired.drop(1)) w.upsertByKey(item.key, item.payload, item.meta)
            val changedSlots = cmd.meals.filter { oldMeals[it.key] != it.value }.keys
            w.recalculate(envelopes.filter { it.sid != sid }, changedSlots, meals)
            finish(state, w.state, cmd, w.changed)
        }
    }

    /** Meal/bedtime times only (AC-10): every envelope's future unanswered doses on a changed slot move. */
    fun saveMealTimes(state: CareState, cmd: SaveMealTimesCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        return guarded(state) {
            val envelopes = envelopesOf(state)
            val oldMeals = mealsOf(state)
            val meals = oldMeals + cmd.meals
            checkTimeCap(envelopes, emptyList(), meals, cmd.occurredAt.toLocalDateTime(cmd.zone).date)
            val w = Writer(cmd.operationId, cmd.occurredAt, state)
            for ((slot, time) in cmd.meals.entries.sortedBy { it.key.ordinal }) {
                w.upsertByKey(mealKey(slot), SyncPayload.MealTime(slot, formatTime(time), cmd.zone.id), null)
            }
            w.recalculate(envelopes, cmd.meals.filter { oldMeals[it.key] != it.value }.keys, meals)
            finish(state, w.state, cmd, w.changed)
        }
    }

    fun recordResult(state: CareState, cmd: RecordResultCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        if (cmd.occurrenceRecordId in state.fences) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
        val existing = state.records[cmd.occurrenceRecordId] ?: return reject(state, RejectionReason.RecordNotFound, "record_not_found")
        val current = existing.payload as? SyncPayload.MedicationResult
            ?: return reject(state, RejectionReason.ValidationFailed, "not_an_occurrence")
        if (existing.revision >= MAX_REVISION) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val w = Writer(cmd.operationId, cmd.occurredAt, state)
        w.upsert(existing.recordId, existing.revision + 1, current.copy(systemStatus = SystemStatus.Responded, userResult = cmd.result), existing.logicalKey, existing.meta)
        return finish(state, w.state, cmd, w.changed)
    }

    /**
     * `이 약봉투 지우기` (AC-19, T1 §4.5), one transaction: the envelope's dose records (answered and past ones too), alarms
     * and finally its period get tombstones in that order; their unsent upserts leave the outbox (deleted content is
     * never sent); fences stop late upserts. Meal/bedtime times and other envelopes stay. The envelope counter is
     * raised first if it does not cover the numbers used yet, so the number is never reused after a restore (AC-17).
     */
    fun deleteSchedule(state: CareState, cmd: DeleteScheduleCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        val sid = cmd.scheduleId.lowercase()
        val targets = state.records.values.filter { r ->
            val p = r.payload
            (p is SyncPayload.MedicationPeriod || p is SyncPayload.AlarmRelative || p is SyncPayload.AlarmFixed || p is SyncPayload.MedicationResult) &&
                p.effectiveScheduleId == sid
        }
        if (targets.none { it.payload is SyncPayload.MedicationPeriod }) return reject(state, RejectionReason.RecordNotFound, "schedule_not_found")
        // A tombstone needs revision + 1 on the wire: never delete only part of an envelope.
        if (targets.any { it.revision >= MAX_REVISION }) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        fun rank(p: SyncPayload) = when (p) {
            is SyncPayload.MedicationResult -> 0
            is SyncPayload.MedicationPeriod -> 2
            else -> 1
        }
        val ordered = targets.sortedWith(compareBy({ rank(it.payload) }, { it.recordId }))
        val ids = ordered.map { it.recordId }.toSet()
        return guarded(state) {
            val w = Writer(cmd.operationId, cmd.occurredAt, state.copy(outbox = state.outbox.filter { !(it.recordId in ids && it.operation == Operation.Upsert) }))
            w.raiseCounter(nextLabelNumber(state) - 1)
            for (r in ordered) w.tombstone(r)
            finish(state, w.state, cmd, w.changed)
        }
    }

    fun deleteAll(state: CareState, cmd: DeleteAllCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        val at = WireTimestamp.parse("occurred_at", cmd.occurredAt.toString())
        val live = state.records.values.sortedBy { it.recordId }
        // A tombstone needs revision + 1 on the wire; never wrap, never delete only the lower-revision records.
        if (live.any { it.revision >= MAX_REVISION }) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val tombstones = live.mapIndexed { i, r ->
            SyncEvent(derivedUuid(cmd.operationId, "event:$i"), r.recordId, r.revision + 1, Operation.DeleteTombstone, at, null, SchemaVersion.V1_1)
        }
        val purgedIds = live.map { it.recordId }.toSet()
        val receipts = state.eventReceipts + tombstones.associate { it.eventId to receiptOf(it) }
        // Every record goes, the envelope counter too: numbering starts at 1 again (pill-envelope T2-Q5).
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
     * Keeps the occurrences of every running envelope current without the user: today's and tomorrow's occurrences
     * inside its period are created (never ones already in the past; an ended envelope gets none, AC-18, except the last
     * night's dose ringing after midnight on the day after its end), unanswered
     * occurrences [NO_RESPONSE_AFTER] past their time become `no_response`, and the notification permission is
     * reflected: denied -> today's scheduled ones become `notification_failed`; allowed again -> future
     * `notification_failed` ones are `scheduled` again.
     * System maintenance: no generation fence and no command receipt (it is recomputed from content every time).
     */
    fun refreshOccurrences(state: CareState, cmd: RefreshOccurrencesCommand): Transition<MutationResult> {
        val zone = cmd.zone
        val now = cmd.occurredAt
        val today = now.toLocalDateTime(zone).date
        val meals = mealsOf(state)
        val w = Writer(cmd.operationId, now, state)
        for (env in envelopesOf(state)) {
            if (!env.mayRingOn(today)) continue // the meal-date check below keeps the night after the end out
            for ((key, alarm) in env.alarms) {
                val planned = try {
                    listOf(today, today.plus(1, DateTimeUnit.DAY)).flatMap { AlarmCalculator.occurrencesOn(alarm.second, meals, it, zone) }
                } catch (e: DomainValidationException) {
                    continue
                }
                for ((mealDate, occurrence) in planned) {
                    if (mealDate !in env.period || occurrence.scheduledAt <= now) continue
                    val occKey = occurrenceKey(key, mealDate)
                    if (w.state.records.values.any { it.logicalKey == occKey }) continue
                    val recordId = derivedUuid(cmd.operationId, "record:$occKey")
                    if (recordId in w.state.fences) continue
                    val payload = SyncPayload.MedicationResult(
                        WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null, env.sid,
                    )
                    w.upsert(recordId, 1, payload, occKey, OccurrenceMeta(key, mealDate, zone.id))
                }
            }
        }
        for (r in w.state.records.values.sortedBy { it.recordId }) {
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
            w.upsert(r.recordId, r.revision + 1, p.copy(systemStatus = next, userResult = null), r.logicalKey, r.meta)
        }
        return maintenanceResult(state, w.state, cmd.operationId, w.changed)
    }

    /**
     * The envelope alarm a notification's [key] names: the exact key, or (a notification scheduled before the
     * multi-envelope update) an envelope-free key that exactly one envelope has. Null: no such alarm (a deleted
     * envelope, or ambiguous).
     */
    fun resolveAlarmKey(state: CareState, key: String): String? {
        val envelopes = envelopesOf(state)
        if (envelopes.any { key in it.alarms }) return key
        if (key.startsWith(ENV_PREFIX)) return null
        return envelopes.mapNotNull { env -> "$ENV_PREFIX${env.sid}:$key".takeIf { it in env.alarms } }.singleOrNull()
    }

    /**
     * A `약 먹음 / 약 안 먹음 / 기억이 안남` notification action: records [RecordAlarmResultCommand.result] on the occurrence of
     * each named alarm scheduled closest to the fire time. If the app never materialized it (app not opened that
     * day), it is created first. No generation fence: the user answered that specific notification, whatever the
     * screen showed. Every key must resolve (a deleted envelope's late notification records nothing).
     */
    fun recordAlarmResult(state: CareState, cmd: RecordAlarmResultCommand): Transition<MutationResult> {
        val envelopes = envelopesOf(state)
        val meals = mealsOf(state)
        val keys = cmd.alarmKeys.map { resolveAlarmKey(state, it) ?: return reject(state, RejectionReason.RecordNotFound, "alarm_not_found") }.distinct()
        val w = Writer(cmd.operationId, cmd.occurredAt, state)
        for (key in keys) {
            val env = envelopes.first { key in it.alarms }
            val alarm = env.alarms.getValue(key).second
            val existing = w.state.records.values
                .filter { it.meta?.alarmKey == key && it.payload is SyncPayload.MedicationResult }
                .map { it to ((it.payload as SyncPayload.MedicationResult).scheduledAt.instant - cmd.firedAt).absoluteValue }
                .filter { it.second <= MATCH_WINDOW }
                .minByOrNull { it.second }?.first
            if (existing != null) {
                val current = existing.payload as SyncPayload.MedicationResult
                if (current.systemStatus == SystemStatus.Responded && current.userResult == cmd.result) continue
                if (existing.revision >= MAX_REVISION) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
                w.upsert(existing.recordId, existing.revision + 1, current.copy(systemStatus = SystemStatus.Responded, userResult = cmd.result), existing.logicalKey, existing.meta)
                continue
            }
            val fireDate = cmd.firedAt.toLocalDateTime(cmd.zone).date
            val candidate = try {
                listOf(fireDate.plus(-1, DateTimeUnit.DAY), fireDate, fireDate.plus(1, DateTimeUnit.DAY))
                    .flatMap { AlarmCalculator.occurrencesOn(alarm, meals, it, cmd.zone) }
                    .filter { it.first in env.period }
                    .map { it to (it.second.scheduledAt - cmd.firedAt).absoluteValue }
                    .filter { it.second <= MATCH_WINDOW }
                    .minByOrNull { it.second }?.first
            } catch (e: DomainValidationException) {
                null
            } ?: return reject(state, RejectionReason.RecordNotFound, "occurrence_not_found")
            val (mealDate, occurrence) = candidate
            val occKey = occurrenceKey(key, mealDate)
            val recordId = derivedUuid(cmd.operationId, "record:$occKey")
            if (recordId in w.state.fences) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
            w.upsert(
                recordId, 1,
                SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Responded, cmd.result, env.sid),
                occKey, OccurrenceMeta(key, mealDate, cmd.zone.id),
            )
        }
        if (w.changed.isEmpty()) return Transition(state, MutationResult.Success(MutationReceipt(cmd.operationId, state.generation, emptyList())))
        return maintenanceResult(state, w.state, cmd.operationId, w.changed)
    }

    internal fun alarmSettingOf(p: SyncPayload): AlarmSetting? = try {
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

    /**
     * The relay's apply rule (relay/src/sync.ts applyEvent), shared vectors in contracts/mvp-v1/apply-vectors.json.
     * A tombstone of a record that has no fence is applied even past a revision gap (T1 §4.4): it only removes content,
     * and its revision becomes the fence, so the skipped (never sent) upserts can not come back.
     */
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
        if (event.operation == Operation.Upsert && event.revision >= n + 2) return no(ApplySyncResult.RejectedRevisionGap)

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
     * Restore after login on an empty device (AC-S05, AC-24): takes the server's current records (v1.0 and v1.1) at
     * their server revision (normal [applyRemote] would refuse revision > 1 as a gap) and its tombstone fences. Only an
     * empty store (nothing ever written) accepts it; otherwise nothing changes and the result is null. Logical keys are
     * rebuilt per envelope as [saveSchedule] makes them; a dose result gets its alarm link when an alarm *of its own
     * envelope* puts an occurrence at exactly its scheduled time (two envelopes may ring at the same minute), otherwise
     * it is shown unlinked. Nothing goes to the outbox (the server already has it). Returns the number restored.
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
     * - Envelopes (pill-envelope D-8): the server's envelopes and the device's are both kept. Only an envelope both
     *   have under the same schedule id (the legacy `약봉투 1` of a device that never synced) is the user's latest
     *   intent on the device: the server's period/alarms of it and its future unanswered doses get tombstones.
     *   The device's own envelopes are renumbered after the server's numbers (period upsert), and the envelope counter
     *   is raised to cover them, so no number is used twice.
     * - Meal/bedtime times are the person's: a slot the device has keeps the device's time (the server's record gets a
     *   tombstone, and the server envelopes' future unanswered doses on that slot move to it); other slots come back.
     * - The server's dose results (answered or past) are restored. One is linked to its alarm when an alarm of its
     *   envelope puts an occurrence at exactly its time; a device occurrence for the same alarm and day that was not
     *   answered (and never sent) gives way to it, an answered one keeps its place and the server's is kept unlinked.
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
        val deviceEnvelopes = envelopesOf(state).filter { it.record.recordId !in serverIds }
        val deviceSids = deviceEnvelopes.map { it.sid }.toSet()
        val deviceMeals = state.records.values.filter { it.recordId !in serverIds }
            .mapNotNull { (it.payload as? SyncPayload.MealTime)?.let { p -> p.mealSlot to LocalTime.parse(p.localTime) } }.toMap()
        val (replaced, restore) = incoming.partition { e ->
            when (val p = e.payload!!) {
                is SyncPayload.MealTime -> p.mealSlot in deviceMeals
                is SyncPayload.MedicationPeriod, is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> p.effectiveScheduleId in deviceSids
                is SyncPayload.MedicationResult -> p.effectiveScheduleId in deviceSids && isRecalculable(p, now)
                is SyncPayload.EnvelopeCounter -> false
            }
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
                SchemaVersion.V1_1,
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
        val merged = state.copy(records = records2, history = history, eventReceipts = receipts, outbox = outbox, fences = fences2)

        // The device's own envelopes are numbered after everything the server has used (D-8). Event ids are derived
        // from record and revision, so a repeated merge finds nothing left to change.
        val w = Writer("00000000-0000-4000-8000-000000000000", now, merged) { recordId, revision -> derivedUuid("merge:$recordId", "upsert:$revision") }
        val serverSids = serverLive.mapNotNull { (it.payload as? SyncPayload.MedicationPeriod)?.effectiveScheduleId }.toSet()
        var base = 0
        for (e in serverLive) {
            when (val p = e.payload) {
                is SyncPayload.MedicationPeriod -> base = maxOf(base, p.envelopeNo ?: 1)
                is SyncPayload.EnvelopeCounter -> base = maxOf(base, p.lastNumber)
                else -> Unit
            }
        }
        deviceEnvelopes.filter { it.sid in serverSids }.forEach { base = maxOf(base, it.number) }
        val renumber = deviceEnvelopes.filter { it.sid !in serverSids }
        renumber.forEachIndexed { i, env ->
            val number = base + 1 + i
            val r = w.state.records.getValue(env.record.recordId)
            val p = r.payload as SyncPayload.MedicationPeriod
            if ((p.envelopeNo ?: 1) != number && number <= MAX_ENVELOPE_NO && r.revision < MAX_REVISION) {
                w.upsert(r.recordId, r.revision + 1, p.copy(scheduleId = env.sid, envelopeNo = number), r.logicalKey, r.meta)
            }
        }
        if (renumber.isNotEmpty()) w.raiseCounter(minOf(base + renumber.size, MAX_ENVELOPE_NO), counterRecordId = derivedUuid("merge:counter", "record:$COUNTER_KEY"))
        // The server's envelopes ring at the device's meal times from now on.
        val serverEnvelopes = envelopesOf(w.state).filter { it.sid in serverSids && it.sid !in deviceSids }
        val restoredMeals = restore.mapNotNull { e -> (e.payload as? SyncPayload.MealTime)?.let { it.mealSlot to LocalTime.parse(it.localTime) } }.toMap()
        val serverMeals = replaced.mapNotNull { e -> (e.payload as? SyncPayload.MealTime)?.let { it.mealSlot to LocalTime.parse(it.localTime) } }.toMap()
        w.recalculate(serverEnvelopes, serverMeals.filter { deviceMeals[it.key] != it.value }.keys, restoredMeals + deviceMeals)

        val next = w.state
        if (next == state) return Transition(state, 0)
        return Transition(next.copy(generation = state.generation + 1), restore.size)
    }

    private fun isSchedule(p: SyncPayload) =
        p is SyncPayload.MedicationPeriod || p is SyncPayload.MealTime || p is SyncPayload.AlarmRelative || p is SyncPayload.AlarmFixed

    /** The logical key (and occurrence link) of a restored record, as [saveSchedule] and [refreshOccurrences] make them. */
    private fun restoredKey(p: SyncPayload, link: (SyncPayload.MedicationResult) -> Pair<String, OccurrenceMeta>?): Pair<String?, OccurrenceMeta?> =
        when (p) {
            is SyncPayload.MedicationPeriod -> periodKey(p.effectiveScheduleId!!) to null
            is SyncPayload.MealTime -> mealKey(p.mealSlot) to null
            is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> (alarmSettingOf(p)?.let { alarmKey(p.effectiveScheduleId!!, it) }) to null
            is SyncPayload.MedicationResult -> link(p)?.let { it.first to it.second } ?: (null to null)
            is SyncPayload.EnvelopeCounter -> COUNTER_KEY to null
        }

    /**
     * Links a dose result to the alarm of *its own envelope* (among [schedule]'s) that puts an occurrence at exactly its
     * scheduled time: two envelopes at the same minute must not swap their records (T1 §4.7).
     */
    private fun occurrenceLinker(schedule: Collection<SyncPayload>): (SyncPayload.MedicationResult) -> Pair<String, OccurrenceMeta>? {
        val meals = schedule.mapNotNull { it as? SyncPayload.MealTime }.associate { it.mealSlot to LocalTime.parse(it.localTime) }
        val alarms = schedule.mapNotNull { p ->
            val setting = alarmSettingOf(p) ?: return@mapNotNull null
            val zone = when (p) {
                is SyncPayload.AlarmRelative -> p.timeZone
                is SyncPayload.AlarmFixed -> p.timeZone
                else -> return@mapNotNull null
            }
            val sid = p.effectiveScheduleId!!
            Triple(sid, alarmKey(sid, setting) to setting, TimeZone.of(zone))
        }
        return link@{ p ->
            val sid = p.effectiveScheduleId
            for ((alarmSid, keyed, zone) in alarms) {
                if (alarmSid != sid) continue
                val (key, setting) = keyed
                val day = p.scheduledAt.instant.toLocalDateTime(zone).date
                val found = try {
                    AlarmCalculator.occurrencesOn(setting, meals, day, zone).firstOrNull { it.second.scheduledAt == p.scheduledAt.instant }
                } catch (e: DomainValidationException) {
                    null
                } ?: continue
                return@link occurrenceKey(key, found.first) to OccurrenceMeta(key, found.first, zone.id)
            }
            null
        }
    }

    // ---- projection -----------------------------------------------------------------------------------------

    fun snapshot(state: CareState): CareSnapshot {
        val byKey = state.records.values.filter { it.logicalKey != null }.associateBy { it.logicalKey }
        val meals = mutableListOf<MealEntry>()
        val occurrences = mutableListOf<OccurrenceEntry>()
        for (r in state.records.values.sortedBy { it.recordId }) {
            when (val p = r.payload) {
                is SyncPayload.MealTime -> meals += MealEntry(r.recordId, p.mealSlot, LocalTime.parse(p.localTime), TimeZone.of(p.timeZone), r.revision)
                is SyncPayload.MedicationResult -> occurrences += OccurrenceEntry(
                    r.recordId, p.scheduledAt.instant, TimeZone.of(r.meta?.zoneId ?: "UTC"), p.systemStatus, p.userResult, r.revision,
                    r.meta?.let { byKey[it.alarmKey]?.recordId }, r.meta?.mealDate, p.effectiveScheduleId,
                )
                else -> Unit // envelopes below; the counter only feeds the next number
            }
        }
        val envelopes = envelopesOf(state).map { env ->
            EnvelopeEntry(
                env.sid, env.number, env.period, env.zone,
                env.alarms.map { (key, a) ->
                    val tz = when (val p = a.first.payload) {
                        is SyncPayload.AlarmRelative -> p.timeZone
                        is SyncPayload.AlarmFixed -> p.timeZone
                        else -> "UTC"
                    }
                    AlarmEntry(a.first.recordId, a.second, TimeZone.of(tz), a.first.revision, env.sid, key)
                }.sortedBy { it.recordId },
                env.record.recordId, env.record.revision,
            )
        }
        return CareSnapshot(
            state.generation,
            meals.sortedWith(compareBy({ it.slot.ordinal }, { it.recordId })),
            envelopes,
            occurrences.sortedBy { it.scheduledAt },
            nextLabelNumber(state),
        )
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private class Desired(val key: String, val payload: SyncPayload, val meta: OccurrenceMeta?)

    /** The envelope's period (first), its alarms and their today/tomorrow occurrences inside the period, never past ones. */
    private fun planEnvelope(cmd: SaveScheduleCommand, sid: String, number: Int, meals: Map<MealSlot, LocalTime>): List<Desired> {
        val zone = cmd.zone
        val period = cmd.period
        val out = mutableListOf(
            Desired(periodKey(sid), SyncPayload.MedicationPeriod(period.startDate.toString(), period.endDate?.toString(), zone.id, sid, number), null),
        )
        val days = listOf(cmd.scheduleDate, cmd.scheduleDate.plus(1, DateTimeUnit.DAY))
        val keys = HashSet<String>()
        for (alarm in cmd.alarms) {
            val key = alarmKey(sid, alarm)
            if (!keys.add(key)) throw Refused(RejectionReason.ValidationFailed, "alarm_duplicate")
            val payload = when (alarm) {
                is AlarmSetting.Relative -> SyncPayload.AlarmRelative(alarm.alarmType, alarm.mealSlot, alarm.offsetMinutes.toLong(), zone.id, sid)
                is AlarmSetting.Fixed -> SyncPayload.AlarmFixed(formatTime(alarm.localTime), zone.id, sid)
            }
            out += Desired(key, payload, null)
            val planned = days.flatMap { AlarmCalculator.occurrencesOn(alarm, meals, it, zone) }
                .filter { (mealDate, occurrence) -> mealDate in period && occurrence.scheduledAt > cmd.occurredAt }
            for ((mealDate, occurrence) in planned) {
                out += Desired(
                    occurrenceKey(key, mealDate),
                    SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null, sid),
                    OccurrenceMeta(key, mealDate, zone.id),
                )
            }
        }
        return out
    }

    /** [MAX_DOSE_TIMES] different times of day over the running envelopes plus [extra] (D-5). */
    private fun checkTimeCap(envelopes: List<Envelope>, extra: List<AlarmSetting>, meals: Map<MealSlot, LocalTime>, today: LocalDate) {
        val settings = envelopes.filter { it.runsOn(today) }.flatMap { env -> env.alarms.values.map { it.second } } + extra
        val times = settings.mapNotNull { s ->
            try { AlarmCalculator.timeOfDay(s, meals) } catch (e: DomainValidationException) { null }
        }.toSet()
        if (times.size > MAX_DOSE_TIMES) throw Refused(RejectionReason.ValidationFailed, "too_many_alarm_times")
    }

    /** Accumulates one command's events (all v1.1) on a working state. */
    private class Writer(
        val operationId: String,
        now: Instant,
        var state: CareState,
        private val eventIdOf: ((recordId: String, revision: Long) -> String)? = null,
    ) {
        val now: Instant = now
        val at: WireTimestamp = WireTimestamp.parse("occurred_at", now.toString())
        val changed = mutableListOf<String>()
        private var index = 0

        private fun nextEventId(recordId: String, revision: Long) = eventIdOf?.invoke(recordId, revision) ?: derivedUuid(operationId, "event:${index++}")

        fun upsert(recordId: String, revision: Long, payload: SyncPayload, key: String?, meta: OccurrenceMeta?) {
            if (revision > MAX_REVISION) throw Refused(RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
            val event = SyncEvent(nextEventId(recordId, revision), recordId, revision, Operation.Upsert, at, v11(payload), SchemaVersion.V1_1)
            state = state.withUpsert(event, key, meta, outbox = true)
            changed += recordId
        }

        fun tombstone(r: RecordCurrent) {
            if (r.revision >= MAX_REVISION) throw Refused(RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
            val event = SyncEvent(nextEventId(r.recordId, r.revision + 1), r.recordId, r.revision + 1, Operation.DeleteTombstone, at, null, SchemaVersion.V1_1)
            state = state.withTombstone(event)
            changed += r.recordId
        }

        /**
         * The record under [key] gets [payload]: a new record (id from the operation), or the next revision when the
         * content differs. Answered or past doses are history and are never changed.
         */
        fun upsertByKey(key: String, payload: SyncPayload, meta: OccurrenceMeta?) {
            val existing = state.records.values.firstOrNull { it.logicalKey == key }
            if (existing == null) {
                val recordId = derivedUuid(operationId, "record:$key")
                if (recordId in state.fences) throw Refused(RejectionReason.RecordTerminated, "record_terminated")
                upsert(recordId, 1, payload, key, meta)
                return
            }
            if (sameContent(existing.payload, payload) && existing.meta == meta) return
            val current = existing.payload
            if (current is SyncPayload.MedicationResult && !isRecalculable(current, now)) return
            upsert(existing.recordId, existing.revision + 1, payload, key, existing.meta ?: meta)
        }

        /** The envelope counter covers [number] (raised, or created); nothing when it already does. */
        fun raiseCounter(number: Int, counterRecordId: String = derivedUuid(operationId, "record:$COUNTER_KEY")) {
            if (number < 1) return
            val counters = state.records.values.filter { it.payload is SyncPayload.EnvelopeCounter }
            if (counters.any { (it.payload as SyncPayload.EnvelopeCounter).lastNumber >= number }) return
            val own = counters.minByOrNull { it.recordId }
            if (own == null) {
                if (counterRecordId in state.fences) throw Refused(RejectionReason.RecordTerminated, "record_terminated")
                upsert(counterRecordId, 1, SyncPayload.EnvelopeCounter(number), COUNTER_KEY, null)
            } else {
                upsert(own.recordId, own.revision + 1, SyncPayload.EnvelopeCounter(number), own.logicalKey ?: COUNTER_KEY, null)
            }
        }

        /**
         * Shared meal/bedtime times changed on [slots] (AC-10): each future, unanswered dose of [envelopes] on such a
         * slot moves to the new time (revision + 1), or is removed when the new time has already passed (T2-Q11).
         */
        fun recalculate(envelopes: List<Envelope>, slots: Set<MealSlot>, meals: Map<MealSlot, LocalTime>) {
            if (slots.isEmpty()) return
            val bySid = envelopes.associateBy { it.sid }
            for (r in state.records.values.sortedBy { it.recordId }) {
                val p = r.payload as? SyncPayload.MedicationResult ?: continue
                val meta = r.meta ?: continue
                val env = bySid[p.effectiveScheduleId] ?: continue
                if (!isRecalculable(p, now)) continue
                val alarm = env.alarms[meta.alarmKey]?.second as? AlarmSetting.Relative ?: continue
                if (alarm.mealSlot !in slots) continue
                val moved = try {
                    AlarmCalculator.calculate(alarm, meals, meta.mealDate, TimeZone.of(meta.zoneId)).scheduledAt
                } catch (e: DomainValidationException) {
                    continue
                }
                if (moved == p.scheduledAt.instant) continue
                if (moved > now) {
                    upsert(r.recordId, r.revision + 1, p.copy(scheduledAt = WireTimestamp.parse("scheduled_at", moved.toString())), r.logicalKey, meta)
                } else {
                    tombstone(r)
                }
            }
        }
    }

    /** Runs [block]; a [Refused] or contract violation inside it rejects the command without any change. */
    private inline fun guarded(state: CareState, block: () -> Transition<MutationResult>): Transition<MutationResult> = try {
        block()
    } catch (e: Refused) {
        reject(state, e.reason, e.code)
    } catch (e: DomainValidationException) {
        reject(state, RejectionReason.ValidationFailed, e.code)
    } catch (e: ContractException) {
        reject(state, RejectionReason.ValidationFailed, "contract_${e.path}")
    }

    /** The v1.1 form of a payload: the envelope of a v1.0 one is the legacy envelope `약봉투 1` (T1 §4.3, §4.6). */
    internal fun v11(p: SyncPayload): SyncPayload = when (p) {
        is SyncPayload.MedicationPeriod -> p.copy(scheduleId = p.effectiveScheduleId, envelopeNo = p.envelopeNo ?: 1)
        is SyncPayload.AlarmRelative -> p.copy(scheduleId = p.effectiveScheduleId)
        is SyncPayload.AlarmFixed -> p.copy(scheduleId = p.effectiveScheduleId)
        is SyncPayload.MedicationResult -> p.copy(scheduleId = p.effectiveScheduleId)
        is SyncPayload.MealTime, is SyncPayload.EnvelopeCounter -> p
    }

    /** Same content whatever version wrote it (a migrated v1.0 record is not sent again only to add its envelope). */
    private fun sameContent(a: SyncPayload, b: SyncPayload) = v11(a) == v11(b)

    private fun formatTime(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    private fun kindOf(p: SyncPayload) = when (p) {
        is SyncPayload.MedicationPeriod -> "medication_period"
        is SyncPayload.MealTime -> "meal_time"
        is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> "alarm_setting"
        is SyncPayload.MedicationResult -> "medication_result"
        is SyncPayload.EnvelopeCounter -> "envelope_counter"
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
        val receipt = MutationReceipt(cmd.operationId, generation, changed.distinct())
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
