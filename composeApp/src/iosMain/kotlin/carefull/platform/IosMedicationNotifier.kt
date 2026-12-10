package carefull.platform

import carefull.checkin.CheckinPlanner
import carefull.checkin.CheckinSignals
import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinStore
import carefull.checkin.CheckinWindow
import carefull.checkin.planSource
import carefull.contract.UserResult
import carefull.core.time.SystemAppClock
import carefull.app.RandomIdGenerator
import carefull.app.StorageOpenResult
import carefull.data.CareMaintenance
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.resultLabel
import carefull.feature.medication.alarm.AnsweredDose
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.MedicationSignals
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.NotificationPlanner
import carefull.feature.medication.alarm.NotificationTrigger
import carefull.feature.medication.alarm.PlannedNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSDateComponents
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSTimeZone
import platform.Foundation.timeZoneWithName
import carefull.auth.UserDefaultsPendingWithdrawal
import platform.Foundation.NSLog
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionAuthenticationRequired
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSettings
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** UNUserNotificationCenter-backed [MedicationNotifier]. Every request id starts with [NotificationPlanner.PREFIX]. */
object IosMedicationNotifier : MedicationNotifier {
    const val CATEGORY = "carefull.dose"
    const val ACTION_TAKEN = "carefull.dose.taken"
    const val ACTION_SKIPPED = "carefull.dose.skipped"
    const val ACTION_UNSURE = "carefull.dose.unsure"
    /** The request's alarm keys, `|`-joined ([NotificationPlanner.joinKeys]); one plain key on requests from before pill envelopes. */
    const val USER_INFO_ALARM_KEY = "alarmKey"

    /** Dose requests of two or more envelopes at one minute: no buttons, a tap opens "오늘 드실 약" (T2-Q1). */
    const val MERGED_CATEGORY = "carefull.dose.merged"

    private val center get() = UNUserNotificationCenter.currentNotificationCenter()

    /**
     * Registers the `약 먹음 / 약 안 먹음 / 기억이 안남` category (words from [resultLabel], 현 2026-12-06). Actions require an unlocked device (authenticationRequired): the
     * database key is a `WhenUnlockedThisDeviceOnly` Keychain item, so a locked phone could not record the answer.
     */
    fun registerCategories() {
        val taken = UNNotificationAction.actionWithIdentifier(ACTION_TAKEN, resultLabel(UserResult.Taken), UNNotificationActionOptionAuthenticationRequired)
        val skipped = UNNotificationAction.actionWithIdentifier(ACTION_SKIPPED, resultLabel(UserResult.Skipped), UNNotificationActionOptionAuthenticationRequired)
        val unsure = UNNotificationAction.actionWithIdentifier(ACTION_UNSURE, resultLabel(UserResult.Unsure), UNNotificationActionOptionAuthenticationRequired)
        val category = UNNotificationCategory.categoryWithIdentifier(CATEGORY, listOf(taken, skipped, unsure), emptyList<Any>(), UNNotificationCategoryOptionNone)
        // The check-in notification has no action buttons: a tap opens its question (CheckinSignals).
        val checkin = UNNotificationCategory.categoryWithIdentifier(CheckinPlanner.CATEGORY, emptyList<Any>(), emptyList<Any>(), UNNotificationCategoryOptionNone)
        val merged = UNNotificationCategory.categoryWithIdentifier(MERGED_CATEGORY, emptyList<Any>(), emptyList<Any>(), UNNotificationCategoryOptionNone)
        center.setNotificationCategories(setOf(category, checkin, merged))
    }

    override suspend fun permission(): NotificationPermission = suspendCancellableCoroutine { cont ->
        center.getNotificationSettingsWithCompletionHandler { settings: UNNotificationSettings? ->
            cont.resume(
                when (settings?.authorizationStatus) {
                    UNAuthorizationStatusAuthorized, UNAuthorizationStatusProvisional, UNAuthorizationStatusEphemeral -> NotificationPermission.Granted
                    UNAuthorizationStatusDenied -> NotificationPermission.Denied
                    UNAuthorizationStatusNotDetermined -> NotificationPermission.NotDetermined
                    else -> NotificationPermission.NotDetermined
                },
            )
        }
    }

    override suspend fun requestPermission(): NotificationPermission {
        if (permission() != NotificationPermission.NotDetermined) return permission()
        suspendCancellableCoroutine { cont ->
            center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { _, _ ->
                cont.resume(Unit)
            }
        }
        return permission()
    }

    override suspend fun removeDelivered() = removeDeliveredWithPrefix(NotificationPlanner.PREFIX)

    override suspend fun removeDeliveredWithPrefix(prefix: String) {
        val delivered: List<String> = suspendCancellableCoroutine { cont ->
            center.getDeliveredNotificationsWithCompletionHandler { list ->
                cont.resume(list.orEmpty().mapNotNull { (it as? UNNotification)?.request?.identifier }.filter { it.startsWith(prefix) })
            }
        }
        if (delivered.isNotEmpty()) center.removeDeliveredNotificationsWithIdentifiers(delivered)
    }

    override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) {
        if (answered.isEmpty()) return
        removeDeliveredWhere { keys, firedAtMs -> NotificationPlanner.allAnswered(keys, firedAtMs, answered, ANSWERED_MATCH_MS) }
    }

    override suspend fun removeDeliveredForKeys(alarmKeys: Set<String>) {
        if (alarmKeys.isEmpty()) return
        removeDeliveredWhere { keys, _ -> NotificationPlanner.namesOnly(keys, alarmKeys) }
    }

    /** Delivered dose notifications (new `carefull.dose.` and old `carefull.alarm.` ids) whose keys match [remove]. */
    private suspend fun removeDeliveredWhere(remove: (keys: List<String>, firedAtMs: Long) -> Boolean) {
        val toRemove: List<String> = suspendCancellableCoroutine { cont ->
            center.getDeliveredNotificationsWithCompletionHandler { list ->
                cont.resume(
                    list.orEmpty().mapNotNull { it as? UNNotification }.filter { n ->
                        val request = n.request
                        val id = request.identifier
                        if (!id.startsWith(NotificationPlanner.DOSE_PREFIX) && !id.startsWith(NotificationPlanner.ALARM_PREFIX)) return@filter false
                        val keys = keysOf(request.content.userInfo[USER_INFO_ALARM_KEY] as? String, id)
                        remove(keys, (n.date.timeIntervalSince1970 * 1000).toLong())
                    }.map { it.request.identifier },
                )
            }
        }
        if (toRemove.isNotEmpty()) center.removeDeliveredNotificationsWithIdentifiers(toRemove)
    }

    /** A request's alarm keys: the userInfo list, or (an old request without one) the key in its id. */
    internal fun keysOf(userInfoKeys: String?, requestId: String): List<String> =
        userInfoKeys?.let(NotificationPlanner::splitKeys)?.takeIf { it.isNotEmpty() } ?: listOfNotNull(NotificationPlanner.alarmKeyOf(requestId))

    /** A delivered notification belongs to a dose when it fired within this of the dose's time (3 hours, like no-response). */
    private const val ANSWERED_MATCH_MS = 3 * 60 * 60 * 1000L

    override suspend fun replaceAll(plan: List<PlannedNotification>) {
        val pending: List<String> = suspendCancellableCoroutine { cont ->
            center.getPendingNotificationRequestsWithCompletionHandler { list ->
                cont.resume(list.orEmpty().mapNotNull { (it as? UNNotificationRequest)?.identifier }.filter { it.startsWith(NotificationPlanner.PREFIX) })
            }
        }
        if (pending.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(pending)
        for (p in plan) {
            val error: String? = suspendCancellableCoroutine { cont ->
                center.addNotificationRequest(request(p)) { e -> cont.resume(e?.localizedDescription) }
            }
            // Never pass a Kotlin String as an NSLog vararg (%@): it is not an NSString and crashes the app.
            if (error != null) NSLog("MED_ALARM add_failed id_kind=" + if (p.alarmKeys.isNotEmpty()) "dose" else "notice")
        }
    }

    private fun request(p: PlannedNotification): UNNotificationRequest {
        val content = UNMutableNotificationContent().apply {
            setTitle(p.title)
            setBody(p.body)
            setSound(UNNotificationSound.defaultSound())
            // a dose request of one envelope has the buttons, a merged one none; any other request names its own (check-in)
            val dose = p.alarmKeys.isNotEmpty()
            (p.category ?: if (dose) (if (p.answerable) CATEGORY else MERGED_CATEGORY) else null)?.let { setCategoryIdentifier(it) }
            if (dose) setUserInfo(mapOf<Any?, Any?>(USER_INFO_ALARM_KEY to NotificationPlanner.joinKeys(p.alarmKeys)))
        }
        val components = NSDateComponents()
        // A check-in is asked in the Asia/Seoul day (its window and day records are), so its time is read in that zone
        // whatever the device zone is. Dose alarms keep the device's local time as before.
        if (p.category == CheckinPlanner.CATEGORY) components.timeZone = NSTimeZone.timeZoneWithName(CheckinWindow.SEOUL.id)
        when (val t = p.trigger) {
            is NotificationTrigger.Daily -> {
                components.hour = t.time.hour.toLong()
                components.minute = t.time.minute.toLong()
            }
            is NotificationTrigger.Once -> {
                components.year = t.at.year.toLong()
                components.month = t.at.month.ordinal.toLong() + 1
                components.day = t.at.day.toLong()
                components.hour = t.at.hour.toLong()
                components.minute = t.at.minute.toLong()
            }
        }
        val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(components, repeats = p.trigger is NotificationTrigger.Daily)
        return UNNotificationRequest.requestWithIdentifier(p.id, content, trigger)
    }

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenNotificationSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }
}

/**
 * Called from the Swift app delegate (UNUserNotificationCenterDelegate). Records `약 먹음 / 약 안 먹음 / 기억이 안남` through the same
 * process-wide encrypted store the screens use, then calls [completion] on the main thread. A plain tap opens the
 * medication screen.
 */
@OptIn(ExperimentalTime::class)
object MedicationNotificationBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** At launch (before the first notification can be delivered to the app): categories for the action buttons. */
    fun install() = IosMedicationNotifier.registerCategories()

    fun appBecameActive() = MedicationSignals.appBecameActive()

    /** The scene went to the background: the envelope flow lets go of the photo (D-11). */
    fun appEnteredBackground() = carefull.feature.medication.envelope.EnvelopeSignals.appStopped()

    fun handleResponse(
        actionIdentifier: String,
        alarmKey: String?,
        requestIdentifier: String,
        firedAtEpochSeconds: Double,
        namespace: String?,
        completion: () -> Unit,
    ) {
        val result = when (actionIdentifier) {
            IosMedicationNotifier.ACTION_TAKEN -> UserResult.Taken
            IosMedicationNotifier.ACTION_SKIPPED -> UserResult.Skipped
            IosMedicationNotifier.ACTION_UNSURE -> UserResult.Unsure
            else -> null
        }
        if (result == null) {
            // A check-in request id (`carefull.checkin.<slot>`) opens that question; every other Carefull request the doses.
            val checkinSlot = CheckinSlot.fromNotificationId(requestIdentifier)
            if (checkinSlot != null) CheckinSignals.requestOpenCheckin(checkinSlot)
            else if (requestIdentifier.startsWith(NotificationPlanner.PREFIX)) MedicationSignals.requestOpenMedication()
            completion()
            return
        }
        val keys = IosMedicationNotifier.keysOf(alarmKey, requestIdentifier)
        if (withdrawalBlocksActions(namespace)) {
            NSLog("MED_ALARM action_ignored withdrawal_pending")
            completion()
            return
        }
        scope.launch {
            try {
                if (keys.isNotEmpty()) record(keys, Instant.fromEpochMilliseconds((firedAtEpochSeconds * 1000).toLong()), result, namespace)
            } catch (e: Exception) {
                NSLog("MED_ALARM action_failed kind=" + (e::class.simpleName ?: "unknown"))
            } finally {
                completion()
            }
        }
    }

    /**
     * No 복용함/건너뜀 result is written once a withdrawal has started: the flag is set before `DELETE /v1/me` and
     * cleared only after the device erase finished (review round 6 residual note). A write already past the second
     * check when the erase starts is not blocked (window: one store write).
     */
    internal fun withdrawalBlocksActions(namespace: String?): Boolean = UserDefaultsPendingWithdrawal(namespace).isPending()

    private suspend fun record(alarmKeys: List<String>, firedAt: Instant, result: UserResult, namespace: String?) {
        val lease = IosStorage.lease(namespace, null)
        try {
            val opened = withContext(Dispatchers.Default) { lease.get() }
            // checked again after the (slow) open: a withdrawal may have started meanwhile
            if (withdrawalBlocksActions(namespace)) {
                NSLog("MED_ALARM action_ignored withdrawal_pending")
                return
            }
            when (opened) {
                is StorageOpenResult.Ready -> MedicationAlarmCoordinator(
                    opened.repository, opened.repository as? CareMaintenance, IosMedicationNotifier, SystemAppClock(), RandomIdGenerator,
                    log = { NSLog(it.replace("%", "%%")) },
                    // the saved check-in settings: rebuilding the requests after a dose answer must not drop them
                    checkin = (opened.repository as? CheckinStore)?.planSource(),
                ).onNotificationAction(alarmKeys, firedAt, result)
                is StorageOpenResult.Unavailable -> NSLog("MED_ALARM action_store_unavailable")
            }
        } finally {
            IosStorage.release(lease)
        }
    }
}
