package carefull.platform

import android.app.AlarmManager
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import carefull.feature.medication.alarm.NotificationTrigger
import carefull.feature.medication.alarm.PlannedNotification
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime

/** Notification requests are armed as exact alarms and are cleared again by the next plan. */
@OptIn(ExperimentalTime::class)
class AndroidMedicationNotifierTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val notifier = AndroidMedicationNotifier(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    @After
    fun clean() = runBlocking { notifier.replaceAll(emptyList()) }

    @Test
    fun aOneShotIsArmedAtItsMomentAndAnEmptyPlanRemovesIt() = runBlocking {
        val zone = TimeZone.currentSystemDefault()
        val at = Clock.System.now() + 30.minutes
        val local = at.toLocalDateTime(zone)
        notifier.replaceAll(
            listOf(PlannedNotification("carefull.alarm.test.once", NotificationTrigger.Once(local), "t", "b", listOf("test"), true)),
        )
        val next = alarms.nextAlarmClock
        assertNotNull(next)
        // wall-clock minutes only (the local date-time is truncated to the minute by the plan)
        assertEquals(local.hour * 60 + local.minute, next.triggerTime.let { kotlin.time.Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).let { l -> l.hour * 60 + l.minute } })
        notifier.replaceAll(emptyList())
        assertNull(alarms.nextAlarmClock)
    }

    @Test
    fun aDailyRequestIsArmedForItsNextTimeOfDay() = runBlocking {
        val zone = TimeZone.currentSystemDefault()
        val soon = (Clock.System.now() + 61.minutes).toLocalDateTime(zone)
        notifier.replaceAll(
            listOf(PlannedNotification("carefull.alarm.test.daily", NotificationTrigger.Daily(LocalTime(soon.hour, soon.minute)), "t", "b", listOf("test"), true)),
        )
        assertNotNull(alarms.nextAlarmClock)
    }
}
