package carefull.feature.medication.alarm

import carefull.contract.UserResult
import carefull.core.time.AppClock
import carefull.data.CareMaintenance
import carefull.data.CareRepository
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.feature.medication.IdGenerator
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
) {
    private val mutex = Mutex()

    suspend fun sync(): NotificationPermission = run(ask = false)

    /** After the user saved alarms: the right moment to ask for notification permission (MVP §6.2). */
    suspend fun afterSave(): NotificationPermission = run(ask = true)

    fun openSettings() = notifier.openSettings()

    suspend fun onNotificationAction(alarmKey: String, firedAt: Instant, result: UserResult): MutationResult? {
        val r = maintenance?.recordAlarmResult(RecordAlarmResultCommand(ids.newId(), clock.now(), alarmKey, firedAt, zone, result))
        log("MED_ALARM action result=${result.wire} outcome=${r?.let { if (it is MutationResult.Success) "ok" else "rejected" } ?: "no_store"}")
        run(ask = false)
        return r
    }

    private suspend fun run(ask: Boolean): NotificationPermission = mutex.withLock {
        val permission = if (ask && repository.observeSnapshot().first().alarms.isNotEmpty()) notifier.requestPermission() else notifier.permission()
        val allowed = when (permission) {
            NotificationPermission.Granted -> true
            NotificationPermission.Denied -> false
            NotificationPermission.NotDetermined -> null
        }
        maintenance?.refreshOccurrences(RefreshOccurrencesCommand(ids.newId(), clock.now(), zone, allowed))
        val plan = NotificationPlanner.plan(repository.observeSnapshot().first(), clock.now(), zone)
        notifier.replaceAll(plan)
        // A dose that has an answer leaves the lock screen too (its follow-ups are already gone from the plan).
        notifier.removeDeliveredFor(NotificationPlanner.answeredDoses(repository.observeSnapshot().first(), clock.now(), zone))
        log("MED_ALARM sync permission=$permission requests=${plan.size}")
        permission
    }
}
