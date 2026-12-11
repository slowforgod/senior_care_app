package carefull.data.engine

import carefull.contract.ContractException
import carefull.contract.MAX_SCHEDULE_NO
import carefull.contract.MealSlot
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
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MAX_RUNNING_SCHEDULES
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
import carefull.domain.care.ScheduleId
import carefull.domain.care.ScheduleView
import carefull.domain.care.wire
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
        val period = cmd.period
        // Which schedule this save writes (sid null = the original schedule) and, for a schedule of its own, its number.
        val sid: String?
        var no: Int? = null
        if (period == null) {
            if (cmd.scheduleId != null && cmd.scheduleId != ScheduleId.Legacy) return reject(state, RejectionReason.ValidationFailed, "schedule_needs_period")
            sid = null
        } else {
            val stored = storedSchedules(state)
            when (val target = cmd.scheduleId) {
                null -> {
                    sid = derivedUuid(cmd.operationId, "schedule")
                    // Numbers of deleted schedules are unknown (erased on the server) and may come back (§3.2, Q1).
                    val next = (stored.values.mapNotNull { it.no }.maxOrNull() ?: 0) + 1
                    if (next > MAX_SCHEDULE_NO) return reject(state, RejectionReason.ValidationFailed, "schedule_no_exhausted")
                    no = next
                }
                ScheduleId.Legacy -> sid = null
                is ScheduleId.Id -> {
                    val existing = stored[target.uuid]
                    if (existing?.period == null) return reject(state, RejectionReason.RecordNotFound, "schedule_not_found")
                    sid = target.uuid
                    no = existing.no
                }
            }
            // D7: at most five running schedules; ended ones do not count. A new schedule, or an ended one made
            // running again, is refused when five others are running (the UI check is only a hint).
            val runningOthers = stored.values.count { it.sid != sid && it.period != null && isRunning(it.period, cmd.scheduleDate) }
            val wasRunning = stored[sid]?.period?.let { isRunning(it, cmd.scheduleDate) } ?: false
            val limited = cmd.scheduleId == null || (!wasRunning && isRunning(period, cmd.scheduleDate))
            if (limited && runningOthers >= MAX_RUNNING_SCHEDULES) return reject(state, RejectionReason.ValidationFailed, "schedule_limit")
        }
        val desired = try {
            planSchedule(cmd, sid, no)
        } catch (e: DomainValidationException) {
            return reject(state, RejectionReason.ValidationFailed, e.code)
        }
        var s = state
        val changed = mutableListOf<String>()
        var eventIndex = 0
        if (period != null) {
            // Period path: this schedule's settings that are no longer part of it, and its future not-yet-answered
            // occurrences, are removed (tombstoned). Answered or past occurrences are history and stay. Other
            // schedules and the (person-level) meal times are never removed by a save.
            val desiredKeys = desired.map { it.key }.toSet()
            for (r in state.records.values.sortedBy { it.recordId }) {
                val key = r.logicalKey ?: continue
                if (key in desiredKeys) continue
                val p = r.payload
                if (p is SyncPayload.MealTime || scheduleIdOf(p) != sid) continue
                val remove = when (p) {
                    is SyncPayload.MedicationResult -> isRecalculable(p, cmd.occurredAt)
                    else -> true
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
                if (current is SyncPayload.MedicationResult && period == null && current.systemStatus != SystemStatus.Scheduled) continue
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
            current.copy(systemStatus = SystemStatus.Responded, userResult = cmd.result), // schedule_id is carried over
        )
        val next = state.withUpsert(event, existing.logicalKey, existing.meta, outbox = true)
        return finish(state, next, cmd, listOf(existing.recordId))
    }

    /**
     * "이 일정 알람 지우기" (design §4.4, D2): tombstones the schedule's period and alarm records and its occurrences that
     * have not rung and were not answered ([isRecalculable]); answered or past occurrences stay as history. Meal times
     * are not touched. A schedule with no period or alarm record left is [RejectionReason.RecordNotFound].
     */
    fun deleteSchedule(state: CareState, cmd: DeleteScheduleCommand): Transition<MutationResult> {
        precheck(state, cmd)?.let { return it }
        val sid = cmd.scheduleId.wire
        val targets = state.records.values.sortedBy { it.recordId }.filter { r ->
            val p = r.payload
            p !is SyncPayload.MealTime && scheduleIdOf(p) == sid && (p !is SyncPayload.MedicationResult || isRecalculable(p, cmd.occurredAt))
        }
        if (targets.none { it.payload !is SyncPayload.MedicationResult }) return reject(state, RejectionReason.RecordNotFound, "schedule_not_found")
        // All or nothing: never delete only the records whose revision still fits on the wire.
        if (targets.any { it.revision >= MAX_REVISION }) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val at = WireTimestamp.parse("occurred_at", cmd.occurredAt.toString())
        var s = state
        for ((i, r) in targets.withIndex()) {
            s = s.withTombstone(SyncEvent(derivedUuid(cmd.operationId, "event:$i"), r.recordId, r.revision + 1, Operation.DeleteTombstone, at, null))
        }
        return finish(state, s, cmd, targets.map { it.recordId })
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
        val meals = mealsOf(state)
        val at = WireTimestamp.parse("occurred_at", now.toString())
        var s = state
        val changed = mutableListOf<String>()
        var eventIndex = 0
        // Every schedule with a period, one after the other (the single-schedule rule repeated per schedule).
        for (schedule in storedSchedules(state).values) {
            val period = schedule.period ?: continue
            for ((key, alarm) in schedule.alarms) {
                val planned = try {
                    listOf(today, today.plus(1, DateTimeUnit.DAY)).flatMap { AlarmCalculator.occurrencesOn(alarm, meals, it, zone) }
                } catch (e: DomainValidationException) {
                    continue
                }
                for ((mealDate, occurrence) in planned) {
                    if (mealDate !in period || occurrence.scheduledAt <= now) continue
                    val occKey = "occ:$key:$mealDate"
                    if (s.records.values.any { it.logicalKey == occKey }) continue
                    val recordId = derivedUuid(cmd.operationId, "record:$occKey")
                    if (recordId in s.fences) continue
                    val payload = SyncPayload.MedicationResult(
                        WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null, schedule.sid,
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
                p.copy(systemStatus = next, userResult = null), // schedule_id is carried over
            )
            s = s.withUpsert(event, r.logicalKey, r.meta, outbox = true)
            changed += r.recordId
        }
        return maintenanceResult(state, s, cmd.operationId, changed)
    }

    /**
     * A `약 먹음 / 약 안 먹음` notification action for a time slot (design §5.3). The targets are, per schedule alarm of
     * that slot, the occurrence scheduled closest to the fire time (within [MATCH_WINDOW]): a stored one (also of a
     * schedule deleted after the notification was shown), or for a running schedule that never materialized it (app not
     * opened that day) a new one. Only targets not answered yet get the result (Q2: an answer given in the app for one
     * schedule is never overwritten by the shared button); each is its own event, all in one transition. No generation
     * fence: the user answered that specific notification, whatever the screen showed.
     */
    fun recordAlarmResult(state: CareState, cmd: RecordAlarmResultCommand): Transition<MutationResult> {
        val meals = mealsOf(state)
        val slotTime = fixedSlotTime(cmd.slotKey)
        fun inSlot(a: AlarmSetting) = alarmKey(a) == cmd.slotKey || (slotTime != null && timeOfDayOrNull(a, meals) == slotTime)
        val nearbyStored = state.records.values
            .filter { r ->
                val p = r.payload as? SyncPayload.MedicationResult ?: return@filter false
                val m = r.meta ?: return@filter false
                val slotMatch = unprefixedAlarmKey(m.alarmKey) == cmd.slotKey ||
                    (slotTime != null && p.scheduledAt.instant.toLocalDateTime(TimeZone.of(m.zoneId)).time == slotTime)
                slotMatch && (p.scheduledAt.instant - cmd.firedAt).absoluteValue <= MATCH_WINDOW
            }
            .groupBy { it.meta!!.alarmKey }
            .mapValues { (_, rs) -> rs.minBy { ((it.payload as SyncPayload.MedicationResult).scheduledAt.instant - cmd.firedAt).absoluteValue } }
        var anyAlarm = nearbyStored.isNotEmpty()
        val fireDate = cmd.firedAt.toLocalDateTime(cmd.zone).date
        class NewDose(val sid: String?, val alarmKey: String, val mealDate: LocalDate, val scheduledAt: Instant)
        val toCreate = mutableListOf<NewDose>()
        for (schedule in storedSchedules(state).values) {
            // an orphan schedule id (alarms without their period after a merge) never rings, so it gets no new dose
            if (schedule.sid != null && schedule.period == null) continue
            for ((key, alarm) in schedule.alarms) {
                if (!inSlot(alarm)) continue
                anyAlarm = true
                if (key in nearbyStored) continue
                // a schedule saved or edited after the notification fired was never notified about it: no new dose (R2)
                if (!existedAt(state, schedule.sid, key, cmd.firedAt, ::inSlot)) continue
                val candidate = try {
                    listOf(fireDate.plus(-1, DateTimeUnit.DAY), fireDate, fireDate.plus(1, DateTimeUnit.DAY))
                        .flatMap { AlarmCalculator.occurrencesOn(alarm, meals, it, cmd.zone) }
                        .filter { schedule.period == null || it.first in schedule.period }
                        .map { it to (it.second.scheduledAt - cmd.firedAt).absoluteValue }
                        .filter { it.second <= MATCH_WINDOW }
                        .minByOrNull { it.second }?.first
                } catch (e: DomainValidationException) {
                    null
                } ?: continue
                val occKey = "occ:$key:${candidate.first}"
                if (state.records.values.any { it.logicalKey == occKey }) continue
                toCreate += NewDose(schedule.sid, key, candidate.first, candidate.second.scheduledAt)
            }
        }
        if (!anyAlarm) return reject(state, RejectionReason.RecordNotFound, "alarm_not_found")
        if (nearbyStored.isEmpty() && toCreate.isEmpty()) return reject(state, RejectionReason.RecordNotFound, "occurrence_not_found")
        val unanswered = nearbyStored.values.filter { (it.payload as SyncPayload.MedicationResult).systemStatus != SystemStatus.Responded }
            .sortedBy { it.recordId }
        if (unanswered.isEmpty() && toCreate.isEmpty()) {
            // every dose of the slot already has an answer: nothing is overwritten
            return Transition(state, MutationResult.Success(MutationReceipt(cmd.operationId, state.generation, emptyList())))
        }
        if (unanswered.any { it.revision >= MAX_REVISION }) return reject(state, RejectionReason.ValidationFailed, REVISION_EXHAUSTED)
        val at = WireTimestamp.parse("occurred_at", cmd.occurredAt.toString())
        var s = state
        val changed = mutableListOf<String>()
        var eventIndex = 0
        for (r in unanswered) {
            val current = r.payload as SyncPayload.MedicationResult
            val event = SyncEvent(
                derivedUuid(cmd.operationId, "event:${eventIndex++}"), r.recordId, r.revision + 1, Operation.Upsert, at,
                current.copy(systemStatus = SystemStatus.Responded, userResult = cmd.result), // schedule_id is carried over
            )
            s = s.withUpsert(event, r.logicalKey, r.meta, outbox = true)
            changed += r.recordId
        }
        var fenced = false
        for (d in toCreate) {
            val occKey = "occ:${d.alarmKey}:${d.mealDate}"
            val recordId = derivedUuid(cmd.operationId, "record:$occKey")
            if (recordId in s.fences) {
                fenced = true
                continue
            }
            val event = SyncEvent(
                derivedUuid(cmd.operationId, "event:${eventIndex++}"), recordId, 1, Operation.Upsert, at,
                SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", d.scheduledAt.toString()), SystemStatus.Responded, cmd.result, d.sid),
            )
            s = s.withUpsert(event, occKey, OccurrenceMeta(d.alarmKey, d.mealDate, cmd.zone.id), outbox = true)
            changed += recordId
        }
        if (changed.isEmpty() && fenced) return reject(state, RejectionReason.RecordTerminated, "record_terminated")
        return maintenanceResult(state, s, cmd.operationId, changed)
    }

    /**
     * One stored schedule: [sid] null = the original schedule. [period] null = no period record (the original schedule's
     * single-day contract, or an orphan schedule id after a merge). [no] is the display number (1 for the original
     * schedule, null for an orphan). [alarms] by logical key.
     */
    private class StoredSchedule(
        val sid: String?,
        val period: MedicationPeriod?,
        val no: Int?,
        val alarms: Map<String, AlarmSetting>,
    )

    /** Every schedule that has a period or an alarm record, the original schedule first, then by id. */
    private fun storedSchedules(state: CareState): Map<String?, StoredSchedule> {
        val periods = HashMap<String?, SyncPayload.MedicationPeriod>()
        val alarms = HashMap<String?, MutableMap<String, AlarmSetting>>()
        for (r in state.records.values.sortedBy { it.logicalKey ?: "" }) {
            when (val p = r.payload) {
                is SyncPayload.MedicationPeriod -> periods[p.scheduleId] = p
                is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> {
                    val setting = alarmSettingOf(p) ?: continue
                    val sid = scheduleIdOf(p)
                    alarms.getOrPut(sid) { linkedMapOf() }[r.logicalKey ?: (schedulePrefix(sid) + alarmKey(setting))] = setting
                }
                else -> Unit
            }
        }
        val ids = (periods.keys + alarms.keys).sortedBy { it ?: "" }
        val out = LinkedHashMap<String?, StoredSchedule>()
        for (sid in ids) {
            val p = periods[sid]
            out[sid] = StoredSchedule(
                sid,
                p?.let { MedicationPeriod(LocalDate.parse(it.startDate), it.endDate?.let(LocalDate::parse)) },
                if (sid == null) 1 else p?.scheduleNo,
                alarms[sid].orEmpty(),
            )
        }
        return out
    }

    /**
     * The schedule and its alarm already existed at [at], judged from the record history (a later edit of the schedule
     * does not undo it): the alarm record [alarmLogicalKey] has a version written at or before [at] whose payload was
     * in this slot ([inSlot]), and the period record of [sid], if there is one, has a version at or before [at].
     */
    private fun existedAt(state: CareState, sid: String?, alarmLogicalKey: String, at: Instant, inSlot: (AlarmSetting) -> Boolean): Boolean {
        fun versionAt(recordId: String) = state.history.filter { it.recordId == recordId && it.at <= at }.maxByOrNull { it.revision }
        val alarmRecords = state.records.values.filter { it.logicalKey == alarmLogicalKey }
        val alarmThen = alarmRecords.any { r -> versionAt(r.recordId)?.payload?.let(::alarmSettingOf)?.let(inSlot) == true }
        if (!alarmThen) return false
        val periodRecords = state.records.values.filter { val p = it.payload; p is SyncPayload.MedicationPeriod && p.scheduleId == sid }
        return periodRecords.all { versionAt(it.recordId) != null }
    }

    private fun mealsOf(state: CareState): Map<MealSlot, LocalTime> =
        state.records.values.mapNotNull { it.payload as? SyncPayload.MealTime }.associate { it.mealSlot to LocalTime.parse(it.localTime) }

    /** Running on [date]: no end date, or the end date is not before it (D7). */
    private fun isRunning(period: MedicationPeriod, date: LocalDate) = period.endDate == null || period.endDate >= date

    /** `HH:mm` of a fixed-time slot key (`alarm:fixed_time:HH:mm`), or null for another key. */
    private fun fixedSlotTime(slotKey: String): LocalTime? {
        val m = Regex("^alarm:fixed_time:([01][0-9]|2[0-3]):([0-5][0-9])$").matchEntire(slotKey) ?: return null
        return LocalTime(m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }

    /** The alarm key without its schedule prefix (`s:<id>:alarm:…` → `alarm:…`). */
    private fun unprefixedAlarmKey(key: String): String =
        if (key.startsWith("s:")) key.substringAfter(':').substringAfter(':') else key

    /** Local time of day an alarm rings (meal ± offset wraps around midnight); null when its meal time is missing. */
    private fun timeOfDayOrNull(alarm: AlarmSetting, meals: Map<MealSlot, LocalTime>): LocalTime? = when (alarm) {
        is AlarmSetting.Fixed -> alarm.localTime
        is AlarmSetting.Relative -> meals[alarm.mealSlot]?.let { meal ->
            val sign = if (alarm.alarmType == carefull.contract.AlarmType.BeforeMeal) -1 else 1
            val minutes = ((meal.hour * 60 + meal.minute + sign * alarm.offsetMinutes) % 1440 + 1440) % 1440
            LocalTime(minutes / 60, minutes % 60)
        }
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
        // A record never moves to another schedule (design §3.1, audit F3).
        if (current != null && payload != null && scheduleIdOf(payload) != scheduleIdOf(current.payload)) {
            return no(ApplySyncResult.ContractError("record_schedule_change"))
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
            is SyncPayload.MedicationPeriod -> schedulePrefix(p.scheduleId) + PERIOD_KEY to null
            is SyncPayload.MealTime -> "meal:${p.mealSlot.wire}" to null
            is SyncPayload.AlarmRelative, is SyncPayload.AlarmFixed -> (alarmSettingOf(p)?.let { schedulePrefix(scheduleIdOf(p)) + alarmKey(it) }) to null
            is SyncPayload.MedicationResult -> link(p)?.let { it.first to it.second } ?: (null to null)
        }

    /**
     * Links a dose result to the alarm (among [schedule]'s, of the result's own schedule only, so two schedules at the
     * same time never take each other's results) that puts an occurrence at exactly its scheduled time.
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
            Triple(schedulePrefix(scheduleIdOf(p)) + alarmKey(setting), setting, TimeZone.of(zone)) to scheduleIdOf(p)
        }
        return link@{ p ->
            for ((alarm, sid) in alarms) {
                if (sid != p.scheduleId) continue
                val (key, setting, zone) = alarm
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

    /**
     * The screen/planner projection. [today] (the app zone's date, from the adapter's clock) decides
     * [ScheduleView.ended]; adapters recompute it at app start/foreground even when the state did not change.
     */
    fun snapshot(state: CareState, today: LocalDate): CareSnapshot {
        val byKey = state.records.values.filter { it.logicalKey != null }.associateBy { it.logicalKey }
        val meals = mutableListOf<MealEntry>()
        val occurrences = mutableListOf<OccurrenceEntry>()
        val periods = HashMap<String?, SyncPayload.MedicationPeriod>()
        val alarms = HashMap<String?, MutableList<AlarmEntry>>()
        for (r in state.records.values.sortedBy { it.recordId }) {
            when (val p = r.payload) {
                is SyncPayload.MedicationPeriod -> periods[p.scheduleId] = p
                is SyncPayload.MealTime -> meals += MealEntry(r.recordId, p.mealSlot, LocalTime.parse(p.localTime), TimeZone.of(p.timeZone), r.revision)
                is SyncPayload.AlarmRelative -> alarms.getOrPut(p.scheduleId) { mutableListOf() } += AlarmEntry(
                    r.recordId, AlarmSetting.Relative(p.alarmType, p.mealSlot, p.offsetMinutes.toInt()), TimeZone.of(p.timeZone), r.revision,
                )
                is SyncPayload.AlarmFixed -> alarms.getOrPut(p.scheduleId) { mutableListOf() } +=
                    AlarmEntry(r.recordId, AlarmSetting.Fixed(LocalTime.parse(p.localTime)), TimeZone.of(p.timeZone), r.revision)
                is SyncPayload.MedicationResult -> occurrences += OccurrenceEntry(
                    r.recordId, p.scheduledAt.instant, TimeZone.of(r.meta?.zoneId ?: "UTC"), p.systemStatus, p.userResult, r.revision,
                    r.meta?.let { byKey[it.alarmKey]?.recordId }, r.meta?.mealDate, ScheduleId.of(p.scheduleId),
                )
            }
        }
        // A schedule of its own is listed only with its period record (no period = orphan alarms, never planned); the
        // original schedule also without one (single-day contract).
        val ids = periods.keys + (if (null in alarms) setOf(null) else emptySet())
        val schedules = ids.map { sid ->
            val p = periods[sid]
            val period = p?.let { MedicationPeriod(LocalDate.parse(it.startDate), it.endDate?.let(LocalDate::parse)) }
            ScheduleView(
                ScheduleId.of(sid), if (sid == null) 1 else p!!.scheduleNo!!, period, alarms[sid].orEmpty(),
                ended = period?.endDate?.let { it < today } ?: false,
            )
        }.sortedWith(compareBy<ScheduleView>({ it.no }, { it.id.wire ?: "" }))
        return CareSnapshot(state.generation, meals.sortedBy { it.slot.ordinal }, occurrences.sortedBy { it.scheduledAt }, schedules)
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private class Desired(val key: String, val payload: SyncPayload, val meta: OccurrenceMeta?)

    /**
     * The records a save wants for schedule [sid] (null = the original schedule; [no] its number, with [sid] only).
     * Meal times in the command are person-level records (`meal:<slot>`): written when given, never removed by a save.
     */
    private fun planSchedule(cmd: SaveScheduleCommand, sid: String?, no: Int?): List<Desired> {
        val zone = cmd.zone
        val out = mutableListOf<Desired>()
        val period = cmd.period
        val prefix = schedulePrefix(sid)
        if (period != null) {
            out += Desired(
                prefix + PERIOD_KEY,
                SyncPayload.MedicationPeriod(period.startDate.toString(), period.endDate?.toString(), zone.id, sid, if (sid == null) null else no),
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
            val key = prefix + alarmKey(alarm)
            val payload = when (alarm) {
                is AlarmSetting.Relative -> SyncPayload.AlarmRelative(alarm.alarmType, alarm.mealSlot, alarm.offsetMinutes.toLong(), zone.id, sid)
                is AlarmSetting.Fixed -> SyncPayload.AlarmFixed(formatTime(alarm.localTime), zone.id, sid)
            }
            out += Desired(key, payload, null)
            val planned = days.flatMap { AlarmCalculator.occurrencesOn(alarm, cmd.meals, it, zone) }
                .filter { (mealDate, occurrence) -> period == null || (mealDate in period && occurrence.scheduledAt > cmd.occurredAt) }
            for ((mealDate, occurrence) in planned) {
                out += Desired(
                    "occ:$key:$mealDate",
                    SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", occurrence.scheduledAt.toString()), SystemStatus.Scheduled, null, sid),
                    OccurrenceMeta(key, mealDate, zone.id),
                )
            }
        }
        return out
    }

    /**
     * Stable key of an alarm setting in the original schedule (`alarm:…`); also the notification slot key / request id
     * suffix. A schedule of its own prefixes it in its logical keys only (see [schedulePrefix]).
     */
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
        // Local invariant (audit F3): a record keeps its schedule for life; every result-update path copies it over.
        records[event.recordId]?.let { check(scheduleIdOf(it.payload) == scheduleIdOf(payload)) { "record_schedule_change" } }
        return copy(
            generation = generation + 1,
            records = records + (event.recordId to RecordCurrent(event.recordId, event.revision, payload, logicalKey, meta, event.occurredAt.instant)),
            history = history + HistoryEntry(event.recordId, event.revision, payload, DEVELOPER_FIXTURE_ACTOR, event.occurredAt.instant),
            eventReceipts = eventReceipts + (event.eventId to receiptOf(event)),
            outbox = if (outbox) this.outbox + event else this.outbox,
        )
    }
}
