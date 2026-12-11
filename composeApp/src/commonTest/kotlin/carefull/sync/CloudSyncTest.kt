package carefull.sync

import carefull.domain.care.allAlarms
import carefull.auth.AuthException
import carefull.auth.AuthFailure
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.data.ApplySyncResult
import carefull.data.SyncEventStore
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.qa.history.InMemoryQaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class CloudSyncTest {
    private val now = Instant.parse("2026-12-06T01:00:00Z")
    private val ref = "a".repeat(64)
    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    /** Records calls; [fail] makes the next calls throw that failure. */
    private class FakeBackend(val ref: String) : CloudBackend {
        val calls = mutableListOf<String>()
        val sent = mutableListOf<List<SyncEvent>>()
        var fail: AuthFailure? = null
        var failOn: String? = null
        var statuses: (List<SyncEvent>) -> List<String> = { e -> e.map { "applied" } }
        var server = CloudRecords(emptyList(), emptyMap(), emptySet())
        var turns = emptyList<JsonValue.JObject>()
        val conditions = mutableListOf<Set<String>>()

        private fun call(name: String) {
            calls += name
            val f = fail
            if (f != null && (failOn == null || failOn == name)) throw AuthException(f)
        }

        override suspend fun accountRef(token: String): String = ref.also { call("me") }
        override suspend fun sendEvents(token: String, events: List<SyncEvent>): List<String> {
            call("events")
            sent += events
            return statuses(events)
        }
        override suspend fun records(token: String): CloudRecords = server.also { call("records") }
        override suspend fun putConditions(token: String, codes: Set<String>) {
            call("conditions")
            conditions += codes
        }
        override suspend fun conversations(token: String): List<JsonValue.JObject> = turns.also { call("conversations") }
        override suspend fun deleteConversation(token: String, turnId: String) = call("delete:$turnId")
        val deleteAll = mutableListOf<Pair<Instant?, Instant>>()
        override suspend fun deleteAllConversations(token: String, before: Instant?, sentAt: Instant) {
            call("delete:*")
            deleteAll += before to sentAt
        }
    }

    /** Same rules as SqlCloudCodec, in memory. */
    private class FakeLocal(val history: InMemoryQaHistoryStore) : CloudLocalState {
        val deletes = mutableListOf<String>()
        var marker: String? = null
        var bound: String? = null
        var restore = false
        var forgotten = 0
        override suspend fun pendingTurnDeletes(): List<String> = deletes.sorted()
        override suspend fun clearTurnDelete(item: String) { deletes.remove(item) }
        override suspend fun conditionsMarker(): String? = marker
        override suspend fun clearConditionsMarker(marker: String) { if (this.marker == marker) this.marker = null }
        override suspend fun owner(): String? = bound
        override suspend fun bindOwner(ref: String) {
            bound = ref
            restore = true
        }
        override suspend fun restorePending(): Boolean = restore
        override suspend fun restoreDone() { restore = false }
        override suspend fun restoreConditions(codes: Set<String>, now: Instant) = history.setConditions(codes, now)
        override suspend fun forgetCloud() { forgotten++ }
        var erasing = false
        override suspend fun beginErase() { erasing = true }
        override suspend fun erasePending(): Boolean = erasing
        override suspend fun eraseDone() { erasing = false }
    }

    private inner class Rig(
        scope: CoroutineScope,
        val care: InMemoryCareStore = InMemoryCareStore(),
        events: SyncEventStore = care,
        sleep: suspend (Long) -> Unit = {},
    ) {
        val backend = FakeBackend(ref)
        val history = InMemoryQaHistoryStore()
        val local = FakeLocal(history)
        val logs = mutableListOf<String>()
        val sleeps = mutableListOf<Long>()
        val rejected = mutableListOf<String>()
        var token: String? = "session-token"
        var blocked = false
        var restoredCalls = 0
        val sync = CloudSync(
            backend, { token }, { blocked }, { rejected += it }, events, local, history, { now }, scope,
            onRestored = { restoredCalls++ }, log = { logs += it }, random = Random(7),
            sleep = { sleeps += it; sleep(it) },
        )
    }

    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 6)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val early = Instant.parse("2026-12-05T20:00:00Z") // 05:00 KST, before the 08:30 dose

    private suspend fun InMemoryCareStore.seed(op: Int = 1) {
        val r = saveSchedule(SaveScheduleCommand(uuid(op), 0, early, today, zone, meals, listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast))))
        check(r is MutationResult.Success)
    }

    private fun meal(n: Int) = SyncEvent(
        uuid(1000 + n), uuid(2000 + n), 1, Operation.Upsert, WireTimestamp.parse("t", "2026-12-06T09:00:00+09:00"),
        SyncPayload.MealTime(MealSlot.Breakfast, "08:00", "Asia/Seoul"),
    )

    /** A bare outbox for batch tests (the engine never has 120 pending events from one command). */
    private class ListOutbox(var events: List<SyncEvent>) : SyncEventStore {
        override suspend fun pending(limit: Int) = events.take(limit)
        override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = error("not used")
        override suspend fun acknowledge(eventIds: Set<String>): Int {
            val before = events.size
            events = events.filter { it.eventId !in eventIds }
            return before - events.size
        }
        override suspend fun restoreSnapshot(records: List<SyncEvent>, fences: Map<String, Long>): Int? = null
        override suspend fun mergeSnapshot(records: List<SyncEvent>, fences: Map<String, Long>, now: Instant): Int = 0
    }

    // ---- outbox (AC-S01, AC-S03) ----------------------------------------------------------------------------

    @Test
    fun sendsTheOutboxOldestFirstInBatchesOfFiftyAndEmptiesIt() = runTest {
        val outbox = ListOutbox((1..120).map(::meal))
        val rig = Rig(this, events = outbox)
        rig.local.bound = ref
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(listOf(50, 50, 20), rig.backend.sent.map { it.size })
        assertEquals((1..120).map { uuid(1000 + it) }, rig.backend.sent.flatten().map { it.eventId })
        assertTrue(outbox.events.isEmpty())
        assertEquals(listOf("CLOUD_SYNC sent=120 dropped=0"), rig.logs)
    }

    @Test
    fun refusedEventsAreDroppedAndCountedWithoutIdsInTheLog() = runTest {
        val outbox = ListOutbox((1..6).map(::meal))
        val rig = Rig(this, events = outbox)
        rig.local.bound = ref
        rig.backend.statuses = { listOf("applied", "duplicate", "conflict", "rejected_stale", "rejected_tombstone", "invalid") }
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertTrue(outbox.events.isEmpty(), "every final status leaves the outbox")
        assertEquals(listOf("CLOUD_SYNC sent=2 dropped=4"), rig.logs)
        assertTrue(rig.logs.none { line -> (1..6).any { line.contains(uuid(1000 + it)) || line.contains(uuid(2000 + it)) } })
    }

    /**
     * multi-schedule audit F1 (design §7, §10.2): a relay that does not know `schedule_id` answers `invalid`, and the app
     * treats it as final like every other status: the events leave the outbox and are lost for the server. This pins
     * that behavior, the reason the relay must be deployed before the app.
     */
    @Test
    fun scheduleEventsRefusedAsInvalidByAnOlderRelayLeaveTheOutbox() = runTest {
        val rig = Rig(this)
        rig.local.bound = ref
        val r = rig.care.saveSchedule(
            SaveScheduleCommand(uuid(1), 0, early, today, zone, emptyMap(), listOf(AlarmSetting.Fixed(LocalTime(9, 0))), carefull.domain.care.MedicationPeriod(today, null)),
        )
        check(r is MutationResult.Success)
        val pending = rig.care.pending(100)
        assertTrue(pending.isNotEmpty() && pending.all { it.payload == null || carefull.data.engine.scheduleIdOf(it.payload!!) != null }, "a new schedule's events carry schedule_id")
        rig.backend.statuses = { batch -> batch.map { "invalid" } }
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertTrue(rig.care.pending(100).isEmpty(), "refused events are dropped, not retried")
        assertEquals(listOf("CLOUD_SYNC sent=0 dropped=${pending.size}"), rig.logs)
    }

    @Test
    fun aStatusListOfTheWrongLengthKeepsTheBatchAndRetries() = runTest {
        val outbox = ListOutbox((1..3).map(::meal))
        val rig = Rig(this, events = outbox)
        rig.local.bound = ref
        rig.backend.statuses = { listOf("applied") }
        assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce())
        assertEquals(3, outbox.events.size)
    }

    @Test
    fun networkServerAndRateLimitFailuresKeepTheOutboxAndRetry() = runTest {
        for (failure in listOf(AuthFailure.NETWORK, AuthFailure.SERVER, AuthFailure.RATE_LIMITED)) {
            val rig = Rig(this)
            rig.care.seed()
            rig.local.bound = ref
            val before = rig.care.pending(100)
            rig.backend.fail = failure
            rig.backend.failOn = "events"
            assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce(), failure.name)
            assertEquals(before, rig.care.pending(100), "nothing acknowledged on $failure")
            assertEquals("CLOUD_SYNC retry=${failure.name.lowercase()}", rig.logs.last())
        }
    }

    @Test
    fun aRealDoseResultRecordedOfflineIsSentOnceWhenTheNetworkReturns() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = ref
        val dose = rig.care.observeSnapshot().first().occurrences.single()
        val gen = rig.care.observeSnapshot().first().generation
        assertTrue(rig.care.recordResult(RecordResultCommand(uuid(9), gen, early, dose.recordId, UserResult.Taken)) is MutationResult.Success)
        rig.backend.fail = AuthFailure.NETWORK
        assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce())
        rig.backend.fail = null
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        val doses = rig.backend.sent.flatten().filter { it.recordId == dose.recordId }
        assertEquals(listOf(1L, 2L), doses.map { it.revision }, "the scheduled dose and the answer, each once")
        assertTrue(rig.care.pending(100).isEmpty())
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(1, rig.backend.calls.count { it == "events" }, "nothing is sent again")
    }

    // ---- stop conditions --------------------------------------------------------------------------------------

    @Test
    fun unauthorizedHandsTheTokenBackAndStops() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = ref
        rig.backend.fail = AuthFailure.UNAUTHORIZED
        rig.backend.failOn = "events"
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce())
        assertEquals(listOf("session-token"), rig.rejected)
        assertTrue(rig.care.pending(100).isNotEmpty())
        assertEquals("CLOUD_SYNC stop=unauthorized", rig.logs.last())
    }

    @Test
    fun nothingIsSentDuringAWithdrawalOrWithoutASession() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = ref
        rig.local.deletes += "*"
        rig.local.marker = "1"
        rig.blocked = true
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce())
        rig.blocked = false
        rig.token = null
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce())
        assertTrue(rig.backend.calls.isEmpty())
    }

    @Test
    fun aStoreBoundToAnotherAccountSendsNothing() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = "b".repeat(64)
        rig.local.deletes += "*"
        rig.local.marker = "1"
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce())
        assertEquals(listOf("me"), rig.backend.calls)
        assertEquals(listOf("CLOUD_SYNC skip=account_mismatch"), rig.logs)
        assertEquals("b".repeat(64), rig.local.bound)
    }

    // ---- conversation deletes and conditions (AC-H04, AC-C01) -----------------------------------------------

    @Test
    fun pendingDeletesAndChangedConditionsAreSentBeforeTheOutbox() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = ref
        rig.local.deletes += listOf(uuid(5), "*")
        rig.history.setConditions(setOf("hypertension"), now)
        rig.local.marker = "3"
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(listOf("me", "delete:*", "delete:${uuid(5)}", "conditions", "events"), rig.backend.calls)
        assertEquals(listOf(setOf("hypertension")), rig.backend.conditions)
        assertTrue(rig.local.deletes.isEmpty())
        assertNull(rig.local.marker)
    }

    @Test
    fun aFailedDeleteStaysQueuedAndTheRestWaits() = runTest {
        val rig = Rig(this)
        rig.local.bound = ref
        rig.local.deletes += uuid(5)
        rig.local.marker = "1"
        rig.backend.fail = AuthFailure.NETWORK
        rig.backend.failOn = "delete:${uuid(5)}"
        assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce())
        assertEquals(listOf(uuid(5)), rig.local.deletes)
        assertEquals("1", rig.local.marker)
        assertFalse("conditions" in rig.backend.calls)
    }

    @Test
    fun aConditionsChangeDuringThePushKeepsTheMarker() = runTest {
        val rig = Rig(this)
        rig.local.bound = ref
        rig.local.marker = "1"
        val backend = rig.backend
        val sync = CloudSync(
            object : CloudBackend by backend {
                override suspend fun putConditions(token: String, codes: Set<String>) {
                    backend.putConditions(token, codes)
                    rig.local.marker = "2" // the user changed the set while it was being sent
                }
            },
            { "t" }, { false }, {}, rig.care, rig.local, rig.history, { now }, this,
        )
        assertEquals(CloudSync.Outcome.Done, sync.runOnce())
        assertEquals("2", rig.local.marker, "the newer change is sent on the next run")
    }

    // ---- restore on a new device (AC-S05, Q2) -------------------------------------------------------------------

    private fun serverTurn(id: String, outcome: String, lines: String) =
        StrictJson.parse("""{"turn_id":"$id","created_at":${now.toEpochMilliseconds() - 3_600_000},"outcome":"$outcome","question":"고혈압이 뭐야","lines":$lines}""")
            as JsonValue.JObject

    private suspend fun serverState(): CloudRecords {
        val source = InMemoryCareStore()
        source.seed()
        val dose = source.observeSnapshot().first().occurrences.single()
        source.recordResult(RecordResultCommand(uuid(9), source.observeSnapshot().first().generation, early, dose.recordId, UserResult.Taken))
        val current = source.pending(1000).groupBy { it.recordId }.values.map { e -> e.maxBy { it.revision } }
        return CloudRecords(current, emptyMap(), setOf("hypertension"))
    }

    @Test
    fun anEmptyDeviceRestoresRecordsConditionsAndRecentTurnsThenBinds() = runTest {
        val rig = Rig(this)
        rig.backend.server = serverState()
        rig.backend.turns = listOf(
            serverTurn(uuid(70), "answered", """[{"t":"sources","chunks":[{"id":"kdca:1#2","publisher":"질병관리청","title":"고혈압","updated":"2025-01-02"}]},{"t":"sourced","ids":["kdca:1#2"],"text":"고혈압은 혈압이 높은 상태예요."},{"t":"end"}]"""),
            serverTurn(uuid(71), "mystery", """[{"t":"end"}]"""),
        )
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        val snap = rig.care.observeSnapshot().first()
        assertEquals(3, snap.meals.size)
        assertEquals(UserResult.Taken, snap.occurrences.single().userResult)
        assertTrue(rig.care.pending(100).isEmpty(), "restored records are not sent back")
        assertEquals(setOf("hypertension"), rig.history.conditions())
        assertNull(rig.local.marker, "restored conditions are not marked as changed")
        assertEquals(listOf(uuid(70)), rig.history.turns(now).map { it.id }, "an unreadable turn is skipped")
        assertEquals(ref, rig.local.bound)
        assertEquals(1, rig.restoredCalls)
        assertEquals(listOf("me", "records", "conversations"), rig.backend.calls)
        assertEquals("CLOUD_SYNC restored records=${rig.backend.server.records.size} turns=1", rig.logs.single())
        // later runs only send
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(1, rig.backend.calls.count { it == "records" })
    }

    @Test
    fun aFailedRestoreReadLeavesTheDeviceUntouchedAndStartsOverNextTime() = runTest {
        val rig = Rig(this)
        rig.backend.server = serverState()
        rig.backend.turns = listOf(serverTurn(uuid(70), "answered", """[{"t":"general","text":"물을 자주 드세요."},{"t":"end"}]"""))
        rig.backend.fail = AuthFailure.NETWORK
        rig.backend.failOn = "conversations"
        assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce())
        assertTrue(rig.care.observeSnapshot().first().meals.isEmpty())
        assertEquals(ref, rig.local.bound, "bound to the signed-in account")
        assertTrue(rig.local.restore, "the restore stays pending")
        rig.backend.fail = null
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(3, rig.care.observeSnapshot().first().meals.size)
        assertEquals(1, rig.history.turns(now).size)
        assertFalse(rig.local.restore)
    }

    /** Review F3: new phone, the first sync fails, the user sets up the schedule (onboarding) before it succeeds. */
    @Test
    fun aScheduleSetUpBeforeTheFirstSyncSucceedsIsMergedWithTheServerRecords() = runTest {
        val rig = Rig(this)
        val server = serverState()
        rig.backend.server = server
        rig.backend.turns = listOf(serverTurn(uuid(70), "answered", """[{"t":"general","text":"물을 자주 드세요."},{"t":"end"}]"""))
        rig.backend.fail = AuthFailure.NETWORK
        rig.backend.failOn = "records"
        assertEquals(CloudSync.Outcome.Retry, rig.sync.runOnce())
        assertTrue(rig.local.restore)

        // the same schedule entered again on the new phone (other record ids), plus a question asked meanwhile
        rig.care.seed(op = 2)
        val localDose = rig.care.observeSnapshot().first().occurrences.single()
        rig.history.saveTurn(QaTurn(uuid(80), now, "새 질문", QaInput.TEXT, listOf(StoredSegment.General("답")), "completed", "r", "b"), emptyList())
        assertFalse("events" in rig.backend.calls, "nothing is sent while the restore is pending")

        rig.backend.fail = null
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        val snap = rig.care.observeSnapshot().first()
        assertEquals(3, snap.meals.size, "one schedule: the device's")
        assertEquals(1, snap.allAlarms.size)
        val dose = snap.occurrences.single()
        assertEquals(UserResult.Taken, dose.userResult, "the old phone's answer is back")
        assertTrue(dose.recordId in server.records.map { it.recordId })
        assertTrue(dose.alarmRecordId != null, "linked to the device's alarm")
        val sent = rig.backend.sent.flatten()
        assertFalse(sent.any { it.recordId == localDose.recordId }, "the device's unanswered copy of that dose was never sent")
        val serverSchedule = server.records.filter { it.payload !is SyncPayload.MedicationResult }
        assertEquals(
            serverSchedule.map { it.recordId to it.revision + 1 }.toSet(),
            sent.filter { it.operation == Operation.DeleteTombstone }.map { it.recordId to it.revision }.toSet(),
            "the old schedule is tombstoned on the server",
        )
        assertTrue(sent.none { it.recordId in server.records.map { r -> r.recordId } && it.operation == Operation.Upsert }, "server records are not sent back")
        assertTrue(rig.care.pending(100).isEmpty())
        assertEquals(setOf(uuid(70), uuid(80)), rig.history.turns(now).map { it.id }.toSet())
        assertEquals(1, rig.restoredCalls)
        assertFalse(rig.local.restore)
        // a restore interrupted after the merge (crash before restoreDone) merges again without changing anything
        rig.local.restore = true
        val before = rig.care.observeSnapshot().first()
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(before, rig.care.observeSnapshot().first())
        assertEquals(2, rig.history.turns(now).size)
    }

    @Test
    fun deletesQueuedBeforeTheRestoreAreSentFirstSoTheTurnIsNotBroughtBack() = runTest {
        val rig = Rig(this)
        rig.local.bindOwner(ref)
        rig.local.deletes += uuid(70)
        rig.backend.turns = emptyList() // the server already deleted it when the restore reads
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(listOf("me", "delete:${uuid(70)}", "records", "conversations"), rig.backend.calls)
    }

    /** Review F11: a delete the relay refuses while the restore is pending must not bring that turn back. */
    @Test
    fun aTurnWhoseDeleteWasRefusedIsNotRestoredEvenWhenTheRestoreRunsAgain() = runTest {
        val rig = Rig(this)
        rig.local.bindOwner(ref)
        rig.local.deletes += uuid(70)
        rig.backend.turns = listOf(
            serverTurn(uuid(70), "answered", """[{"t":"general","text":"지운 답"},{"t":"end"}]"""),
            serverTurn(uuid(71), "answered", """[{"t":"general","text":"남은 답"},{"t":"end"}]"""),
        )
        val refusing = object : CloudBackend by rig.backend {
            var conversationsFail = true
            override suspend fun deleteConversation(token: String, turnId: String) {
                rig.backend.calls += "delete:$turnId"
                throw AuthException(AuthFailure.REJECTED)
            }
            override suspend fun conversations(token: String): List<JsonValue.JObject> {
                if (conversationsFail) {
                    conversationsFail = false
                    throw AuthException(AuthFailure.NETWORK)
                }
                return rig.backend.conversations(token)
            }
        }
        val sync = CloudSync(refusing, { "t" }, { false }, {}, rig.care, rig.local, rig.history, { now }, this, log = { rig.logs += it })
        assertEquals(CloudSync.Outcome.Retry, sync.runOnce(), "the first restore fails after the refused delete")
        assertEquals(listOf(uuid(70)), rig.local.deletes, "the refused delete stays queued while the restore is pending")
        assertEquals(CloudSync.Outcome.Done, sync.runOnce())
        assertEquals(listOf(uuid(71)), rig.history.turns(now).map { it.id }, "the deleted turn is not brought back")
        assertTrue(rig.local.deletes.isEmpty(), "set aside once the restore is done")
        assertFalse(rig.local.restore)
    }

    @Test
    fun aRefusedDeleteAllKeepsEveryTurnUpToItsTimeOffTheDevice() = runTest {
        val rig = Rig(this)
        rig.local.bindOwner(ref)
        rig.local.deletes += "*:${now.toEpochMilliseconds()}"
        rig.backend.turns = listOf(serverTurn(uuid(70), "answered", """[{"t":"general","text":"지운 답"},{"t":"end"}]"""))
        rig.backend.fail = AuthFailure.REJECTED
        rig.backend.failOn = "delete:*"
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertTrue(rig.history.turns(now).isEmpty())
        assertTrue(rig.local.deletes.isEmpty())
    }

    // ---- unfinished erase (review F9) -----------------------------------------------------------------------

    @Test
    fun nothingIsSentOrBoundWhileAnEraseIsUnfinished() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.deletes += "*:${now.toEpochMilliseconds()}"
        rig.local.marker = "1"
        rig.local.erasing = true
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce())
        assertTrue(rig.backend.calls.isEmpty(), "no request at all: ${rig.backend.calls}")
        assertNull(rig.local.bound, "an unbound half-erased store is not bound to the signed-in account")
        assertEquals(listOf("CLOUD_SYNC skip=erase_unfinished"), rig.logs)
        rig.local.bound = ref
        assertEquals(CloudSync.Outcome.Stop, rig.sync.runOnce(), "bound to this very account: still nothing")
        assertTrue(rig.backend.calls.isEmpty())
    }

    // ---- refused requests (review F5, P3) ----------------------------------------------------------------------

    @Test
    fun aRefusedDeleteOrConditionsPushIsSetAsideAndDoseResultsStillGo() = runTest {
        val rig = Rig(this)
        rig.care.seed()
        rig.local.bound = ref
        rig.local.deletes += uuid(5)
        rig.local.marker = "1"
        rig.backend.fail = AuthFailure.REJECTED
        rig.backend.failOn = "delete:${uuid(5)}"
        val refused = object : CloudBackend by rig.backend {
            override suspend fun putConditions(token: String, codes: Set<String>) = throw AuthException(AuthFailure.REJECTED)
        }
        val sync = CloudSync(refused, { "t" }, { false }, {}, rig.care, rig.local, rig.history, { now }, this, log = { rig.logs += it })
        assertEquals(CloudSync.Outcome.Done, sync.runOnce())
        assertTrue(rig.local.deletes.isEmpty())
        assertNull(rig.local.marker)
        assertTrue(rig.care.pending(100).isEmpty(), "the outbox went out")
        assertTrue("CLOUD_SYNC parked=2" in rig.logs)
    }

    @Test
    fun aRefusedBatchIsRetriedOneByOneAndOnlyTheRefusedEventIsSetAside() = runTest {
        val outbox = ListOutbox((1..4).map(::meal))
        val rig = Rig(this, events = outbox)
        rig.local.bound = ref
        val backend = rig.backend
        val refusing = object : CloudBackend by backend {
            override suspend fun sendEvents(token: String, events: List<SyncEvent>): List<String> {
                if (events.any { it.eventId == uuid(1003) }) throw AuthException(AuthFailure.REJECTED)
                return backend.sendEvents(token, events)
            }
        }
        val sync = CloudSync(refusing, { "t" }, { false }, {}, outbox, rig.local, rig.history, { now }, this, log = { rig.logs += it })
        assertEquals(CloudSync.Outcome.Done, sync.runOnce())
        assertTrue(outbox.events.isEmpty())
        assertEquals(listOf(1, 1, 1), backend.sent.map { it.size })
        assertEquals(listOf(uuid(1001), uuid(1002), uuid(1004)), backend.sent.flatten().map { it.eventId })
        assertEquals(listOf("CLOUD_SYNC sent=3 dropped=0", "CLOUD_SYNC parked=1"), rig.logs)
    }

    // ---- delete-all up to its time (review F8) ---------------------------------------------------------------

    @Test
    fun aQueuedDeleteAllSendsItsDeviceTimeAndTheClockNow() = runTest {
        val rig = Rig(this)
        rig.local.bound = ref
        val at = Instant.parse("2026-12-05T23:00:00Z")
        rig.local.deletes += "*:${at.toEpochMilliseconds()}"
        rig.local.deletes += "*:${now.toEpochMilliseconds() + 60_000}" // a device clock moved back since: clamped
        rig.local.deletes += "*" // from an earlier build: every turn
        assertEquals(CloudSync.Outcome.Done, rig.sync.runOnce())
        assertEquals(setOf<Pair<Instant?, Instant>>(at to now, now to now, null to now), rig.backend.deleteAll.toSet())
        assertTrue(rig.local.deletes.isEmpty())
        assertEquals(Instant.DISTANT_FUTURE, CloudLocalState.deleteAllCutoff("*"))
        assertEquals(at, CloudLocalState.deleteAllCutoff("*:${at.toEpochMilliseconds()}"))
        assertNull(CloudLocalState.deleteAllCutoff(uuid(5)))
    }

    @Test
    fun aWithdrawalStartingDuringBindingStopsBeforeRestore() = runTest {
        val rig = Rig(this)
        rig.backend.server = serverState()
        val backend = rig.backend
        val sync = CloudSync(
            object : CloudBackend by backend {
                override suspend fun accountRef(token: String): String = backend.accountRef(token).also { rig.blocked = true }
            },
            { "t" }, { rig.blocked }, {}, rig.care, rig.local, rig.history, { now }, this,
        )
        assertEquals(CloudSync.Outcome.Stop, sync.runOnce())
        assertNull(rig.local.bound)
        assertFalse("records" in backend.calls)
    }

    // ---- server turn → device turn ----------------------------------------------------------------------------

    @Test
    fun serverTurnsBecomeDeviceTurnsWithTheirSourceLabel() {
        val sourced = CloudSync.turnFromServer(
            serverTurn(uuid(70), "answered", """[{"t":"sources","chunks":[{"id":"kdca:1#2","publisher":"질병관리청","title":"고혈압","updated":"2025-01-02"}]},{"t":"sourced","ids":["kdca:1#2"],"text":"고혈압은 혈압이 높은 상태예요."},{"t":"general","text":"짜게 먹지 마세요."},{"t":"end"}]"""),
        )
        assertEquals(
            QaTurn(
                uuid(70), Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 3_600_000), "고혈압이 뭐야", QaInput.TEXT,
                listOf(StoredSegment.Sourced("고혈압은 혈압이 높은 상태예요.", listOf("kdca:1#2"), "질병관리청 · 고혈압 · 2025-01-02"), StoredSegment.General("짜게 먹지 마세요.")),
                "completed", CloudSync.RESTORED, CloudSync.RESTORED,
            ),
            sourced,
        )
        val stop = CloudSync.turnFromServer(serverTurn(uuid(71), "refused", """[{"t":"stop","reason":"refused","notice":{"code":"dose_change","text":"…","ids":[]}}]"""))
        assertEquals(listOf<StoredSegment>(StoredSegment.Fixed("dose_change")), stop?.segments)
        assertEquals("refused", stop?.outcome)
        val modelRefused = CloudSync.turnFromServer(serverTurn(uuid(72), "refused", """[{"t":"general","text":"앞부분"},{"t":"refuse","type":"diagnosis"},{"t":"end"}]"""))
        assertEquals(listOf<StoredSegment>(StoredSegment.Fixed("diagnosis")), modelRefused?.segments, "a model refusal replaces the answer")
        val blocked = CloudSync.turnFromServer(serverTurn(uuid(73), "blocked", """[{"t":"notice","code":"answer_blocked"},{"t":"end"}]"""))
        assertEquals(listOf<StoredSegment>(StoredSegment.Fixed("answer_blocked")), blocked?.segments)
        assertNull(CloudSync.turnFromServer(serverTurn(uuid(74), "empty", """[{"t":"stop","reason":"empty","notice":null}]""")))
        assertNull(CloudSync.turnFromServer(serverTurn(uuid(75), "answered", """[{"t":"end"}]""")), "nothing to show")
        assertNull(CloudSync.turnFromServer(StrictJson.parse("""{"turn_id":"x","outcome":"answered"}""") as JsonValue.JObject))
    }

    @Test
    fun serverCheckinTurnsCarryTheirSlotAndPromptAndOldAppsFieldsStayOptional() {
        fun checkinTurn(id: String, outcome: String, lines: String, checkin: String) = StrictJson.parse(
            """{"turn_id":"$id","created_at":${now.toEpochMilliseconds() - 3_600_000},"outcome":"$outcome","question":"허리가 뻐근해요","lines":$lines$checkin}""",
        ) as JsonValue.JObject
        val everyday = CloudSync.turnFromServer(
            checkinTurn(uuid(80), "checkin", """[{"t":"general","text":"말씀해 주셔서 고마워요. 기록해 둘게요."},{"t":"end"}]""", ""","checkin":{"slot":"night","prompt":"오늘 하루 몸은 어떠셨어요?"}"""),
        )
        assertEquals("checkin_night", everyday?.origin)
        assertEquals("오늘 하루 몸은 어떠셨어요?", everyday?.prompt)
        assertEquals("checkin", everyday?.outcome)
        assertEquals(listOf<StoredSegment>(StoredSegment.General("말씀해 주셔서 고마워요. 기록해 둘게요.")), everyday?.segments)
        assertTrue(everyday!!.checkinOnly)

        val emergency = CloudSync.turnFromServer(
            checkinTurn(uuid(81), "emergency", """[{"t":"stop","reason":"emergency","notice":{"code":"emergency","text":"…","ids":[]}}]""", ""","checkin":{"slot":"morning","prompt":"좋은 아침이에요. 오늘 몸은 어떠세요?"}"""),
        )
        assertEquals("checkin_morning", emergency?.origin)
        assertEquals(listOf<StoredSegment>(StoredSegment.Fixed("emergency")), emergency?.segments)

        // a turn without the field (every /v1/ask turn, rows from before the check-in) stays an ordinary turn
        val plain = CloudSync.turnFromServer(checkinTurn(uuid(82), "answered", """[{"t":"general","text":"답"},{"t":"end"}]""", ""))
        assertNull(plain?.origin)
        assertNull(plain?.prompt)
        // a check-in outcome without its question, or with an unknown slot, is not shown
        assertNull(CloudSync.turnFromServer(checkinTurn(uuid(83), "checkin", """[{"t":"general","text":"답"},{"t":"end"}]""", "")))
        assertNull(CloudSync.turnFromServer(checkinTurn(uuid(84), "checkin", """[{"t":"general","text":"답"},{"t":"end"}]""", ""","checkin":{"slot":"noon","prompt":"x"}""")))
    }

    // ---- scheduling: single flight, backoff, wake ------------------------------------------------------------

    @Test
    fun backoffStepsAndCapWithJitter() {
        val r = Random(1)
        val bases = listOf(1_000L, 5_000L, 30_000L, 300_000L, 1_800_000L, 1_800_000L, 1_800_000L)
        bases.forEachIndexed { i, base ->
            val ms = CloudSync.backoffMs(i, r)
            assertTrue(ms in base..(base + base / 4), "step $i: $ms")
        }
    }

    @Test
    fun failedRunsWaitLongerEachTimeAndAFinalSuccessStopsTheLoop() = runTest {
        val rig = Rig(backgroundScope, sleep = { delay(it) })
        rig.care.seed()
        rig.local.bound = ref
        rig.backend.fail = AuthFailure.NETWORK
        rig.backend.failOn = "events"
        rig.sync.request()
        runCurrent()
        assertEquals(1, rig.backend.calls.count { it == "events" })
        testScheduler.advanceTimeBy(1_300)
        runCurrent()
        assertEquals(2, rig.backend.calls.count { it == "events" })
        rig.backend.fail = null
        testScheduler.advanceTimeBy(6_300)
        runCurrent()
        assertEquals(3, rig.backend.calls.count { it == "events" })
        assertTrue(rig.care.pending(100).isEmpty())
        assertEquals(2, rig.sleeps.size)
        assertTrue(rig.sleeps[0] in 1_000L..1_250L && rig.sleeps[1] in 5_000L..6_250L, "${rig.sleeps}")
        testScheduler.advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(3, rig.backend.calls.count { it == "events" }, "no polling after success")
    }

    @Test
    fun aRequestDuringTheWaitRetriesAtOnce() = runTest {
        val rig = Rig(backgroundScope, sleep = { delay(it) })
        rig.care.seed()
        rig.local.bound = ref
        rig.backend.fail = AuthFailure.NETWORK
        rig.backend.failOn = "events"
        rig.sync.request()
        runCurrent()
        assertEquals(1, rig.backend.calls.count { it == "events" })
        rig.backend.fail = null
        rig.sync.request() // e.g. the app came back to the foreground
        runCurrent()
        assertEquals(2, rig.backend.calls.count { it == "events" }, "no need to wait the backoff out")
        assertTrue(rig.care.pending(100).isEmpty())
    }

    @Test
    fun requestsDuringARunCollapseIntoOneMoreRun() = runTest {
        val rig = Rig(backgroundScope)
        rig.local.bound = ref
        var gate = true
        val backend = rig.backend
        val slow = CloudSync(
            object : CloudBackend by backend {
                override suspend fun accountRef(token: String): String {
                    while (gate) delay(10)
                    return backend.accountRef(token)
                }
            },
            { "t" }, { false }, {}, rig.care, rig.local, rig.history, { now }, backgroundScope,
        )
        slow.request()
        runCurrent()
        repeat(5) { slow.request() }
        runCurrent()
        gate = false
        testScheduler.advanceTimeBy(100)
        runCurrent()
        assertEquals(2, backend.calls.count { it == "me" }, "one run plus exactly one more")
    }

}
