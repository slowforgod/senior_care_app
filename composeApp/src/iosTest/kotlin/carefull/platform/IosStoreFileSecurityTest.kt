@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalTime::class)

package carefull.platform

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.UserResult
import carefull.data.sql.CommitDisposition
import carefull.data.sql.ProductionResult
import carefull.data.sql.StorageUnavailableException
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.ptr
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * AC-13 on real SQLCipher files: the active rollback journal, every file that exists, and the commit-truth split
 * between a pre-commit exclusion failure (rollback) and a post-commit one (committed but unavailable).
 */
class IosStoreFileSecurityTest {
    private val envs = mutableListOf<IosSqlNativeEnv>()
    private fun env() = IosSqlNativeEnv().also { envs += it }

    @AfterTest
    fun cleanUp() = envs.forEach { it.cleanUp() }

    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val t0 = Instant.parse("2026-10-06T20:00:00Z")
    private fun save(op: Int, generation: Long = 0, offset: Int = 30) = SaveScheduleCommand(
        uuid(op), generation, t0, LocalDate(2026, 10, 7), TimeZone.of("Asia/Seoul"),
        mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30)),
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, offset)),
        MedicationPeriod(LocalDate(2026, 10, 7), LocalDate(2026, 10, 7)),
    )

    private fun setExcluded(path: String, value: Boolean) = memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        check(NSURL.fileURLWithPath(path).setResourceValue(value, NSURLIsExcludedFromBackupKey, err.ptr))
    }

    /** What an independent fresh-URL read-back says about every file that exists right now. */
    private class Capture(val files: Map<String, Boolean?>, val directory: Boolean?) {
        val hasJournal get() = files.containsKey("carefull.db-journal")
    }

    private fun capturing(env: IosSqlNativeEnv, into: MutableList<Capture>, failOnCall: Int? = null): StoreFileCheck {
        var calls = 0
        return StoreFileCheck { dir ->
            calls++
            if (failOnCall == calls) throw IllegalStateException("injected exclusion failure on call $calls")
            StoreFileCheck.Backup.verify(dir)
            val names = IosBackupExclusion.inventory(dir).orEmpty()
            into += Capture(names.associateWith { IosBackupExclusion.isExcluded("$dir/$it") }, IosBackupExclusion.isExcluded(dir))
        }
    }

    private fun ready(env: IosSqlNativeEnv) = env.openProduction() as? ProductionResult.Ready ?: error("expected Ready")

    @Test
    fun activeJournalAndEveryFileReadBackExcludedAcrossWritesDeleteAndRegeneration() = runTest(timeout = 5.minutes) {
        val e = env()
        val seen = mutableListOf<Capture>()
        e.fileCheck = capturing(e, seen)
        var store = ready(e)
        assertIs<MutationResult.Success>(store.store.saveSchedule(save(1)))
        val occ = store.store.observeSnapshot().first().occurrences.first().recordId
        assertIs<MutationResult.Success>(store.store.recordResult(RecordResultCommand(uuid(2), store.store.observeSnapshot().first().generation, t0, occ, UserResult.Taken)))
        store.close()
        store = ready(e) // reopen
        assertIs<MutationResult.Success>(store.store.deleteAll(DeleteAllCommand(uuid(3), store.store.observeSnapshot().first().generation, t0)))
        assertIs<MutationResult.Success>(store.store.saveSchedule(save(4, store.store.observeSnapshot().first().generation))) // journal regenerated after delete
        store.close()

        // schema creation + save + result + delete + save = five transactions whose journal was read back while active
        val withJournal = seen.filter { it.hasJournal }
        assertTrue(withJournal.size >= 5, "captures with an active journal: ${withJournal.size} of ${seen.size}")
        assertTrue(seen.any { !it.hasJournal }, "post-commit/open captures see no journal")
        for (c in seen) {
            assertFalse(c.files.keys.any { it.endsWith("-wal") || it.endsWith("-shm") }, "no WAL/SHM: ${c.files.keys}")
            assertEquals(true, c.directory, "directory excluded")
            c.files.forEach { (name, flag) -> assertEquals(true, flag, "$name excluded") }
        }
    }

    @Test
    fun aNewFileIsNotExcludedUntilTheCheckRuns() {
        val e = env()
        ready(e).close()
        val stray = e.directory + "/carefull.db-journal"
        writeFileBytes(stray, ByteArray(8) { 1 })
        assertEquals(false, IosBackupExclusion.isExcluded(stray), "negative control: a fresh file reads false, so the read-back is not a default true")
        assertEquals(null, IosBackupExclusion.excludeDatabaseFiles(e.directory))
        assertEquals(true, IosBackupExclusion.isExcluded(stray))
    }

    @Test
    fun exclusionFailureBeforeCommitRollsBackAndTheStoreStaysUsable() = runTest(timeout = 5.minutes) {
        val e = env()
        ready(e).also { assertIs<MutationResult.Success>(it.store.saveSchedule(save(1))); it.close() }
        val before = e.artifacts().getValue(e.databaseName).size
        val failing = mutableListOf<Capture>()
        e.fileCheck = capturing(e, failing, failOnCall = 2) // call 1 = open-time check, call 2 = first in-transaction check
        val store = ready(e)
        val generation = store.store.observeSnapshot().first().generation
        val snapshot = store.store.observeSnapshot().first()
        assertFailsWith<PersistenceException> { store.store.saveSchedule(save(2, generation, offset = 45)) }
        assertEquals(snapshot, store.store.observeSnapshot().first())
        // confirmed rollback: the same command now succeeds in the same session
        assertIs<MutationResult.Success>(store.store.saveSchedule(save(2, generation, offset = 45)))
        store.close()
        assertTrue(e.artifacts().getValue(e.databaseName).size >= before)
    }

    @Test
    fun exclusionFailureAfterCommitIsCommittedButUnavailable() = runTest(timeout = 5.minutes) {
        val e = env()
        ready(e).also { assertIs<MutationResult.Success>(it.store.saveSchedule(save(1))); it.close() }
        e.fileCheck = capturing(e, mutableListOf(), failOnCall = 3) // 1 open, 2 in-transaction, 3 after commit
        val store = ready(e)
        val generation = store.store.observeSnapshot().first().generation
        val error = assertFailsWith<StorageUnavailableException> { store.store.saveSchedule(save(2, generation, offset = 45)) }
        assertEquals(CommitDisposition.Committed, error.commit)
        assertFailsWith<StorageUnavailableException> { store.store.saveSchedule(save(3, generation + 1, offset = 50)) }
        store.close()
        e.fileCheck = StoreFileCheck.Backup
        val reopened = ready(e)
        assertTrue(reopened.store.observeSnapshot().first().generation > generation, "the committed action is durable")
        reopened.close()
    }

    @Test
    fun directoryThatLostItsExclusionBlocksTheNextWriteBeforeCommit() = runTest(timeout = 5.minutes) {
        val e = env()
        val store = ready(e)
        assertIs<MutationResult.Success>(store.store.saveSchedule(save(1)))
        val snapshot = store.store.observeSnapshot().first()
        setExcluded(e.directory, false)
        assertFailsWith<PersistenceException> { store.store.saveSchedule(save(2, snapshot.generation, offset = 45)) }
        assertEquals(snapshot, store.store.observeSnapshot().first())
        store.close()
    }

    @Test
    fun unexpectedGeneratedFilesFailTheStoreInsteadOfBeingIgnored() = runTest(timeout = 5.minutes) {
        val e = env()
        val store = ready(e)
        assertIs<MutationResult.Success>(store.store.saveSchedule(save(1)))
        val snapshot = store.store.observeSnapshot().first()
        writeFileBytes(e.directory + "/carefull.db-wal", ByteArray(4))
        assertFailsWith<PersistenceException> { store.store.saveSchedule(save(2, snapshot.generation, offset = 45)) }
        assertEquals(snapshot, store.store.observeSnapshot().first())
        store.close()
    }
}
