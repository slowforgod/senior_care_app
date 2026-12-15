package carefull.platform

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import carefull.MainActivity
import carefull.checkin.CheckinPlanner
import carefull.contract.UserResult
import carefull.feature.medication.alarm.AnsweredDose
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.NotificationPlanner
import carefull.feature.medication.alarm.NotificationTrigger
import carefull.feature.medication.alarm.PlanCodec
import carefull.feature.medication.alarm.PlanSchedule
import carefull.feature.medication.alarm.PlannedNotification
import carefull.feature.medication.resultLabel
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Local notifications on Android (the iOS `IosMedicationNotifier` counterpart). The planned requests are kept in the
 * app's private preferences and armed one exact moment at a time with `AlarmManager.setAlarmClock` (exact, works in
 * Doze; needs USE_EXACT_ALARM, else it falls back to an inexact alarm; the system shows its alarm icon). A repeating (`Daily`) request is armed again
 * each time it fires. Every request id starts with [NotificationPlanner.PREFIX]; the id is the notification's tag.
 *
 * Boot, time and zone changes re-arm from the stored plan ([RescheduleReceiver]). Text is generic: never a disease name
 * or a medicine (MVP §6.2).
 */
@OptIn(ExperimentalTime::class)
class AndroidMedicationNotifier(context: Context) : MedicationNotifier {
    private val context: Context = context.applicationContext

    override suspend fun permission(): NotificationPermission = currentPermission(context)

    override suspend fun requestPermission(): NotificationPermission {
        val now = currentPermission(context)
        val mayPrompt = AndroidPermissions.notificationsNeedPrompt &&
            (now == NotificationPermission.NotDetermined || (now == NotificationPermission.Denied && AndroidHost.shouldAskAgain(AndroidPermissions.NOTIFICATIONS)))
        if (mayPrompt) {
            AndroidPermissions.markAsked(context, AndroidPermissions.NOTIFICATIONS)
            AndroidHost.request(AndroidPermissions.NOTIFICATIONS)
        }
        return currentPermission(context)
    }

    override suspend fun replaceAll(plan: List<PlannedNotification>) {
        NotificationScheduler.replaceAll(context, plan)
    }

    override suspend fun removeDelivered() = removeDeliveredWithPrefix(NotificationPlanner.PREFIX)

    override suspend fun removeDeliveredWithPrefix(prefix: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag.startsWith(prefix)) manager.cancel(tag, NotificationDelivery.NOTIFICATION_ID)
        }
    }

    override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) {
        if (answered.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (!tag.startsWith(NotificationPlanner.ALARM_PREFIX)) continue
            val key = n.notification.extras.getString(NotificationDelivery.EXTRA_ALARM_KEY) ?: NotificationPlanner.alarmKeyOf(tag)
            if (answered.any { it.alarmKey == key && abs(it.scheduledAt.toEpochMilliseconds() - n.postTime) <= ANSWERED_MATCH_MS }) {
                manager.cancel(tag, NotificationDelivery.NOTIFICATION_ID)
            }
        }
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    companion object {
        /** A delivered notification belongs to a dose when it fired within this of the dose's time (3 hours, like no-response). */
        private const val ANSWERED_MATCH_MS = 3 * 60 * 60 * 1000L

        fun currentPermission(context: Context): NotificationPermission {
            if (NotificationManagerCompat.from(context).areNotificationsEnabled()) return NotificationPermission.Granted
            val asked = AndroidPermissions.asked(context, AndroidPermissions.NOTIFICATIONS)
            return if (AndroidPermissions.notificationsNeedPrompt && !asked) NotificationPermission.NotDetermined else NotificationPermission.Denied
        }
    }
}

/** Arms and re-arms the stored plan. All calls are serialized by one lock (a receiver and the app may both call). */
@OptIn(ExperimentalTime::class)
internal object NotificationScheduler {
    private const val PREFS = "carefull_notification_plan"
    private const val KEY_PLAN = "plan"
    private val lock = Any()

    fun replaceAll(context: Context, plan: List<PlannedNotification>) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        cancelAll(context, load(prefs))
        prefs.edit().putString(KEY_PLAN, PlanCodec.encode(plan)).commit()
        armAll(context, plan, now())
    }

    /** After a reboot, an update or a clock/zone change: arms what the stored plan still has ahead. */
    fun rearm(context: Context) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val plan = load(prefs)
        cancelAll(context, plan)
        armAll(context, plan, now())
    }

    fun find(context: Context, id: String): PlannedNotification? = synchronized(lock) {
        load(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).firstOrNull { it.id == id }
    }

    /** A request has fired: a daily one is armed for its next day, a one-shot leaves the stored plan. */
    fun fired(context: Context, p: PlannedNotification) = synchronized(lock) {
        when (p.trigger) {
            is NotificationTrigger.Daily -> arm(context, p, now())
            is NotificationTrigger.Once -> {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_PLAN, PlanCodec.encode(load(prefs).filter { it.id != p.id })).commit()
            }
        }
    }

    private fun load(prefs: android.content.SharedPreferences): List<PlannedNotification> =
        prefs.getString(KEY_PLAN, null)?.let { PlanCodec.decode(it) }.orEmpty()

    private fun now(): Instant = Instant.fromEpochMilliseconds(System.currentTimeMillis())

    private fun armAll(context: Context, plan: List<PlannedNotification>, now: Instant) {
        for (p in plan) arm(context, p, now)
    }

    private fun arm(context: Context, p: PlannedNotification, now: Instant) {
        val at = PlanSchedule.nextFire(p, now, TimeZone.currentSystemDefault()) ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pending = fire(context, p.id, create = true)!!
        try {
            // Android 12+ lets the user withdraw exact alarms: then fall back (SecurityException is the other path)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) throw SecurityException("exact alarms not allowed")
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilliseconds(), show), pending)
        } catch (e: SecurityException) {
            // exact alarms refused on this device: still reminded, possibly a few minutes late
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(), pending)
        }
    }

    private fun cancelAll(context: Context, plan: List<PlannedNotification>) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        for (p in plan) fire(context, p.id, create = false)?.let { alarms.cancel(it); it.cancel() }
    }

    /** The broadcast that fires request [id]; the id is in the data URI so every request has its own PendingIntent. */
    private fun fire(context: Context, id: String, create: Boolean): PendingIntent? {
        val intent = Intent(context, AlarmFiredReceiver::class.java)
            .setAction(AlarmFiredReceiver.ACTION)
            .setData(Uri.Builder().scheme("carefull").authority("alarm").appendPath(id).build())
        val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }
}

/** Builds and shows one notification (channels, the dose action buttons, the tap that opens the app). */
internal object NotificationDelivery {
    const val NOTIFICATION_ID = 1
    const val CHANNEL_DOSE = "carefull_dose"
    /** v2: high importance (pops up on screen). A channel's importance cannot change once made, hence the new id. */
    const val CHANNEL_CHECKIN = "carefull_checkin_v2"
    private const val CHANNEL_CHECKIN_OLD = "carefull_checkin"
    const val EXTRA_ALARM_KEY = "carefull.alarm_key"
    const val EXTRA_REQUEST_ID = "carefull.request_id"
    const val EXTRA_FIRED_AT = "carefull.fired_at"
    const val ACTION_TAKEN = "carefull.dose.taken"
    const val ACTION_SKIPPED = "carefull.dose.skipped"
    const val ACTION_UNSURE = "carefull.dose.unsure"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_DOSE, "복약 알림", NotificationManager.IMPORTANCE_HIGH))
        manager.deleteNotificationChannel(CHANNEL_CHECKIN_OLD)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_CHECKIN, "하루 확인", NotificationManager.IMPORTANCE_HIGH))
    }

    fun show(context: Context, p: PlannedNotification) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ensureChannels(context)
        val isCheckin = p.category == CheckinPlanner.CATEGORY
        val firedAt = System.currentTimeMillis()
        val open = PendingIntent.getActivity(
            context, p.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .setData(Uri.Builder().scheme("carefull").authority("open").appendPath(p.id).build())
                .putExtra(EXTRA_REQUEST_ID, p.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, if (isCheckin) CHANNEL_CHECKIN else CHANNEL_DOSE)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(p.title)
            .setContentText(p.body)
            .setCategory(if (isCheckin) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addExtras(android.os.Bundle().apply { p.alarmKey?.let { putString(EXTRA_ALARM_KEY, it) } })
        if (p.alarmKey != null) {
            builder.addAction(action(context, p, firedAt, ACTION_TAKEN, resultLabel(UserResult.Taken)))
            builder.addAction(action(context, p, firedAt, ACTION_SKIPPED, resultLabel(UserResult.Skipped)))
            builder.addAction(action(context, p, firedAt, ACTION_UNSURE, resultLabel(UserResult.Unsure)))
        }
        // A pending, not yet answered dose notification of the same request is replaced, never duplicated.
        NotificationManagerCompat.from(context).notify(p.id, NOTIFICATION_ID, builder.build())
    }

    /** Actions need an unlocked device (Android 12+), like the iOS `authenticationRequired` option. */
    private fun action(context: Context, p: PlannedNotification, firedAt: Long, action: String, label: String): NotificationCompat.Action {
        val intent = Intent(context, DoseActionReceiver::class.java)
            .setAction(action)
            .setData(Uri.Builder().scheme("carefull").authority("dose").appendPath(p.id).appendPath(action).build())
            .putExtra(EXTRA_REQUEST_ID, p.id)
            .putExtra(EXTRA_ALARM_KEY, p.alarmKey)
            .putExtra(EXTRA_FIRED_AT, firedAt)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Action.Builder(0, label, pending)
            .setAuthenticationRequired(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            .build()
    }
}
