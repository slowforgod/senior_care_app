package carefull.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import carefull.app.RandomIdGenerator
import carefull.app.StorageOpenResult
import carefull.auth.SharedPrefsPendingWithdrawal
import carefull.checkin.CheckinStore
import carefull.checkin.planSource
import carefull.contract.UserResult
import carefull.core.time.SystemAppClock
import carefull.data.CareMaintenance
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.NotificationPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The exact alarm of one planned request fired: shows it and arms the next one of a daily request. */
class AlarmFiredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val p = NotificationScheduler.find(context, id) ?: return
        NotificationDelivery.show(context, p)
        NotificationScheduler.fired(context, p)
    }

    companion object {
        const val ACTION = "carefull.alarm.fired"
    }
}

/** Boot, app update, clock or zone change: the stored plan is armed again (alarms do not survive a reboot). */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NotificationScheduler.rearm(context)
    }
}

/**
 * A button of a dose notification (`약 먹음 / 약 안 먹음 / 기억이 안남`): records the answer through the same encrypted store
 * the screens use, then rebuilds the requests (which drops this dose's follow-ups) and removes the notification.
 * No answer is written once a withdrawal has started (the flag is set before `DELETE /v1/me`).
 */
@OptIn(ExperimentalTime::class)
class DoseActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = when (intent.action) {
            NotificationDelivery.ACTION_TAKEN -> UserResult.Taken
            NotificationDelivery.ACTION_SKIPPED -> UserResult.Skipped
            NotificationDelivery.ACTION_UNSURE -> UserResult.Unsure
            else -> return
        }
        val app = context.applicationContext
        val requestId = intent.getStringExtra(NotificationDelivery.EXTRA_REQUEST_ID) ?: return
        val keys = NotificationDelivery.keysOf(
            intent.getStringArrayExtra(NotificationDelivery.EXTRA_ALARM_KEYS), intent.getStringExtra(NotificationDelivery.EXTRA_ALARM_KEY), requestId,
        ).ifEmpty { return }
        val firedAt = Instant.fromEpochMilliseconds(intent.getLongExtra(NotificationDelivery.EXTRA_FIRED_AT, System.currentTimeMillis()))
        val pending = goAsync()
        scope.launch {
            try {
                if (SharedPrefsPendingWithdrawal(app, null).isPending()) return@launch
                record(app, keys, firedAt, result)
                app.getSystemService(NotificationManager::class.java).cancel(requestId, NotificationDelivery.NOTIFICATION_ID)
            } catch (e: Exception) {
                android.util.Log.w("CarefullAlarm", "action failed kind=" + e::class.simpleName)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun record(context: Context, alarmKeys: List<String>, firedAt: Instant, result: UserResult) {
        val lease = AndroidStorage.lease(context, null, null)
        try {
            val opened = withContext(Dispatchers.IO) { lease.get() }
            // checked again after the (slow) open: a withdrawal may have started meanwhile
            if (SharedPrefsPendingWithdrawal(context, null).isPending()) return
            if (opened is StorageOpenResult.Ready) {
                MedicationAlarmCoordinator(
                    opened.repository, opened.repository as? CareMaintenance, AndroidMedicationNotifier(context), SystemAppClock(), RandomIdGenerator,
                    log = { android.util.Log.i("CarefullAlarm", it) },
                    checkin = (opened.repository as? CheckinStore)?.planSource(),
                ).onNotificationAction(alarmKeys, firedAt, result)
            }
        } finally {
            AndroidStorage.release(lease)
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
