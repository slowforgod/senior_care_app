package carefull.data.sql

import carefull.app.DeviceDataEraser
import carefull.checkin.CheckinDayState
import carefull.checkin.CheckinSettings
import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinSlotSetting
import carefull.domain.care.PersistenceException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.assertNull
import carefull.app.PhasedDeviceData
import carefull.auth.DeviceClaim
import carefull.contract.AlarmType
import carefull.contract.SyncEvent
import carefull.core.json.JsonValue
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.alarm.NoopMedicationNotifier
import carefull.fixtures.FixedAppClock
import carefull.sync.CloudBackend
import carefull.sync.CloudRecords
import carefull.sync.CloudSync
import kotlinx.coroutines.CompletableDeferred
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.SaveScheduleCommand
import carefull.data.engine.CareEngine
import carefull.data.engine.CareState
import carefull.platform.PersistenceFailure
import carefull.qa.history.QaInput
import carefull.qa.history.QaRetention
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * T-STO-1 (spec §12.1): `qa_turn` encrypted storage, per-turn/all delete, 7-day retention, `qa_profile`, the v1 → v2
 * migration and "delete all data" wiping Q&A in the same transaction. Real encrypted SQLite, bound per platform.
 */
@OptIn(ExperimentalTime::class)
abstract class SqlQaHistorySuite {
    abstract fun newEnv(): SqlNativeEnv

    private val envs = mutableListOf<SqlNativeEnv>()
    private fun env(): SqlNativeEnv = newEnv().also { envs += it }

    @AfterTest
    fun tearDown() {
        envs.forEach { runCatching { it.cleanUp() } }
        envs.clear()
    }

    private val t0 = Instant.parse("2026-11-27T03:00:00Z")
    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    /** Unlikely to appear in ciphertext by chance; used as the plaintext detector for questions. */
    private val marker = "혈압약먹는시간질문마커QX7"

    private fun turn(n: Int, at: Instant, question: String = "질문 $n", segments: List<StoredSegment> = defaultSegments()) =
        QaTurn(uuid(n), at, question, QaInput.VOICE, segments, "completed", "rules-1", "a".repeat(64))

    private fun defaultSegments() = listOf(
        StoredSegment.Sourced("질병관리청 자료를 보면, 싱겁게 드시는 게 좋아요.", listOf("kdca:6765#2", "kdca:6765#3"), "질병관리청 · 고혈압 · 2024-01-01"),
        StoredSegment.General("이건 AI의 일반적인 설명인데요, 꾸준함이 중요해요."),
        StoredSegment.Fixed("answer_incomplete"),
    )

    private suspend fun <T> withStore(e: SqlNativeEnv, block: suspend (SqlCareStore) -> T): T {
        val f = e.openFixture()
        try {
            return block(f.store)
        } finally {
            f.close()
        }
    }

    @Test
    fun savedTurnRoundTripsAfterReopenWithSegmentsInOrder() = runTest(timeout = 5.minutes) {
        val e = env()
        val saved = turn(1, t0)
        withStore(e) { it.saveTurn(saved, listOf("식이", "식이", "운동")) }
        val back = withStore(e) { it.turns(t0 + 1.hours) }
        assertEquals(listOf(saved), back)
    }

    @Test
    fun turnsAreNewestFirstAndExpiredOnesAreHiddenThenPurged() = runTest(timeout = 5.minutes) {
        val e = env()
        val now = t0 + 10.days
        withStore(e) { s ->
            s.saveTurn(turn(1, t0), emptyList()) // 10 days old
            s.saveTurn(turn(2, now - 2.days), emptyList())
            s.saveTurn(turn(3, now - 1.hours), emptyList())
            assertEquals(listOf(uuid(3), uuid(2)), s.turns(now).map { it.id })
            assertEquals(1, s.purgeExpired(now))
            assertEquals(0, s.purgeExpired(now))
        }
        // the purged row is really gone, even with an earlier "now" whose window would still include it
        assertEquals(listOf(uuid(3), uuid(2)), withStore(e) { it.turns(now - 2.days).map { t -> t.id } })
        assertTrue(QaRetention.cutoff(now) == now - 7.days)
    }

    @Test
    fun deleteOneAndDeleteAllTurnsKeepTheProfile() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveTurn(turn(1, t0), listOf("식이"))
            s.saveTurn(turn(2, t0 + 1.minutes), listOf("운동"))
            s.deleteTurn(uuid(1))
            assertEquals(listOf(uuid(2)), s.turns(t0 + 1.hours).map { it.id })
            s.deleteAllTurns(t0 + 1.hours)
            assertEquals(emptyList(), s.turns(t0 + 1.hours))
            val p = s.profile()
            assertEquals(setOf("식이", "운동"), p.topics.map { it.topic }.toSet())
            assertEquals(listOf("kdca:6765#2", "kdca:6765#3"), p.chunks.map { it.chunkId }.sorted())
            assertEquals(2L, p.chunks.first().count)
        }
    }

    @Test
    fun profileCountsTopicsAndKeepsOnlyTheTopTwentyChunks() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveTurn(turn(1, t0, segments = listOf(StoredSegment.Sourced("a", listOf("hot"), "l"))), listOf("식이", "식이", "약 일반"))
            s.saveTurn(turn(2, t0 + 1.minutes, segments = listOf(StoredSegment.Sourced("a", listOf("hot"), "l"))), listOf("식이"))
            (3..30).forEach { n ->
                s.saveTurn(turn(n, t0 + n.minutes, segments = listOf(StoredSegment.Sourced("a", listOf("c$n"), "l"))), emptyList())
            }
            val p = s.profile()
            assertEquals(listOf("식이" to 3L, "약 일반" to 1L), p.topics.map { it.topic to it.count })
            assertEquals(QaRetention.MAX_CHUNKS, p.chunks.size)
            assertEquals("hot" to 2L, p.chunks.first().let { it.chunkId to it.count })
            // most recent single citations win the remaining places
            assertTrue(p.chunks.any { it.chunkId == "c30" })
            assertFalse(p.chunks.any { it.chunkId == "c3" })

            s.deleteTopic("식이")
            s.deleteCitedChunk("hot")
            val q = s.profile()
            assertEquals(listOf("약 일반"), q.topics.map { it.topic })
            assertFalse(q.chunks.any { it.chunkId == "hot" })
            s.clearProfile()
            assertEquals(0, s.profile().topics.size + s.profile().chunks.size)
        }
    }

    @Test
    fun deleteAllDataWipesQaInTheSameTransaction() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveSchedule(schedule(1, 0))
            s.saveTurn(turn(2, t0), listOf("식이"))
            s.setConditions(setOf("hypertension"), t0)
            val gen = s.observeSnapshot().first().generation
            assertIs<MutationResult.Success>(s.deleteAll(DeleteAllCommand(uuid(3), gen, t0)))
        }
        withStore(e) { s ->
            assertEquals(emptySet(), s.conditions())
            assertEquals(emptyList(), s.turns(t0 + 1.hours))
            assertEquals(0, s.profile().topics.size + s.profile().chunks.size)
        }
    }

    @Test
    fun failedDeleteAllRollsBackQaToo() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { it.saveTurn(turn(1, t0), listOf("식이")) }
        val f = e.openFixture(SqlStoreHooks(beforeCommit = { throw IllegalStateException("injected") }))
        try {
            val gen = f.store.observeSnapshot().first().generation
            assertFailsWith<Exception> { f.store.deleteAll(DeleteAllCommand(uuid(9), gen, t0)) }
        } finally {
            f.close()
        }
        assertEquals(listOf(uuid(1)), withStore(e) { it.turns(t0 + 1.hours).map { t -> t.id } })
    }

    @Test
    fun questionTextIsNotInTheRawFiles() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { it.saveTurn(turn(1, t0, question = marker), emptyList()) }
        val needle = marker.encodeToByteArray()
        e.artifacts().forEach { (name, b) -> assertFalse(contains(b, needle), "$name contains the question in plaintext") }
        assertEquals(marker, withStore(e) { it.turns(t0).single().question })
    }

    @Test
    fun exactV1StoreIsMigratedKeepingCareData() = runTest(timeout = 5.minutes) {
        val e = env()
        LegacyStoreFixture.seed(e, legacyCare(keepPeriods = false))
        // Turn the fresh store back into an exact v1 store.
        e.tamper(
            *LegacyStoreFixture.V7_DROP, *V6_DROP,
            "ALTER TABLE record_current DROP COLUMN start_date", "ALTER TABLE record_current DROP COLUMN end_date",
            "ALTER TABLE record_history DROP COLUMN start_date", "ALTER TABLE record_history DROP COLUMN end_date",
            "ALTER TABLE outbox DROP COLUMN start_date", "ALTER TABLE outbox DROP COLUMN end_date",
            "DROP TABLE qa_segment", "DROP TABLE qa_turn", "DROP TABLE qa_topic", "DROP TABLE qa_chunk", "DROP TABLE qa_condition",
            "DROP TABLE cloud_state", "UPDATE store_meta SET schema_version = 1", "PRAGMA user_version = 1",
        )
        withStore(e) { s ->
            assertEquals(3, s.observeSnapshot().first().meals.size, "care data survives the migration")
            s.saveTurn(turn(2, t0), emptyList())
        }
        assertEquals(listOf(uuid(2)), withStore(e) { it.turns(t0).map { t -> t.id } })
    }

    @Test
    fun exactV2StoreGainsConditionsKeepingTurns() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { it.saveTurn(turn(1, t0), emptyList()) }
        e.tamper(
            *LegacyStoreFixture.V7_DROP, *V6_DROP,
            "ALTER TABLE record_current DROP COLUMN start_date", "ALTER TABLE record_current DROP COLUMN end_date",
            "ALTER TABLE record_history DROP COLUMN start_date", "ALTER TABLE record_history DROP COLUMN end_date",
            "ALTER TABLE outbox DROP COLUMN start_date", "ALTER TABLE outbox DROP COLUMN end_date",
            "DROP TABLE qa_condition", "DROP TABLE cloud_state", "UPDATE store_meta SET schema_version = 2", "PRAGMA user_version = 2",
        )
        withStore(e) { s ->
            assertEquals(listOf(uuid(1)), s.turns(t0).map { it.id }, "turns survive the v3 migration")
            assertEquals(emptySet(), s.conditions())
            s.setConditions(setOf("hypertension"), t0)
        }
        assertEquals(setOf("hypertension"), withStore(e) { it.conditions() })
    }

    @Test
    fun exactV3StoreGainsPeriodColumnsKeepingCareAndQaData() = runTest(timeout = 5.minutes) {
        val e = env()
        LegacyStoreFixture.seed(e, legacyCare(keepPeriods = false))
        withStore(e) { s ->
            s.saveTurn(turn(2, t0), emptyList())
            s.setConditions(setOf("hypertension"), t0)
        }
        // Turn the fresh store back into an exact v3 store (the version 현's iPhone has).
        e.tamper(
            *LegacyStoreFixture.V7_DROP, *V6_DROP,
            "ALTER TABLE record_current DROP COLUMN start_date", "ALTER TABLE record_current DROP COLUMN end_date",
            "ALTER TABLE record_history DROP COLUMN start_date", "ALTER TABLE record_history DROP COLUMN end_date",
            "ALTER TABLE outbox DROP COLUMN start_date", "ALTER TABLE outbox DROP COLUMN end_date",
            "DROP TABLE cloud_state", "UPDATE store_meta SET schema_version = 3", "PRAGMA user_version = 3",
        )
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            assertEquals(3, snap.meals.size, "care data survives the v4 migration")
            assertEquals(emptyList(), snap.envelopes, "alarms without a period are no envelope (T2-Q9)")
            assertEquals(listOf(uuid(2)), s.turns(t0).map { it.id })
            assertEquals(setOf("hypertension"), s.conditions())
            val period = MedicationPeriod(LocalDate(2026, 11, 27), LocalDate(2026, 12, 10))
            assertIs<MutationResult.Success>(s.saveSchedule(schedule(3, snap.generation).copy(period = period)))
        }
        assertEquals(
            MedicationPeriod(LocalDate(2026, 11, 27), LocalDate(2026, 12, 10)),
            withStore(e) { it.observeSnapshot().first().envelopes.single().period },
            "the period is stored in the new columns and read back after reopening",
        )
    }

    @Test
    fun exactV4StoreGainsCloudStateKeepingEverythingAndQueuesWork() = runTest(timeout = 5.minutes) {
        val e = env()
        LegacyStoreFixture.seed(e, legacyCare(keepPeriods = true))
        withStore(e) { s ->
            s.saveTurn(turn(2, t0), emptyList())
            s.setConditions(setOf("hypertension"), t0)
        }
        // Turn the fresh store back into an exact v4 store (the version before cloud-history).
        e.tamper(*LegacyStoreFixture.V7_DROP, *V6_DROP, "DROP TABLE cloud_state", "UPDATE store_meta SET schema_version = 4", "PRAGMA user_version = 4")
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            assertEquals(3, snap.meals.size, "care data survives the v5 migration")
            assertTrue(s.pending(100).isNotEmpty(), "the outbox written before the migration is still there to send")
            assertEquals(listOf(uuid(2)), s.turns(t0).map { it.id })
            assertEquals(setOf("hypertension"), s.conditions())
            assertEquals(emptyList(), s.pendingTurnDeletes())
            assertEquals(null, s.conditionsMarker(), "a migrated store has no pending condition push")
            assertEquals(null, s.owner())
            s.deleteTurn(uuid(2))
        }
        assertEquals(listOf(uuid(2)), withStore(e) { it.pendingTurnDeletes() })
    }

    @Test
    fun exactV5StoreGainsCheckinTablesAndTurnColumnsKeepingEverything() = runTest(timeout = 5.minutes) {
        val e = env()
        LegacyStoreFixture.seed(e, legacyCare(keepPeriods = true))
        withStore(e) { s ->
            s.saveTurn(turn(2, t0), emptyList())
            s.setConditions(setOf("hypertension"), t0)
        }
        // Turn the fresh store back into an exact v5 store (the version before the check-in).
        e.tamper(*LegacyStoreFixture.V7_DROP, *V6_DROP, "UPDATE store_meta SET schema_version = 5", "PRAGMA user_version = 5")
        withStore(e) { s ->
            assertEquals(3, s.observeSnapshot().first().meals.size, "care data survives the v6 migration")
            val old = s.turns(t0).single()
            assertEquals(uuid(2), old.id)
            assertNull(old.origin, "a row from before the migration is an ordinary turn")
            assertNull(old.prompt)
            assertEquals(setOf("hypertension"), s.conditions())
            assertNull(s.settings(), "nothing saved yet: the defaults apply")
            assertEquals(CheckinDayState.None, s.dayState(LocalDate(2026, 12, 8), CheckinSlot.MORNING))
        }
    }

    @Test
    fun checkinTurnRoundTripsWithOriginAndPrompt() = runTest(timeout = 5.minutes) {
        val e = env()
        val saved = QaTurn(
            uuid(7), t0, "머리가 조금 아파요", QaInput.TEXT, listOf(StoredSegment.General("말씀해 주셔서 고마워요. 기록해 둘게요.")),
            "checkin", "rules-1", "a".repeat(64), origin = "checkin_morning", prompt = CheckinSlot.MORNING.prompt,
        )
        withStore(e) { it.saveTurn(saved, emptyList()) }
        assertEquals(listOf(saved), withStore(e) { it.turns(t0 + 1.hours) })
        // an origin without a prompt (or an unknown origin) is not a valid row
        withStore(e) { s ->
            assertFailsWith<PersistenceException> { s.saveTurn(saved.copy(id = uuid(8), prompt = null), emptyList()) }
            assertFailsWith<PersistenceException> { s.saveTurn(saved.copy(id = uuid(9), origin = "checkin_noon"), emptyList()) }
        }
    }

    @Test
    fun checkinSettingsAndDaysAreStoredOncePerSlotAndDayAndWipedByDeleteAll() = runTest(timeout = 5.minutes) {
        val e = env()
        val mine = CheckinSettings(CheckinSlotSetting(true, LocalTime(7, 30)), CheckinSlotSetting(false, LocalTime(22, 5)))
        val d = LocalDate(2026, 12, 8)
        withStore(e) { s ->
            assertNull(s.settings())
            s.saveSettings(mine)
            assertEquals(mine, s.settings())
            assertTrue(s.markDay(d, CheckinSlot.MORNING, CheckinDayState.Skipped))
            assertFalse(s.markDay(d, CheckinSlot.MORNING, CheckinDayState.Answered), "first write wins")
            assertTrue(s.markDay(d, CheckinSlot.NIGHT, CheckinDayState.Answered))
            assertFailsWith<PersistenceException> { s.saveSettings(CheckinSettings(CheckinSlotSetting(true, LocalTime(22, 0)), CheckinSlotSetting(true, LocalTime(21, 0)))) }
        }
        withStore(e) { s ->
            assertEquals(mine, s.settings(), "survives reopening")
            assertEquals(CheckinDayState.Skipped, s.dayState(d, CheckinSlot.MORNING))
            assertEquals(CheckinDayState.Answered, s.dayState(d, CheckinSlot.NIGHT))
            // rows older than 30 days are dropped on the next write
            assertTrue(s.markDay(d.plus(40, DateTimeUnit.DAY), CheckinSlot.MORNING, CheckinDayState.Answered))
            assertEquals(CheckinDayState.None, s.dayState(d, CheckinSlot.MORNING))
            val current = s.observeSnapshot().first()
            assertIs<MutationResult.Success>(s.deleteAll(DeleteAllCommand(uuid(30), current.generation, t0)))
            assertEquals(CheckinSettings.defaults(false), s.settings(), "delete all data wipes the settings to the defaults with both slots off (never back on by itself)")
            assertEquals(CheckinDayState.None, s.dayState(d.plus(40, DateTimeUnit.DAY), CheckinSlot.MORNING))
        }
    }

    @Test
    fun cloudStateQueuesDeletesConditionsAndOwnerInTheSameTransaction() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveTurn(turn(1, t0), emptyList())
            s.saveTurn(turn(2, t0), emptyList())
            s.deleteTurn(uuid(1))
            assertEquals(listOf(uuid(1)), s.pendingTurnDeletes())
            s.deleteAllTurns(t0)
            val all = "*:${t0.toEpochMilliseconds()}"
            assertEquals(listOf(all), s.pendingTurnDeletes(), "delete-all (with its time) replaces the single deletes")
            s.deleteTurn(uuid(3))
            assertEquals(listOf(all, uuid(3)), s.pendingTurnDeletes(), "a later single delete is queued too: the delete-all stops at its time")
            s.deleteAllTurns(t0 + 1.minutes)
            assertEquals(listOf("*:${(t0 + 1.minutes).toEpochMilliseconds()}"), s.pendingTurnDeletes(), "the newer delete-all covers both")
            s.clearTurnDelete(s.pendingTurnDeletes().single())
            assertEquals(emptyList(), s.pendingTurnDeletes())

            s.setConditions(setOf("hypertension"), t0)
            val first = s.conditionsMarker()
            s.setConditions(setOf("hypertension", "diabetes"), t0)
            val second = s.conditionsMarker()
            assertTrue(first != null && second != null && first != second, "each change gets a new marker")
            s.clearConditionsMarker(first!!)
            assertEquals(second, s.conditionsMarker(), "clearing an old marker keeps the newer change pending")
            s.clearConditionsMarker(second!!)
            assertEquals(null, s.conditionsMarker())

            s.restoreConditions(setOf("diabetes"), t0)
            assertEquals(setOf("diabetes"), s.conditions())
            assertEquals(null, s.conditionsMarker(), "a restored set is not pushed back")

            assertEquals(false, s.restorePending())
            s.bindOwner("a".repeat(64))
            assertEquals(true, s.restorePending(), "binding marks the restore as pending")
            s.restoreDone()
            assertEquals(false, s.restorePending())
            s.bindOwner("b".repeat(64))
            assertEquals("b".repeat(64), s.owner())
            assertEquals(true, s.restorePending())
        }
        // all of it is durable
        withStore(e) { s ->
            assertEquals("b".repeat(64), s.owner())
            assertEquals(true, s.restorePending(), "the pending restore survives a restart")
            s.saveSchedule(schedule(4, 0))
            s.deleteAllTurns(t0)
            s.setConditions(setOf("hypertension"), t0)
            assertTrue(s.pending(100).isNotEmpty())
            s.forgetCloud()
            assertEquals(emptyList(), s.pending(100), "withdrawal drops unsent events")
            assertEquals(emptyList(), s.pendingTurnDeletes())
            assertEquals(null, s.conditionsMarker())
            assertEquals(null, s.owner())
            assertEquals(false, s.restorePending())
            assertEquals(3, s.observeSnapshot().first().meals.size, "forgetCloud touches no records (the eraser deletes them)")
        }
        withStore(e) { s ->
            assertEquals(emptyList(), s.pending(100))
            assertEquals(null, s.owner())
        }
    }

    /** Records every relay call; answers as an account with nothing on the server. */
    private class RecordingBackend(private val ref: String) : CloudBackend {
        val calls = mutableListOf<String>()
        override suspend fun accountRef(token: String): String = ref.also { calls += "me" }
        override suspend fun sendEvents(token: String, events: List<SyncEvent>): List<String> {
            calls += "events:" + events.joinToString { it.operation.name }
            return events.map { "applied" }
        }
        override suspend fun records(token: String) = CloudRecords(emptyList(), emptyMap(), emptySet()).also { calls += "records" }
        override suspend fun putConditions(token: String, codes: Set<String>) { calls += "conditions" }
        override suspend fun conversations(token: String): List<JsonValue.JObject> = emptyList<JsonValue.JObject>().also { calls += "conversations" }
        override suspend fun deleteConversation(token: String, turnId: String) { calls += "delete:$turnId" }
        override suspend fun deleteAllConversations(token: String, before: Instant?, sentAt: Instant) { calls += "delete:*" }
    }

    /**
     * Review F9: the phone is bound to A; B pressed "기록 지우고 계속하기" and the app was killed right after the eraser's
     * medication step (A's tombstones and the delete-all queued, owner not yet forgotten in the old order). Real
     * encrypted SQLite, closed and reopened as after a kill; then A signs in through the App.kt wiring.
     */
    @Test
    fun anEraseKilledAfterTheMedicationStepSendsNothingOfTheOldAccountAndIsFinishedAtItsNextLogin() = runTest(timeout = 5.minutes) {
        val e = env()
        val a = "a".repeat(64)
        withStore(e) { s ->
            s.bindOwner(a)
            s.restoreDone()
            s.saveSchedule(schedule(1, 0))
            s.acknowledge(s.pending(100).map { it.eventId }.toSet()) // already on A's server
            s.saveTurn(turn(2, t0), emptyList())
            s.setConditions(setOf("hypertension"), t0)
            // DeviceDataEraser's first writes, then the kill
            s.beginErase()
            assertEquals(emptyList(), s.pending(100))
            assertEquals(null, s.conditionsMarker(), "beginErase drops the queued work with the marker")
            val r = s.deleteAll(DeleteAllCommand(uuid(3), s.observeSnapshot().first().generation, t0))
            assertTrue(r is MutationResult.Success)
            assertTrue(s.pending(100).isNotEmpty(), "the medication step queued A's tombstones")
            assertTrue(s.pendingTurnDeletes().isNotEmpty(), "and A's delete-all")
        }
        withStore(e) { s ->
            assertTrue(s.erasePending(), "the marker survived the kill")
            val backend = RecordingBackend(a)
            val sync = CloudSync(backend, { "token-a" }, { false }, {}, s, s, s, { t0 }, this)
            assertEquals(CloudSync.Outcome.Stop, sync.runOnce())
            assertEquals(emptyList(), backend.calls, "a signed-in A sends nothing while the erase is unfinished")

            // A signs in: App.kt's claim wiring finishes the erase before binding
            var n = 100
            val ids = object : IdGenerator { override fun newId() = uuid(++n) }
            val data = PhasedDeviceData(
                CompletableDeferred(s),
                stopScreens = { null },
                forgetMemory = {},
                erase = { st -> DeviceDataEraser(st, st, NoopMedicationNotifier, FixedAppClock(t0), ids, st).erase() },
                rebuild = {},
                bind = { st, ref -> if (st.owner() == null) { st.bindOwner(ref); true } else st.owner() == ref },
                erasing = { it.erasePending() },
            )
            assertEquals(DeviceClaim.Ours, data.claim(a))
            assertFalse(s.erasePending())
            assertEquals(a, s.owner())
            assertEquals(emptyList(), s.pending(100))
            assertEquals(emptyList(), s.pendingTurnDeletes())
            assertEquals(null, s.conditionsMarker())
            assertTrue(s.observeSnapshot().first().meals.isEmpty() && s.turns(t0).isEmpty() && s.conditions().isEmpty(), "erase finished")

            assertEquals(CloudSync.Outcome.Done, sync.runOnce())
            assertEquals(listOf("me", "records", "conversations"), backend.calls, "only A's restore: no delete or tombstone sent")
        }
    }

    @Test
    fun beginEraseIsOneDurableWriteEvenWithAnEmptyOutbox() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.bindOwner("a".repeat(64))
            assertEquals(emptyList(), s.pending(100))
            s.beginErase()
        }
        withStore(e) { s ->
            assertTrue(s.erasePending())
            assertEquals(null, s.owner(), "the binding goes with the marker")
            assertEquals(false, s.restorePending())
            s.saveSchedule(schedule(4, 0))
            s.forgetCloud()
            assertTrue(s.erasePending(), "forgetCloud keeps the marker")
            assertEquals(emptyList(), s.pending(100))
            s.eraseDone()
            assertFalse(s.erasePending())
        }
    }

    @Test
    fun deleteAllDataQueuesTheServerDeleteAndAnEmptyConditionsPush() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveSchedule(schedule(1, 0))
            s.saveTurn(turn(2, t0), emptyList())
            s.setConditions(setOf("hypertension"), t0)
            s.clearConditionsMarker(s.conditionsMarker()!!)
            val gen = s.observeSnapshot().first().generation
            assertIs<MutationResult.Success>(s.deleteAll(DeleteAllCommand(uuid(9), gen, t0)))
        }
        withStore(e) { s ->
            assertEquals(listOf("*:${t0.toEpochMilliseconds()}"), s.pendingTurnDeletes(), "up to the delete-all command's time")
            assertTrue(s.conditionsMarker() != null)
            assertEquals(emptySet(), s.conditions())
        }
    }

    @Test
    fun restoredRecordsSurviveReopen() = runTest(timeout = 5.minutes) {
        val source = env()
        val server = withStore(source) { s ->
            s.saveSchedule(schedule(1, 0))
            s.pending(100).groupBy { it.recordId }.values.map { e -> e.maxBy { it.revision } }
        }
        val e = env()
        val want = withStore(source) { it.observeSnapshot().first() }
        withStore(e) { s -> assertEquals(server.size, s.restoreSnapshot(server, mapOf(uuid(77) to 3L))) }
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            assertEquals(want.meals, snap.meals)
            assertEquals(want.alarms, snap.alarms)
            assertEquals(emptyList(), s.pending(100))
            assertEquals(null, s.restoreSnapshot(server, emptyMap()))
        }
    }

    @Test
    fun openEndedPeriodRoundTripsWithNullEndDate() = runTest(timeout = 5.minutes) {
        val e = env()
        val period = MedicationPeriod(LocalDate(2026, 11, 27), null)
        withStore(e) { assertIs<MutationResult.Success>(it.saveSchedule(schedule(1, 0).copy(period = period))) }
        assertEquals(period, withStore(e) { it.observeSnapshot().first().envelopes.single().period })
    }

    @Test
    fun conditionsAreReplacedAndValidated() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { s ->
            s.setConditions(setOf("hypertension", "diabetes"), t0)
            s.setConditions(setOf("hypertension"), t0)
            assertEquals(setOf("hypertension"), s.conditions())
            s.setConditions(emptySet(), t0)
            assertEquals(emptySet(), s.conditions())
            assertFailsWith<Exception> { s.setConditions(setOf("Robert'); DROP"), t0) }
        }
    }

    @Test
    fun v1StoreWithExtraTableIsNotMigrated() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { }
        e.tamper(
            *LegacyStoreFixture.V7_DROP, *V6_DROP,
            "ALTER TABLE record_current DROP COLUMN start_date", "ALTER TABLE record_current DROP COLUMN end_date",
            "ALTER TABLE record_history DROP COLUMN start_date", "ALTER TABLE record_history DROP COLUMN end_date",
            "ALTER TABLE outbox DROP COLUMN start_date", "ALTER TABLE outbox DROP COLUMN end_date",
            "DROP TABLE qa_segment", "DROP TABLE qa_turn", "DROP TABLE qa_topic", "DROP TABLE qa_condition",
            "DROP TABLE cloud_state", "UPDATE store_meta SET schema_version = 1", "PRAGMA user_version = 1",
        )
        // qa_chunk is left over: not an exact v1 store
        val failure = assertFailsWith<SqlStoreException> { e.openFixture() }
        assertEquals(PersistenceFailure.UnsupportedSchema, failure.failure)
    }

    // ---- v7: the existing schedule becomes `약봉투 1` (pill envelopes, AC-20) ------------------------------------

    /** A v6 user's data: one schedule (open-ended), tomorrow's breakfast dose answered, everything still to be sent. */
    private fun legacyAnswered(): CareState {
        val saved = CareEngine.saveSchedule(CareState.Empty, schedule(1, 0)).state
        val dose = saved.records.values.first { it.payload is carefull.contract.SyncPayload.MedicationResult }
        val answered = CareEngine.recordResult(
            saved, carefull.domain.care.RecordResultCommand(uuid(2), saved.generation, t0, dose.recordId, carefull.contract.UserResult.Taken),
        ).state
        return LegacyStoreFixture.downgrade(answered)
    }

    private fun userVersion(e: SqlNativeEnv): Long {
        val session = e.openKeyedSession(create = false)
        try {
            return SqlStateCodec.userVersion(session)
        } finally {
            session.close()
        }
    }

    @Test
    fun exactV6StoreBecomesEnvelopeOneKeepingRecordsHistoryAndOutbox() = runTest(timeout = 5.minutes) {
        val e = env()
        val legacy = legacyAnswered()
        LegacyStoreFixture.writeV6(e, legacy)
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            val envelope = snap.envelopes.single()
            assertEquals(carefull.contract.LEGACY_SCHEDULE_ID, envelope.scheduleId)
            assertEquals(1, envelope.labelNumber)
            assertEquals(MedicationPeriod(LocalDate(2026, 11, 27), null), envelope.period)
            assertEquals(2, snap.nextLabelNumber, "the next envelope is 약봉투 2")
            assertEquals(3, snap.meals.size)
            val dose = snap.occurrences.single()
            assertEquals(envelope.alarms.single().recordId, dose.alarmRecordId, "the answered dose stays linked to its alarm")
            assertEquals(carefull.contract.UserResult.Taken, dose.userResult)
            assertEquals(legacy.outbox, s.pending(1000), "unsent v1.0 events are sent as they were")
            assertTrue(s.pending(1000).all { it.schemaVersion == carefull.contract.SchemaVersion.V1_0 })
        }
        assertEquals(7L, userVersion(e))
        // a notification scheduled by the old app (envelope-free key) still records on the migrated alarm
        withStore(e) { s ->
            val r = s.recordAlarmResult(
                carefull.domain.care.RecordAlarmResultCommand(
                    uuid(3), t0, listOf("alarm:after_meal:breakfast"), Instant.parse("2026-11-27T23:30:00Z"), TimeZone.of("Asia/Seoul"),
                    carefull.contract.UserResult.Skipped,
                ),
            )
            assertIs<MutationResult.Success>(r)
            val answered = s.observeSnapshot().first().occurrences.single()
            assertEquals(carefull.contract.UserResult.Skipped, answered.userResult)
            val event = s.pending(1000).last()
            assertEquals(carefull.contract.SchemaVersion.V1_1, event.schemaVersion, "new events are v1.1")
            assertEquals(carefull.contract.LEGACY_SCHEDULE_ID, (event.payload as carefull.contract.SyncPayload.MedicationResult).scheduleId)
        }
    }

    @Test
    fun failedV7MigrationLeavesTheV6StoreAsItWasAndTheNextOpenMigrates() = runTest(timeout = 5.minutes) {
        val e = env()
        LegacyStoreFixture.writeV6(e, legacyAnswered())
        val before = e.databaseBytes()
        val failure = assertFailsWith<SqlStoreException> { e.openFixture(SqlStoreHooks(beforeCommit = { error("power cut") })) }
        assertEquals(PersistenceFailure.DatabaseReadFailed, failure.failure)
        assertEquals(6L, userVersion(e), "rolled back: still v6")
        assertTrue(before != null)
        withStore(e) { s -> assertEquals(1, s.observeSnapshot().first().envelopes.single().labelNumber) }
        assertEquals(7L, userVersion(e))
    }

    @Test
    fun v6StoreWithTwoPeriodsIsNotMigrated() = runTest(timeout = 5.minutes) {
        val e = env()
        val legacy = legacyAnswered()
        val extra = uuid(77)
        val period = carefull.contract.SyncPayload.MedicationPeriod("2026-11-28", null, "Asia/Seoul")
        val twoPeriods = legacy.copy(
            records = legacy.records + (extra to carefull.data.engine.RecordCurrent(extra, 1, period, "period2", null, t0)),
            history = legacy.history + carefull.data.engine.HistoryEntry(extra, 1, period, "device", t0),
        )
        LegacyStoreFixture.writeV6(e, twoPeriods)
        val failure = assertFailsWith<SqlStoreException> { e.openFixture() }
        assertEquals(PersistenceFailure.DatabaseReadFailed, failure.failure)
        assertEquals(6L, userVersion(e), "nothing was changed")
    }

    @Test
    fun v7SchemaHasEnvelopeColumnsAndNoMedicineText() = runTest(timeout = 5.minutes) {
        val e = env()
        withStore(e) { }
        val session = e.openKeyedSession(create = false)
        val columns = try {
            listOf("record_current", "record_history", "outbox").associateWith { t ->
                session.query("PRAGMA table_info($t)") { c -> buildList { while (c.next()) add(c.text("name")) } }
            }
        } finally {
            session.close()
        }
        for ((table, cols) in columns) {
            assertTrue(cols.containsAll(listOf("schedule_id", "envelope_no", "last_number")), table)
            assertTrue(cols.none { c -> listOf("medicine", "drug", "name", "_ml", "dose_amount", "storage").any { c.contains(it) } }, "$table: $cols (AC-22)")
        }
        assertTrue("schema_version" in columns.getValue("outbox"))
    }

    @Test
    fun envelopeNumbersAreNeverReusedAcrossReopen() = runTest(timeout = 5.minutes) {
        val e = env()
        fun envelope(op: Int, generation: Long) = schedule(op, generation)
        withStore(e) { s ->
            for (op in 1..3) assertIs<MutationResult.Success>(s.saveSchedule(envelope(op, s.observeSnapshot().first().generation)))
            val third = s.observeSnapshot().first().envelopes.single { it.labelNumber == 3 }
            assertIs<MutationResult.Success>(
                s.deleteSchedule(carefull.domain.care.DeleteScheduleCommand(uuid(10), s.observeSnapshot().first().generation, t0, third.scheduleId)),
            )
        }
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            assertEquals(listOf(1, 2), snap.envelopes.map { it.labelNumber })
            assertEquals(4, snap.nextLabelNumber, "약봉투 3 was deleted; the next one is 4, also after reopening (AC-17)")
            assertIs<MutationResult.Success>(s.saveSchedule(envelope(11, snap.generation)))
            assertEquals(listOf(1, 2, 4), s.observeSnapshot().first().envelopes.map { it.labelNumber })
        }
    }

    /** Turns a fresh v6 store back into the same store without the check-in additions (schema v6, 2026-12-07). */
    private val V6_DROP = arrayOf(
        "DROP TABLE checkin_setting", "DROP TABLE checkin_day",
        "ALTER TABLE qa_turn DROP COLUMN origin", "ALTER TABLE qa_turn DROP COLUMN prompt",
    )

    private fun schedule(op: Int, generation: Long) = SaveScheduleCommand(
        uuid(op), generation, t0, LocalDate(2026, 11, 27), TimeZone.of("Asia/Seoul"),
        mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30)),
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30)),
        MedicationPeriod(LocalDate(2026, 11, 27), null),
    )

    /** The care data an older app wrote: one schedule as the v6 engine stored it. */
    private fun legacyCare(keepPeriods: Boolean): CareState =
        LegacyStoreFixture.downgrade(CareEngine.saveSchedule(CareState.Empty, schedule(1, 0)).state, keepPeriods)

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
