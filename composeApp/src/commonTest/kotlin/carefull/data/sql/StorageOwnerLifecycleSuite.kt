package carefull.data.sql

import carefull.app.StorageOpenResult
import carefull.app.StorageOwners
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * CR-02 on the real encrypted store of each platform: the production owner ([StorageOwners], the same class the iOS
 * controller and Android activity use) over the platform's real SQLCipher opener. Create / overlap / dispose / recreate
 * must keep exactly one open handle per database, and a store that was closed for its owners must never commit again.
 */
@OptIn(ExperimentalTime::class)
abstract class StorageOwnerLifecycleSuite {
    abstract fun newEnv(): SqlNativeEnv

    private val envs = mutableListOf<SqlNativeEnv>()

    @AfterTest
    fun tearDownEnvs() {
        envs.forEach { runCatching { it.cleanUp() } }
        envs.clear()
    }

    private fun owners(): StorageOwners {
        val env = newEnv().also { envs += it }
        return StorageOwners(Dispatchers.Default) { _, _ ->
            when (val r = env.openProduction(SqlStoreHooks.None)) {
                is ProductionResult.Ready -> StorageOpenResult.Ready(r.store, r.cipherVersion) { r.close() }
                is ProductionResult.Failed -> StorageOpenResult.Unavailable(r.failure)
            }
        }
    }

    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val t0 = Instant.parse("2026-10-06T20:00:00Z")
    private fun save(op: Int, generation: Long, offset: Int) = SaveScheduleCommand(
        uuid(op), generation, t0, LocalDate(2026, 10, 7), TimeZone.of("Asia/Seoul"), mapOf(MealSlot.Breakfast to LocalTime(8, 0)),
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, offset)),
        MedicationPeriod(LocalDate(2026, 10, 7), LocalDate(2026, 10, 7)),
    )

    private fun StorageOpenResult.sql(): SqlCareStore = (assertIs<StorageOpenResult.Ready>(this)).repository as SqlCareStore
    private suspend fun SqlCareStore.generation() = observeSnapshot().first().generation

    @Test
    fun overlappingOwnersShareOneOpenStoreAndTheLastDisposeClosesIt() = runTest {
        val owners = owners()
        val a = owners.lease(null, null)
        val b = owners.lease(null, null)
        val store = a.get().sql()
        assertSame(store, b.get().sql(), "a second controller/scene must reuse the open store, not open another")
        assertEquals(1, owners.diagnostics(null).openStores)
        assertIs<MutationResult.Success>(store.saveSchedule(save(1, 0, 30)))

        owners.releaseInBackground(a).join()
        assertEquals(1, owners.diagnostics(null).openStores)
        assertIs<MutationResult.Success>(store.saveSchedule(save(2, 1, 45))) // still the live owner's store

        owners.releaseInBackground(b).join()
        assertEquals(0, owners.diagnostics(null).openStores)
        assertEquals(1, owners.diagnostics(null).peakOpenStores)
    }

    @Test
    fun recreatedOwnerGetsAFreshCacheAndTheClosedStoreCanNeverCommitAgain() = runTest {
        val owners = owners()
        val first = owners.lease(null, null)
        val oldStore = first.get().sql()
        assertIs<MutationResult.Success>(oldStore.saveSchedule(save(1, 0, 30)))
        owners.releaseInBackground(first).join()

        val second = owners.lease(null, null)
        val newStore = second.get().sql()
        assertNotSame(oldStore, newStore)
        assertEquals(1L, newStore.generation(), "recreated owner reads the persisted state, not a stale cache")
        assertEquals(1, owners.diagnostics(null).peakOpenStores)

        // A writer that still holds the old owner's store (late callback, stale view model) must fail closed.
        assertFailsWith<StorageUnavailableException> { oldStore.saveSchedule(save(2, 1, 45)) }
        assertFailsWith<StorageUnavailableException> { oldStore.deleteAll(DeleteAllCommand(uuid(3), 1, t0)) }
        assertEquals(1L, newStore.generation())
        assertIs<MutationResult.Success>(newStore.saveSchedule(save(4, 1, 45)))
        assertEquals(2L, newStore.generation())
        owners.releaseInBackground(second).join()
    }

    @Test
    fun aNewOwnerRacingTheOldOwnersAsyncDisposeNeverOverlapsAndIsNeverClosedUnderIt() = runTest {
        val owners = owners()
        var generation = 0L
        var previous = owners.lease(null, null)
        previous.get().sql()
        repeat(8) { round ->
            val next = owners.lease(null, null) // recreate begins before the old dispose has run
            val dispose = owners.releaseInBackground(previous)
            val store = next.get().sql()
            assertIs<MutationResult.Success>(store.saveSchedule(save(10 + round, generation, 20 + round)), "round $round")
            generation++
            assertEquals(generation, store.generation())
            dispose.join()
            previous = next
        }
        owners.releaseInBackground(previous).join()
        assertEquals(0, owners.diagnostics(null).openStores)
        assertEquals(1, owners.diagnostics(null).peakOpenStores)
    }
}
