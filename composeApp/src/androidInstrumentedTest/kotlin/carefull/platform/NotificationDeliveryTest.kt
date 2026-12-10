package carefull.platform

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import carefull.checkin.CheckinPlanner
import carefull.feature.medication.alarm.NotificationTrigger
import carefull.feature.medication.alarm.PlannedNotification
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A fired request becomes a notification: dose requests carry the three answer buttons, check-ins none. */
class NotificationDeliveryTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifier = AndroidMedicationNotifier(context)

    @Before
    fun grantNotifications() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun clean() = runBlocking {
        notifier.replaceAll(emptyList())
        notifier.removeDelivered()
    }

    private fun fire(id: String) {
        AlarmFiredReceiver().onReceive(
            context,
            Intent(AlarmFiredReceiver.ACTION).setData(Uri.Builder().scheme("carefull").authority("alarm").appendPath(id).build()),
        )
    }

    @Test
    fun doseNotificationHasThreeButtonsAndADailyRequestStaysArmed() = runBlocking {
        val id = "carefull.alarm.test.daily"
        notifier.replaceAll(listOf(PlannedNotification(id, NotificationTrigger.Daily(LocalTime(3, 0)), "복약 알림", "약 드실 시간이에요", listOf("test"), true)))
        fire(id)
        val n = manager.activeNotifications.single { it.tag == id }
        assertEquals(listOf("약 먹음", "약 안 먹음", "기억이 안남"), n.notification.actions.map { it.title.toString() })
        assertEquals("복약 알림", n.notification.extras.getString("android.title"))
        // a daily request is armed again for its next day
        assertNotNull(context.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock)
        // the delivered notification can be removed (what marking the dose does)
        notifier.removeDeliveredWithPrefix("carefull.alarm.")
        // the system removes it asynchronously
        val until = System.currentTimeMillis() + 5_000
        while (manager.activeNotifications.any { it.tag == id } && System.currentTimeMillis() < until) Thread.sleep(100)
        assertNull(manager.activeNotifications.firstOrNull { it.tag == id })
    }

    @Test
    fun checkinNotificationHasNoButtonsAndAOneShotLeavesThePlanAfterFiring() = runBlocking {
        val id = "carefull.checkin.morning"
        val once = "carefull.alarm.test.once"
        notifier.replaceAll(
            listOf(
                PlannedNotification(id, NotificationTrigger.Daily(LocalTime(3, 0)), "몸 상태", "오늘 몸은 어떠세요?", category = CheckinPlanner.CATEGORY),
                PlannedNotification(once, NotificationTrigger.Once(kotlinx.datetime.LocalDateTime(2099, 1, 1, 3, 0)), "t", "b", listOf("k"), true),
            ),
        )
        fire(id)
        val n = manager.activeNotifications.single { it.tag == id }
        assertNull(n.notification.actions)
        fire(once)
        assertNull(NotificationScheduler.find(context, once))
        assertNotNull(NotificationScheduler.find(context, id))
    }
}
