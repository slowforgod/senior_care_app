package carefull.checkin

import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class CheckinControllerTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private fun at(day: Int, h: Int, m: Int = 0): Instant = LocalDateTime(2026, 12, day, h, m).toInstant(zone)
    private val day8 = LocalDate(2026, 12, 8)

    private class Fixture(
        val store: InMemoryCheckinStore,
        val clock: FixedAppClock,
        val controller: CheckinController,
        val answers: MutableList<Triple<DueCheckin, String, String>>,
        var accept: Boolean = true,
    )

    private fun TestScope.fixture(
        now: Instant, consented: Boolean = true, store: InMemoryCheckinStore = InMemoryCheckinStore(),
        listen: (DueCheckin, String) -> Boolean = { _, _ -> false },
    ): Fixture {
        val clock = FixedAppClock(now)
        val answers = mutableListOf<Triple<DueCheckin, String, String>>()
        lateinit var f: Fixture
        val controller = CheckinController(
            store, clock, CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()), consented = { consented }, alarms = null,
            answer = { due, prompt, reply -> answers += Triple(due, prompt, reply); f.accept },
            listen = listen,
        )
        f = Fixture(store, clock, controller, answers)
        return f
    }

    @Test
    fun firstConsentedStartSavesTheDefaultsOnAndNothingIsSavedWithoutConsent() = runTest {
        val f = fixture(at(8, 6))
        f.controller.loadNow()
        assertEquals(CheckinSettings.defaults(true), f.store.settings())
        assertEquals(CheckinSettings.defaults(true), f.controller.state.value.settings)

        val noConsent = fixture(at(8, 6), consented = false)
        noConsent.controller.loadNow()
        assertNull(noConsent.store.settings(), "defaults are never written for an account on the old consent text")
        assertFalse(noConsent.controller.state.value.settings.morning.enabled)
        noConsent.controller.onForeground()
        assertNull(noConsent.controller.state.value.popup, "and no question opens")
    }

    @Test
    fun savedSettingsAreKeptAndNotReplacedByTheDefaults() = runTest {
        val store = InMemoryCheckinStore()
        val mine = CheckinSettings(CheckinSlotSetting(false, LocalTime(7, 0)), CheckinSlotSetting(true, LocalTime(22, 0)))
        store.saveSettings(mine)
        val f = fixture(at(8, 6), store = store)
        f.controller.loadNow()
        assertEquals(mine, f.controller.state.value.settings)
        assertEquals(mine, store.settings())
    }

    @Test
    fun theQuestionOpensInsideTheWindowAndNotOutsideIt() = runTest {
        val before = fixture(at(8, 7, 59))
        before.controller.onForeground()
        assertNull(before.controller.state.value.popup)

        val inside = fixture(at(8, 8))
        inside.controller.onForeground()
        assertEquals(DueCheckin(CheckinSlot.MORNING, day8), inside.controller.state.value.popup)
    }

    @Test
    fun laterAsksAgainAtTheNextForegroundWithinTheWindowAndSkipEndsTheSlotForTheDay() = runTest {
        val f = fixture(at(8, 9))
        f.controller.onForeground()
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
        f.controller.later()
        assertNull(f.controller.state.value.popup)
        assertEquals(CheckinDayState.None, f.store.dayState(day8, CheckinSlot.MORNING), "나중에 records nothing")

        f.controller.onForeground()
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot, "asked again")

        f.controller.skip()
        assertNull(f.controller.state.value.popup)
        assertEquals(CheckinDayState.Skipped, f.store.dayState(day8, CheckinSlot.MORNING))
        f.controller.onForeground()
        assertNull(f.controller.state.value.popup, "skipped: done for today")

        // the evening is its own slot
        f.clock.instant = at(8, 21, 5)
        f.controller.onForeground()
        assertEquals(DueCheckin(CheckinSlot.NIGHT, day8), f.controller.state.value.popup)
    }

    @Test
    fun theNightSlotAfterMidnightBelongsToTheEveningBefore() = runTest {
        val f = fixture(at(9, 0, 40))
        f.controller.onForeground()
        assertEquals(DueCheckin(CheckinSlot.NIGHT, day8), f.controller.state.value.popup)
        f.controller.skip()
        f.controller.onForeground()
        assertNull(f.controller.state.value.popup)
        // the next evening is a new day
        f.clock.instant = at(9, 21, 30)
        f.controller.onForeground()
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 9)), f.controller.state.value.popup)
    }

    @Test
    fun anAnsweredSlotIsNotAskedAgain() = runTest {
        val f = fixture(at(8, 9))
        f.controller.onForeground()
        f.controller.onDraftChanged("괜찮아요")
        f.controller.send()
        assertEquals(1, f.answers.size)
        val (due, prompt, reply) = f.answers.single()
        assertEquals(DueCheckin(CheckinSlot.MORNING, day8), due)
        assertEquals("좋은 아침이에요. 오늘 몸은 어떠세요?", prompt)
        assertEquals("괜찮아요", reply)
        assertNull(f.controller.state.value.popup)
        f.store.markDay(day8, CheckinSlot.MORNING, CheckinDayState.Answered) // what the reply flow records
        f.controller.onForeground()
        assertNull(f.controller.state.value.popup)
    }

    @Test
    fun aRefusedAnswerKeepsThePopupAndTheTypedText() = runTest {
        val f = fixture(at(8, 9))
        f.accept = false
        f.controller.onForeground()
        f.controller.onDraftChanged("머리가 조금 아파요")
        f.controller.send()
        val s = f.controller.state.value
        assertEquals(CheckinSlot.MORNING, s.popup?.slot)
        assertEquals("머리가 조금 아파요", s.draft)
        assertEquals(CheckinMessage.Busy, s.message)
    }

    @Test
    fun oneRecordPerSlotAndDayFirstWriteWins() = runTest {
        val store = InMemoryCheckinStore()
        assertTrue(store.markDay(day8, CheckinSlot.MORNING, CheckinDayState.Skipped))
        assertFalse(store.markDay(day8, CheckinSlot.MORNING, CheckinDayState.Answered))
        assertEquals(CheckinDayState.Skipped, store.dayState(day8, CheckinSlot.MORNING))
        assertTrue(store.markDay(day8, CheckinSlot.NIGHT, CheckinDayState.Answered))
        assertTrue(store.markDay(LocalDate(2026, 12, 9), CheckinSlot.MORNING, CheckinDayState.Answered))
        store.saveSettings(CheckinSettings.defaults(true))
        store.wipeAll()
        assertEquals(CheckinSettings.defaults(false), store.settings(), "delete all data leaves the check-ins off, not unset")
        assertEquals(CheckinDayState.None, store.dayState(day8, CheckinSlot.NIGHT))
    }

    @Test
    fun aTappedNotificationOpensItsQuestionOnlyWhenOpen() = runTest {
        val f = fixture(at(8, 9))
        assertTrue(f.controller.openSlot(CheckinSlot.MORNING))
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
        f.controller.later()
        assertFalse(f.controller.openSlot(CheckinSlot.NIGHT), "its window has not started: the conversation is shown instead")
        f.store.markDay(day8, CheckinSlot.MORNING, CheckinDayState.Answered)
        assertFalse(f.controller.openSlot(CheckinSlot.MORNING), "already answered: the conversation is shown")
    }

    @Test
    fun settingsChangesAreSavedAndMorningStaysBeforeNight() = runTest {
        val f = fixture(at(8, 9))
        f.controller.loadNow()
        f.controller.setTime(CheckinSlot.MORNING, LocalTime(7, 30))
        assertEquals(LocalTime(7, 30), f.store.settings()?.morning?.time)
        f.controller.setEnabled(CheckinSlot.NIGHT, false)
        assertFalse(f.store.settings()!!.night.enabled)

        // not before the night time, not before 04:00: refused with the reason, nothing saved
        f.controller.setEnabled(CheckinSlot.NIGHT, true)
        f.controller.setTime(CheckinSlot.MORNING, LocalTime(21, 0))
        assertEquals(CheckinMessage.TimeOrder, f.controller.state.value.message)
        assertEquals(LocalTime(7, 30), f.store.settings()!!.morning.time)
        f.controller.setTime(CheckinSlot.MORNING, LocalTime(3, 0))
        assertEquals(LocalTime(7, 30), f.store.settings()!!.morning.time)
        f.controller.setTime(CheckinSlot.NIGHT, LocalTime(7, 0))
        assertEquals(LocalTime(21, 0), f.store.settings()!!.night.time)
    }

    @Test
    fun theDraftIsLimitedToWhatTheRelayAccepts() = runTest {
        val f = fixture(at(8, 9))
        f.controller.onForeground()
        f.controller.onDraftChanged("가".repeat(1_000))
        assertNull(f.controller.state.value.message)
        f.controller.onDraftChanged("가".repeat(1_001))
        assertEquals(1_000, f.controller.state.value.draft.length)
        assertEquals(CheckinMessage.TooLong, f.controller.state.value.message, "the user is told, not silently cut off")
        f.controller.onDraftChanged("가".repeat(999))
        assertNull(f.controller.state.value.message)
    }

    @Test
    fun deleteAllDataDoesNotSwitchTheCheckinsBackOn() = runTest {
        val f = fixture(at(8, 6))
        f.controller.loadNow()
        assertEquals(CheckinSettings.defaults(true), f.store.settings())
        f.store.wipeAll()
        val again = fixture(at(8, 9), store = f.store)
        again.controller.loadNow()
        assertEquals(CheckinSettings.defaults(false), again.store.settings())
        again.controller.onForeground()
        assertNull(again.controller.state.value.popup, "off stays off after the wipe")
    }

    @Test
    fun aReplyBeingSentIsNotAskedAgainAtTheNextForegroundUntilItIsCancelled() = runTest {
        val f = fixture(at(8, 9))
        f.controller.onForeground()
        f.controller.onDraftChanged("조금 피곤해요")
        f.controller.send()
        assertNull(f.controller.state.value.popup)
        f.controller.onForeground()
        assertNull(f.controller.state.value.popup, "backgrounding while it sends must not reopen the question")
        assertFalse(f.controller.openSlot(CheckinSlot.MORNING))

        // cancelled before it finished: the question can come again and brings the text back
        f.controller.onReplyCancelled(CheckinSlot.MORNING, day8, "조금 피곤해요")
        f.controller.onForeground()
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
        assertEquals("조금 피곤해요", f.controller.state.value.draft)
    }

    @Test
    fun aRefusedSendDoesNotMarkTheSlotInFlight() = runTest {
        val f = fixture(at(8, 9))
        f.accept = false
        f.controller.onForeground()
        f.controller.onDraftChanged("괜찮아요")
        f.controller.send()
        f.controller.later()
        f.controller.onForeground()
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
    }

    @Test
    fun logoutClosesTheQuestionAndForgetsAReplayedTap() = runTest {
        val f = fixture(at(8, 9))
        CheckinSignals.requestOpenCheckin(CheckinSlot.MORNING)
        assertEquals(listOf(CheckinSlot.MORNING), CheckinSignals.openCheckin.replayCache)
        f.controller.onForeground()
        f.controller.onDraftChanged("조금")
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
        f.controller.onSignedOut()
        assertNull(f.controller.state.value.popup)
        assertEquals("", f.controller.state.value.draft)
        assertEquals(emptyList(), CheckinSignals.openCheckin.replayCache, "a stale tap must not open the question after the next login")
    }


    @Test
    fun aTappedNotificationAsksAloudAndNoPopupOpensMeanwhile() = runTest {
        val heard = mutableListOf<Pair<DueCheckin, String>>()
        val f = fixture(at(8, 9), listen = { due, prompt -> heard += due to prompt; true })
        val sent = mutableListOf<Unit>()
        val watch = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { f.controller.sent.collect { sent += it } }
        assertTrue(f.controller.openSlot(CheckinSlot.MORNING))
        assertEquals(listOf(DueCheckin(CheckinSlot.MORNING, day8) to CheckinSlot.MORNING.prompt), heard)
        assertNull(f.controller.state.value.popup, "the question is spoken in the conversation, not the popup")
        assertEquals(1, sent.size, "the conversation is shown")
        f.controller.onForeground()
        assertNull(f.controller.state.value.popup, "a return to the foreground does not open the popup over the spoken question")
        watch.cancel()
    }

    @Test
    fun whenTheSpokenQuestionCannotStartThePopupOpens() = runTest {
        val f = fixture(at(8, 9), listen = { _, _ -> false })
        assertTrue(f.controller.openSlot(CheckinSlot.MORNING))
        assertEquals(CheckinSlot.MORNING, f.controller.state.value.popup?.slot)
        assertNull(f.controller.state.value.message)
    }

    @Test
    fun aSpokenQuestionWithNoAnswerOpensTheWrittenOneAndACancelledOneAsksAgainLater() = runTest {
        val f = fixture(at(8, 9), listen = { _, _ -> true })
        f.controller.openSlot(CheckinSlot.MORNING)
        f.controller.onVoiceFailed(CheckinSlot.MORNING, day8)
        assertEquals(DueCheckin(CheckinSlot.MORNING, day8), f.controller.state.value.popup)
        assertEquals(CheckinMessage.VoiceFailed, f.controller.state.value.message)

        val g = fixture(at(8, 9), listen = { _, _ -> true })
        g.controller.openSlot(CheckinSlot.MORNING)
        g.controller.onReplyCancelled(CheckinSlot.MORNING, day8, "")
        g.controller.onForeground()
        assertEquals(CheckinSlot.MORNING, g.controller.state.value.popup?.slot, "cancelled before an answer: asked again at the next foreground")
        assertEquals("", g.controller.state.value.draft)
    }
}
