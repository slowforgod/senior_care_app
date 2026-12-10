package carefull.data.sql

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.data.ApplySyncResult
import carefull.data.engine.CareState
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import carefull.platform.PersistenceFailure
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The real-SQL behavior suite, written once and bound to the platform drivers (Android emulator, iOS native).
 * Everything here talks to an actual encrypted SQLite file; the pure diff/validation rules are covered on the host by
 * [SqlStateCodecPlanTest].
 */
@OptIn(ExperimentalTime::class)
abstract class SqlNativeSuite {
    abstract fun newEnv(): SqlNativeEnv

    private val envs = mutableListOf<SqlNativeEnv>()
    protected fun env(): SqlNativeEnv = newEnv().also { envs += it }

    @AfterTest
    fun tearDownEnvs() {
        envs.forEach { runCatching { it.cleanUp() } }
        envs.clear()
    }

    // ---- fixtures ------------------------------------------------------------------------------------------

    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val t0 = Instant.parse("2026-10-06T20:00:00Z")
    private val date = LocalDate(2026, 10, 7)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val afterBreakfast = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)

    /** A legal existing field that is unlikely to occur by chance in encrypted bytes; used as the plaintext marker. */
    protected val markerZone = "Antarctica/DumontDUrville"
    private fun zone(id: String) = TimeZone.of(id)

    private fun save(op: Int, generation: Long, offset: Int = 30, zoneId: String = "Asia/Seoul") = SaveScheduleCommand(
        uuid(op), generation, t0, date, zone(zoneId), meals, listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, offset)),
        MedicationPeriod(date, date),
    )

    private suspend fun SqlCareStore.generation() = observeSnapshot().first().generation
    private suspend fun SqlCareStore.occurrenceId() = observeSnapshot().first().occurrences.first().recordId
    private suspend fun SqlCareStore.state(): CareState = committedState()

    private suspend fun <T> withStore(env: SqlNativeEnv, hooks: SqlStoreHooks = SqlStoreHooks.None, block: suspend (SqlCareStore) -> T): T {
        val f = env.openFixture(hooks)
        try {
            return block(f.store)
        } finally {
            f.close()
        }
    }

    private suspend fun stateOf(env: SqlNativeEnv): CareState = withStore(env) { it.state() }

    // ---- AC-07: real mid-transaction failures roll back the *complete* state (reopened from disk) ----------------

    private class Scenario(
        val name: String,
        val expectedPhases: List<String>,
        val setup: suspend (SqlCareStore) -> Unit,
        val command: suspend (SqlCareStore) -> Any?,
    )

    private val sixPhases = listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "store_meta")
    private val sevenPhases = listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "tombstone", "store_meta")

    private val scenarios = listOf(
        Scenario("save-from-empty", sixPhases, { }, { it.saveSchedule(save(1, 0)) }),
        Scenario(
            "resave-changed-offset", sixPhases,
            { it.saveSchedule(save(1, 0)) },
            { it.saveSchedule(save(2, it.generation(), offset = 45)) },
        ),
        Scenario(
            "record-result", sixPhases,
            { it.saveSchedule(save(1, 0)) },
            { it.recordResult(RecordResultCommand(uuid(2), it.generation(), t0, it.occurrenceId(), UserResult.Taken)) },
        ),
        Scenario(
            "delete-all", sevenPhases,
            {
                it.saveSchedule(save(1, 0))
                it.recordResult(RecordResultCommand(uuid(2), it.generation(), t0, it.occurrenceId(), UserResult.Skipped))
            },
            { it.deleteAll(DeleteAllCommand(uuid(3), it.generation(), t0)) },
        ),
    )

    @Test
    fun everyScenarioWritesTheExpectedPhasesSoEachInjectionPointIsReal() = runTest(timeout = 10.minutes) {
        for (s in scenarios) {
            val e = env()
            withStore(e) { s.setup(it) }
            val written = mutableListOf<String>()
            withStore(e, SqlStoreHooks(afterTableWrite = { written += it })) { assertIs<MutationResult.Success>(s.command(it)) }
            assertEquals(s.expectedPhases, written, "${s.name}: phases that really wrote")
        }
    }

    @Test
    fun failureAfterEachRealTableWriteRollsBackTheFullStateOnDisk() = runTest(timeout = 20.minutes) {
        for (s in scenarios) {
            for (phase in s.expectedPhases) {
                val e = env()
                val before = withStore(e) { s.setup(it); it.state() }
                withStore(e, SqlStoreHooks(afterTableWrite = { if (it == phase) throw IllegalStateException("injected after $phase") })) { store ->
                    val snapshotBefore = store.observeSnapshot().first()
                    val error = assertFailsWith<PersistenceException>("${s.name}/$phase") { s.command(store) }
                    assertEquals("commit", error.stage)
                    assertEquals(before, store.state(), "${s.name}/$phase in-memory state")
                    assertEquals(snapshotBefore, store.observeSnapshot().first(), "${s.name}/$phase snapshot")
                }
                // reopened from disk: the complete durable state is the pre-command state, and the same command now commits
                withStore(e) { store ->
                    assertEquals(before, store.state(), "${s.name}/$phase durable state after reopen")
                    assertIs<MutationResult.Success>(s.command(store))
                    assertNotEquals(before, store.state(), "${s.name}/$phase retry")
                }
            }
        }
    }

    @Test
    fun precommitFileSecurityFailureRollsBackLikeAnyWriteFailure() = runTest(timeout = 10.minutes) {
        for (s in scenarios) {
            val e = env()
            withStore(e) { s.setup(it) }
            val before = stateOf(e)
            withStore(e, SqlStoreHooks(beforeCommit = { throw IllegalStateException("backup exclusion failed") })) { store ->
                assertFailsWith<PersistenceException>(s.name) { s.command(store) }
                assertEquals(before, store.state())
            }
            assertEquals(before, stateOf(e), s.name)
        }
    }

    // ---- commit truth: confirmed rollback vs unknown vs committed-but-unavailable -----------------------------

    private suspend fun seeded(e: SqlNativeEnv) = withStore(e) { it.saveSchedule(save(1, 0)) }

    @Test
    fun commitThatNeverHappenedIsUnknownAndBlocksUntilReopen() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val before = stateOf(e)
        lateinit var fault: FaultSession
        val f = e.openFixture(wrap = { FaultSession(it).also { s -> fault = s } })
        fault.commitFault = FaultSession.CommitFault.FailBeforeCommit
        val error = assertFailsWith<StorageUnavailableException> { f.store.recordResult(RecordResultCommand(uuid(2), f.store.generation(), t0, f.store.occurrenceId(), UserResult.Taken)) }
        assertEquals(CommitDisposition.Unknown, error.commit)
        // blocked: no further write and no read of possibly stale pending data until the DB is re-read
        assertFailsWith<StorageUnavailableException> { f.store.saveSchedule(save(5, 99)) }
        assertFailsWith<StorageUnavailableException> { f.store.pending(10) }
        f.close()
        assertEquals(before, stateOf(e), "nothing was committed")
    }

    @Test
    fun commitThatHappenedButReportedAnErrorIsReconciledFromTheDatabase() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val before = stateOf(e)
        lateinit var fault: FaultSession
        val f = e.openFixture(wrap = { FaultSession(it).also { s -> fault = s } })
        val occ = f.store.occurrenceId()
        val gen = f.store.generation()
        fault.commitFault = FaultSession.CommitFault.FailAfterCommit
        val cmd = RecordResultCommand(uuid(2), gen, t0, occ, UserResult.Taken)
        assertEquals(CommitDisposition.Unknown, assertFailsWith<StorageUnavailableException> { f.store.recordResult(cmd) }.commit)
        f.close()
        val after = stateOf(e)
        assertNotEquals(before, after)
        // the durable command receipt identifies the action; a retry of the same command is a no-op success
        assertTrue(uuid(2) in after.commandReceipts)
        withStore(e) { store ->
            val retry = store.recordResult(cmd)
            assertIs<MutationResult.Success>(retry)
            assertEquals(after, store.state())
        }
    }

    @Test
    fun rollbackFailureIsUnknownNotAConfirmedRollback() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        lateinit var fault: FaultSession
        val f = e.openFixture(SqlStoreHooks(afterTableWrite = { if (it == "outbox") throw IllegalStateException("write failed") }), wrap = { FaultSession(it).also { s -> fault = s } })
        fault.failRollback = true
        val error = assertFailsWith<StorageUnavailableException> { f.store.recordResult(RecordResultCommand(uuid(2), f.store.generation(), t0, f.store.occurrenceId(), UserResult.Taken)) }
        assertEquals(CommitDisposition.Unknown, error.commit)
        f.close()
    }

    @Test
    fun postCommitSafetyFailureIsCommittedButUnavailable() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val before = stateOf(e)
        var fail = false
        val f = e.openFixture(SqlStoreHooks(afterCommit = { if (fail) throw IllegalStateException("backup exclusion lost") }))
        val occ = f.store.occurrenceId()
        val gen = f.store.generation()
        fail = true
        val cmd = RecordResultCommand(uuid(2), gen, t0, occ, UserResult.Taken)
        val error = assertFailsWith<StorageUnavailableException> { f.store.recordResult(cmd) }
        assertEquals(CommitDisposition.Committed, error.commit)
        // the cached truth already contains the committed action and writing is disabled
        assertTrue(uuid(2) in f.store.state().commandReceipts)
        assertEquals(UserResult.Taken, f.store.observeSnapshot().first().occurrences.single().userResult)
        assertFailsWith<StorageUnavailableException> { f.store.recordResult(RecordResultCommand(uuid(3), f.store.generation(), t0, occ, UserResult.Skipped)) }
        f.close()
        val after = stateOf(e)
        assertNotEquals(before, after)
        assertTrue(uuid(2) in after.commandReceipts, "reopen reconciliation finds the committed receipt")
    }

    @Test
    fun cancellationBeforeTheTransactionStartsLeavesNothing() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val before = stateOf(e)
        val f = e.openFixture()
        val generation = f.store.generation()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            currentCoroutineContext().cancel()
            f.store.saveSchedule(save(9, generation))
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(before, f.store.state())
        f.close()
        assertEquals(before, stateOf(e))
    }

    // ---- AC-06: receipts, fences and ordered history survive reopen ---------------------------------------------

    private fun ts(s: String) = WireTimestamp.parse("t", s)
    private fun mealEvent(id: Int, base: SyncEvent, revision: Long, localTime: String = "09:00") =
        SyncEvent(uuid(id), base.recordId, revision, Operation.Upsert, ts("2026-10-07T09:00:00Z"), SyncPayload.MealTime(MealSlot.Breakfast, localTime, "Asia/Seoul"))

    @Test
    fun remoteDecisionsAreIdenticalBeforeAndAfterReopen() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val base = withStore(e) { s -> s.pending(100).first { (it.payload as? SyncPayload.MealTime)?.mealSlot == MealSlot.Breakfast } }
        withStore(e) { assertEquals(ApplySyncResult.Applied, it.applyRemote(mealEvent(10, base, 2))) }
        val applied = stateOf(e)
        withStore(e) { s ->
            assertEquals(ApplySyncResult.DuplicateEvent, s.applyRemote(mealEvent(10, base, 2)))
            assertEquals(ApplySyncResult.ConflictEventBody, s.applyRemote(mealEvent(10, base, 2, "09:30")))
            assertEquals(ApplySyncResult.RejectedStaleRevision, s.applyRemote(mealEvent(12, base, 2, "10:00")))
            assertEquals(ApplySyncResult.RejectedRevisionGap, s.applyRemote(mealEvent(11, base, 4)))
        }
        assertEquals(applied, stateOf(e), "rejections write nothing")
        // delete + fence, then the same decisions after two further reopens
        withStore(e) { s -> s.deleteAll(DeleteAllCommand(uuid(30), s.generation(), t0)) }
        repeat(2) {
            withStore(e) { s ->
                assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(40 + it, base, 3)))
                assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(50 + it, base, 99)))
                assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(60 + it, base, 1)))
                assertTrue(s.observeSnapshot().first().meals.isEmpty())
            }
        }
    }

    @Test
    fun remoteSingleRecordTombstoneKeepsUnrelatedHistoryOutboxAndCommandReceipts() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        withStore(e) { s ->
            val breakfast = s.pending(100).first { (it.payload as? SyncPayload.MealTime)?.mealSlot == MealSlot.Breakfast }
            val before = s.state()
            val tomb = SyncEvent(uuid(70), breakfast.recordId, 2, Operation.DeleteTombstone, ts("2026-10-07T10:00:00Z"), null)
            assertEquals(ApplySyncResult.Applied, s.applyRemote(tomb))
            val after = s.state()
            assertEquals(before.commandReceipts, after.commandReceipts)
            assertTrue(after.history.any { it.recordId != breakfast.recordId } && after.history.none { it.recordId == breakfast.recordId })
            assertTrue(after.outbox.any { it.recordId != breakfast.recordId })
            assertEquals(2L, after.fences[breakfast.recordId])
        }
        val persisted = stateOf(e)
        withStore(e) { assertEquals(persisted, it.state()) }
    }

    // ---- AC-04: ordered increments ----------------------------------------------------------------------------

    @Test
    fun resultsAppendInOrderAndSurviveReopenWithEarlierRevisionsKept() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        var occ = ""
        withStore(e) { s ->
            occ = s.occurrenceId()
            s.recordResult(RecordResultCommand(uuid(2), s.generation(), t0, occ, UserResult.Taken))
        }
        withStore(e) { s -> s.recordResult(RecordResultCommand(uuid(3), s.generation(), t0, occ, UserResult.Skipped)) }
        withStore(e) { s ->
            val snap = s.observeSnapshot().first()
            assertEquals(UserResult.Skipped, snap.occurrences.single().userResult)
            assertEquals(3, snap.occurrences.single().revision)
            assertEquals(listOf(1L, 2L, 3L), s.state().history.filter { it.recordId == occ }.map { it.revision })
            assertEquals(listOf(1L, 2L, 3L), s.pending(1000).filter { it.recordId == occ }.map { it.revision })
            assertEquals(listOf(UserResult.Taken, UserResult.Skipped), s.pending(1000).filter { it.recordId == occ }.mapNotNull { (it.payload as? SyncPayload.MedicationResult)?.userResult })
        }
    }

    @Test
    fun oneResultEditWritesOnlyTheNewRowsNotTheAccumulatedHistory() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        lateinit var fault: FaultSession
        val f = e.openFixture(wrap = { FaultSession(it).also { s -> fault = s } })
        val occ = f.store.occurrenceId()
        repeat(30) { i ->
            f.store.recordResult(RecordResultCommand(uuid(100 + i), f.store.generation(), t0, occ, if (i % 2 == 0) UserResult.Taken else UserResult.Skipped))
        }
        fault.statements.clear()
        f.store.recordResult(RecordResultCommand(uuid(500), f.store.generation(), t0, occ, UserResult.Unsure))
        assertEquals(6, fault.statements.size, "update current, insert history/event/command/outbox, update meta: ${fault.statements}")
        assertTrue(fault.statements.none { it.startsWith("DELETE") })
        f.close()
    }

    // ---- AC-12: delete purges payloads, keeps the permanent fence --------------------------------------------

    @Test
    fun deleteAllPurgesDecryptedPayloadsButKeepsReceiptsAndFences() = runTest(timeout = 10.minutes) {
        val e = env()
        withStore(e) { s ->
            s.saveSchedule(save(1, 0, zoneId = markerZone))
            s.recordResult(RecordResultCommand(uuid(2), s.generation(), t0, s.occurrenceId(), UserResult.Taken))
        }
        // positive control: before deletion the payload is readable through the store
        withStore(e) { s -> assertTrue(s.state().records.values.any { (it.payload as? SyncPayload.MealTime)?.timeZone == markerZone }) }
        val liveIds = stateOf(e).records.keys
        withStore(e) { s -> assertIs<MutationResult.Success>(s.deleteAll(DeleteAllCommand(uuid(3), s.generation(), t0))) }
        val f = e.openFixture()
        f.session.assertPurged(liveIds)
        f.session.assertSecurityPragmas()
        f.close()
        val bytes = e.artifacts() + e.keyArtifacts()
        bytes.forEach { (name, b) -> assertFalse(containsBytes(b, markerZone.encodeToByteArray()), "$name has the marker") }
        e.secretForScan()?.let { secret -> bytes.forEach { (name, b) -> assertFalse(containsBytes(b, secret), "$name has the key") } }
        // the fence is permanent: same record id upsert after the purge is still refused
        withStore(e) { s ->
            val stateAfter = s.state()
            assertEquals(liveIds, stateAfter.fences.keys)
            assertTrue(stateAfter.outbox.all { it.operation == Operation.DeleteTombstone && it.payload == null })
            assertTrue(stateAfter.commandReceipts.keys == setOf(uuid(3)), "earlier command intent purged")
        }
    }

    private fun SqlSession.assertPurged(liveIds: Set<String>) {
        fun count(table: String) = query("SELECT count(*) AS n FROM $table") { c -> c.next(); c.integer("n") }
        assertEquals(0L, count("record_current"))
        assertEquals(0L, count("record_history"))
        assertEquals(liveIds.size.toLong(), count("tombstone"))
        assertEquals(0L, query("SELECT count(*) AS n FROM outbox WHERE kind IS NOT NULL") { c -> c.next(); c.integer("n") })
    }

    private fun SqlSession.assertSecurityPragmas() {
        fun pragma(name: String) = query("PRAGMA $name") { c -> c.next(); c.text(name).lowercase() }
        assertEquals("delete", pragma("journal_mode"))
        assertEquals("normal", pragma("locking_mode"))
        assertEquals("3", pragma("synchronous"))
        assertEquals("2", pragma("temp_store"))
        assertEquals("1", pragma("secure_delete"))
        assertTrue(query("PRAGMA cipher_version") { c -> c.next(); c.text("cipher_version") }.isNotBlank())
    }

    @Test
    fun securityPragmasAreReadBackOnTheStoreConnection() = runTest(timeout = 10.minutes) {
        val e = env()
        val f = e.openFixture()
        f.session.assertSecurityPragmas()
        f.close()
    }

    // ---- AC-09 / AC-11: existing stores are never repaired, recreated or silently reinitialized ----------------

    private suspend fun assertRejectedAndUntouched(e: SqlNativeEnv, expected: PersistenceFailure, label: String) {
        val filesBefore = e.artifacts()
        val keysBefore = e.keyArtifacts()
        val result = e.openProduction()
        assertIs<ProductionResult.Failed>(result, label)
        assertEquals(expected, result.failure, label)
        assertEquals(filesBefore.keys, e.artifacts().keys, "$label: no file added/removed")
        filesBefore.forEach { (name, bytes) -> assertTrue(bytes.contentEquals(e.artifacts().getValue(name)), "$label: $name changed") }
        assertEquals(keysBefore.keys, e.keyArtifacts().keys, "$label: key material unchanged")
    }

    @Test
    fun sameKeyReopensAndWrongKeyAndMissingKeyAreRejected() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val ok = e.openProduction()
        assertIs<ProductionResult.Ready>(ok)
        assertTrue(ok.cipherVersion.isNotBlank())
        ok.close()
        e.removeKey()
        assertRejectedAndUntouched(e, PersistenceFailure.KeyMissing, "missing key")
    }

    @Test
    fun wrongKeyIsRejectedByARealEncryptedReadAndNothingChanges() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        e.replaceKeyWithOtherSecret()
        assertRejectedAndUntouched(e, PersistenceFailure.DatabaseReadFailed, "wrong key")
    }

    @Test
    fun zeroByteExistingDatabaseIsRejectedNotInitialized() = runTest(timeout = 10.minutes) {
        val e = env()
        e.writeDbFile(ByteArray(0))
        assertRejectedAndUntouched(e, PersistenceFailure.UnsupportedSchema, "zero-byte")
        assertEquals(0, e.databaseBytes()!!.size, "still zero bytes, nothing initialized")
        assertEquals(setOf(e.databaseName), e.artifacts().keys)
    }

    @Test
    fun orphanSidecarWithoutDatabaseIsNotAFreshLocation() = runTest(timeout = 10.minutes) {
        val e = env()
        e.writeSidecar("-journal", ByteArray(16) { 1 })
        assertRejectedAndUntouched(e, PersistenceFailure.DatabaseReadFailed, "orphan journal")
        assertEquals(setOf(e.databaseName + "-journal"), e.artifacts().keys, "no database was created next to the remnant")
    }

    @Test
    fun garbageAndTruncatedDatabasesAreRejectedAndPreserved() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        val original = e.databaseBytes()!!
        e.writeDbFile(original.copyOf(original.size / 2))
        assertRejectedAndUntouched(e, PersistenceFailure.DatabaseReadFailed, "truncated")
        // a flipped bit in the first encrypted page fails its page integrity check on the first read
        e.writeDbFile(original.copyOf().also { it[17] = (it[17].toInt() xor 1).toByte() })
        assertRejectedAndUntouched(e, PersistenceFailure.DatabaseReadFailed, "bit flip")
    }

    @Test
    fun versionWitnessesMustAgreeAndBeSupported() = runTest(timeout = 10.minutes) {
        val cases = listOf(
            "future consistent version" to listOf("UPDATE store_meta SET schema_version = 99", "PRAGMA user_version = 99") to PersistenceFailure.UnsupportedSchema,
            "future user_version only" to listOf("PRAGMA user_version = 99") to PersistenceFailure.UnsupportedSchema,
            "old user_version 0 with tables" to listOf("PRAGMA user_version = 0") to PersistenceFailure.UnsupportedSchema,
            "meta schema mismatch" to listOf("UPDATE store_meta SET schema_version = 1") to PersistenceFailure.UnsupportedSchema,
            "missing store_meta row" to listOf("DELETE FROM store_meta") to PersistenceFailure.DatabaseReadFailed,
            "missing required table" to listOf("DROP TABLE tombstone") to PersistenceFailure.UnsupportedSchema,
            "unexpected extra table" to listOf("CREATE TABLE extra(x TEXT)") to PersistenceFailure.UnsupportedSchema,
        )
        for ((named, expected) in cases) {
            val (label, statements) = named
            val e = env()
            seeded(e)
            e.tamper(*statements.toTypedArray())
            assertRejectedAndUntouched(e, expected, label)
        }
    }

    @Test
    fun corruptRowsRejectTheWholeStoreWithoutCoercion() = runTest(timeout = 10.minutes) {
        val cases = listOf(
            "unknown payload kind" to "UPDATE record_current SET kind = 'disease_selection' WHERE rowid = (SELECT min(rowid) FROM record_current)",
            "unknown enum" to "UPDATE record_current SET meal_slot = 'brunch' WHERE kind = 'meal_time'",
            "bad uuid" to "UPDATE record_current SET record_id = 'not-a-uuid' WHERE rowid = (SELECT min(rowid) FROM record_current)",
            "revision zero" to "UPDATE record_current SET revision = 0",
            "revision too large" to "UPDATE record_current SET revision = 9007199254740992",
            "bad timestamp" to "UPDATE record_current SET updated_at = 'yesterday'",
            "illegal NULL combination" to "UPDATE record_current SET local_time = NULL WHERE kind = 'meal_time'",
            "extra payload column" to "UPDATE record_current SET user_result = 'taken' WHERE kind = 'meal_time'",
            "wrong storage class" to "UPDATE record_current SET revision = 'one'",
            "orphan history" to "UPDATE record_history SET record_id = '00000000-0000-4000-8000-0000000000ff' WHERE rowid = (SELECT min(rowid) FROM record_history)",
            "negative generation" to "UPDATE store_meta SET generation = -1",
            "live fenced record" to "INSERT INTO tombstone(record_id, last_revision) SELECT record_id, 5 FROM record_current LIMIT 1",
            "outbox receipt mismatch" to "UPDATE event_receipt SET fingerprint = '${"0".repeat(64)}' WHERE rowid = (SELECT min(rowid) FROM event_receipt)",
            "bad fingerprint shape" to "UPDATE command_receipt SET fingerprint = 'abc'",
            "alarm offset beyond the domain limit" to "UPDATE record_current SET offset_minutes = 5000 WHERE kind = 'alarm_relative'",
        )
        for ((label, sql) in cases) {
            val e = env()
            seeded(e)
            e.tamper(sql)
            assertRejectedAndUntouched(e, PersistenceFailure.DatabaseReadFailed, label)
        }
    }

    // ---- AC-10: encryption evidence is never "marker absence" alone ---------------------------------------------

    @Test
    fun rawFilesHaveNeitherMarkerNorKeyAndTheDetectorFindsPlaintext() = runTest(timeout = 10.minutes) {
        val e = env()
        withStore(e) { it.saveSchedule(save(1, 0, zoneId = markerZone)) }
        val marker = markerZone.encodeToByteArray()
        val control = ByteArray(40) + marker + ByteArray(40)
        assertTrue(containsBytes(control, marker), "detector negative control")
        val secret = e.secretForScan() ?: error("test key must be readable")
        val files = e.artifacts() + e.keyArtifacts()
        assertTrue(files.isNotEmpty())
        files.forEach { (name, b) ->
            assertFalse(containsBytes(b, marker), "$name contains the plaintext marker")
            assertFalse(containsBytes(b, secret), "$name contains the raw key")
        }
        val dbBytes = e.databaseBytes()!!
        assertFalse(containsBytes(dbBytes.copyOf(16), "SQLite format 3".encodeToByteArray()), "database header must not be the plain SQLite header")
        val ok = e.openProduction()
        assertIs<ProductionResult.Ready>(ok)
        assertTrue(ok.cipherVersion.isNotBlank())
        ok.close()
    }

    @Test
    fun noSidecarOrWalRemainsAfterCommits() = runTest(timeout = 10.minutes) {
        val e = env()
        seeded(e)
        withStore(e) { s -> s.recordResult(RecordResultCommand(uuid(2), s.generation(), t0, s.occurrenceId(), UserResult.Taken)) }
        assertTrue(e.artifacts().keys.none { it.endsWith("-wal") || it.endsWith("-shm") }, "no WAL/SHM: ${e.artifacts().keys}")
        assertTrue(e.artifacts().keys.none { it.endsWith("-journal") }, "journal removed after commit: ${e.artifacts().keys}")
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    protected fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
