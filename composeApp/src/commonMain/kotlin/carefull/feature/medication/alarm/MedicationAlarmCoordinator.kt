package carefull.feature.medication.alarm

import carefull.contract.UserResult
import carefull.core.time.AppClock
import carefull.data.CareMaintenance
import carefull.data.CareRepository
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.feature.medication.IdGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Keeps stored occurrences and the platform's notification requests in step with the saved schedule:
 * on app start/foreground ([sync]), after a save ([afterSave], which also asks for permission the first time) and on
 * a notification action ([onNotificationAction]). Storage is the source of truth; requests are always rebuilt from it.
 */
@OptIn(ExperimentalTime::class)
class MedicationAlarmCoordinator(
    private val repository: CareRepository,
    private val maintenance: CareMaintenance?,
    private val notifier: MedicationNotifier,
    private val clock: AppClock,
    private val ids: IdGenerator,
    private val zone: TimeZone = TimeZone.of("Asia/Seoul"),
    private val log: (String) -> Unit = {},
    /** The check-in settings in use (plan §1); null: no check-in notifications. Merged into the one plan below. */
    private val checkin: (suspend () -> carefull.checkin.CheckinSettings)? = null,
) {
    private val mutex = Mutex()

    suspend fun sync(): NotificationPermission = run(ask = false)

    /** After the user saved alarms: the right moment to ask for notification permission (MVP §6.2). */
    suspend fun afterSave(): NotificationPermission = run(ask = true)

    /** The user switched a check-in on: asks for notification permission the first time, then rebuilds the requests. */
    suspend fun afterCheckinChange(): NotificationPermission = run(ask = false, askForCheckin = true)

    /**
     * Logout: no check-in request stays pending or delivered (the dose requests are rebuilt as they were). Check-ins are
     * planned again at the next signed-in [sync].
     */
    suspend fun removeCheckins() = mutex.withLock {
        notifier.replaceAll(NotificationPlanner.plan(repository.observeSnapshot().first(), clock.now(), zone))
        notifier.removeDeliveredWithPrefix(carefull.checkin.CheckinPlanner.ID_PREFIX)
    }

    fun openSettings() = notifier.openSettings()

    /**
     * A schedule was deleted: its pending requests leave with the rebuilt plan, and the already delivered notifications of
     * the slots only that schedule had ([slotKeys], from [NotificationPlanner.exclusiveSlotKeys] before the delete) are
     * removed from the lock screen. A slot another schedule still has keeps its notification.
     */
    suspend fun afterScheduleDeleted(slotKeys: Set<String>): NotificationPermission {
        val permission = run(ask = false)
        mutex.withLock {
            // a request id is "carefull.alarm.<slot key>[.<date>[.f<k>]]" and a slot key has a fixed width
            for (key in slotKeys) notifier.removeDeliveredWithPrefix(NotificationPlanner.ALARM_PREFIX + key)
        }
        return permission
    }

    suspend fun onNotificationAction(alarmKey: String, firedAt: Instant, result: UserResult): MutationResult? {
        val r = maintenance?.recordAlarmResult(RecordAlarmResultCommand(ids.newId(), clock.now(), alarmKey, firedAt, zone, result))
        log("MED_ALARM action result=${result.wire} outcome=${r?.let { if (it is MutationResult.Success) "ok" else "rejected" } ?: "no_store"}")
        run(ask = false)
        return r
    }

    private suspend fun run(ask: Boolean, askForCheckin: Boolean = false): NotificationPermission = mutex.withLock {
        val permission = if (askForCheckin || (ask && repository.observeSnapshot().first().schedules.any { !it.ended && it.alarms.isNotEmpty() })) notifier.requestPermission() else notifier.permission()
        val allowed = when (permission) {
            NotificationPermission.Granted -> true
            NotificationPermission.Denied -> false
            NotificationPermission.NotDetermined -> null
        }
        maintenance?.refreshOccurrences(RefreshOccurrencesCommand(ids.newId(), clock.now(), zone, allowed))
        // One list for replaceAll (it removes every `carefull.` request): doses and check-ins must not erase each other.
        val checkinPlan = try {
            checkin?.let { carefull.checkin.CheckinPlanner.plan(it()) }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val plan = NotificationPlanner.plan(repository.observeSnapshot().first(), clock.now(), zone) + checkinPlan
        notifier.replaceAll(plan)
        // A dose that has an answer leaves the lock screen too (its follow-ups are already gone from the plan).
        notifier.removeDeliveredFor(NotificationPlanner.answeredDoses(repository.observeSnapshot().first(), clock.now(), zone))
        log("MED_ALARM sync permission=$permission requests=${plan.size}")
        permission
    }
}
