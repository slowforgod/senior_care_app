package carefull.app

import carefull.data.CareRepository
import carefull.data.memory.InMemoryCareStore
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.platform.PersistenceFailure
import carefull.platform.StorageFaultInjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The single-owner contract (CR-02): one open store per namespace, closed only when the last owner is gone, never
 * overlapping a close, and a store closed for its owners never accepts a write again.
 */
class StorageOwnershipTest {
    /** A store whose open/close are counted; a closed instance refuses every write like [carefull.data.sql.SqlCareStore]. */
    private class FakeDevice {
        var opens = 0
        var closes = 0
        var open = 0
        var peakOpen = 0
        val stores = mutableListOf<Store>()

        inner class Store(val inner: InMemoryCareStore = InMemoryCareStore()) : CareRepository {
            var closed = false
            override fun observeSnapshot(): Flow<CareSnapshot> = inner.observeSnapshot()
            private fun guard() { if (closed) throw carefull.data.sql.StorageUnavailableException(PersistenceFailure.DatabaseReadFailed, carefull.data.sql.CommitDisposition.Unknown) }
            override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult { guard(); return inner.saveSchedule(command) }
            override suspend fun saveMealTimes(command: carefull.domain.care.SaveMealTimesCommand): MutationResult { guard(); return inner.saveMealTimes(command) }
            override suspend fun recordResult(command: RecordResultCommand): MutationResult { guard(); return inner.recordResult(command) }
            override suspend fun deleteSchedule(command: carefull.domain.care.DeleteScheduleCommand): MutationResult { guard(); return inner.deleteSchedule(command) }
            override suspend fun deleteAll(command: DeleteAllCommand): MutationResult { guard(); return inner.deleteAll(command) }
        }

        val holder = StorageHolder {
            opens++
            open++
            peakOpen = maxOf(peakOpen, open)
            val store = Store().also { stores += it }
            StorageOpenResult.Ready(store, "test") { store.closed = true; closes++; open-- }
        }
    }

    private fun StorageOpenResult.store(): FakeDevice.Store = (this as StorageOpenResult.Ready).repository as FakeDevice.Store

    @Test
    fun overlappingOwnersShareOneStoreAndOnlyTheLastReleaseClosesIt() = runTest {
        val device = FakeDevice()
        val a = device.holder.lease()
        val b = device.holder.lease()
        val first = a.get().store()
        assertSame(first, b.get().store())
        assertEquals(1, device.opens)

        a.release()
        assertFalse(first.closed, "the other owner still uses the store")
        assertEquals(0, device.closes)

        b.release()
        assertTrue(first.closed)
        assertEquals(1, device.closes) // awaited: closed by the time release returns
        assertEquals(1, device.peakOpen)
    }

    @Test
    fun recreatedOwnerOpensAFreshStoreAndTheOldOneNeverWritesAgain() = runTest {
        val device = FakeDevice()
        val old = device.holder.lease()
        val oldStore = old.get().store()
        old.release()

        val recreated = device.holder.lease()
        val newStore = recreated.get().store()
        assertNotSame(oldStore, newStore)
        assertEquals(2, device.opens)
        assertEquals(1, device.peakOpen)
        assertTrue(oldStore.closed)
        assertFalse(newStore.closed)
        assertFailsWith<carefull.data.sql.StorageUnavailableException> {
            oldStore.deleteAll(DeleteAllCommand("00000000-0000-4000-8000-000000000001", 0, kotlin.time.Clock.System.now()))
        }
    }

    @Test
    fun aNewOwnerWhoSharedTheStoreIsNotClosedUnderItByTheOldOwnersLateRelease() = runTest {
        val device = FakeDevice()
        val old = device.holder.lease()
        old.get()
        val recreated = device.holder.lease() // created before the old owner finished disposing
        val shared = recreated.get().store()
        old.release() // the old owner's dispose arrives late
        assertFalse(shared.closed)
        assertEquals(0, device.closes)
        recreated.release()
        assertEquals(1, device.closes)
    }

    @Test
    fun aLeaseReleasedBeforeItEverOpenedNeverCountsAndCannotOpen() = runTest {
        val device = FakeDevice()
        val keeper = device.holder.lease()
        val kept = keeper.get().store()
        val neverOpened = device.holder.lease()
        neverOpened.release()
        assertFalse(kept.closed, "a lease that never opened must not release someone else's store")
        assertFailsWith<CancellationException> { neverOpened.get() }
        assertEquals(1, device.opens)
        keeper.release()
        assertEquals(1, device.closes)
    }

    @Test
    fun releaseIsIdempotentAndNeverClosesTwiceOrUnderflows() = runTest {
        val device = FakeDevice()
        val a = device.holder.lease()
        val b = device.holder.lease()
        a.get(); b.get()
        a.release(); a.release()
        assertEquals(0, device.closes)
        b.release()
        assertEquals(1, device.closes)
    }

    @Test
    fun unavailableOutcomeIsDroppedWithTheLastOwnerSoALaterOwnerRetriesTheOpen() = runTest {
        var attempts = 0
        val holder = StorageHolder { attempts++; StorageOpenResult.Unavailable(PersistenceFailure.KeyMissing) }
        val a = holder.lease()
        assertTrue(a.get() is StorageOpenResult.Unavailable)
        assertTrue(a.get() is StorageOpenResult.Unavailable)
        assertEquals(1, attempts)
        a.release()
        holder.lease().get()
        assertEquals(2, attempts)
    }

    @Test
    fun registryHandsEveryOwnerOfANamespaceTheSameHolderAndNeverForgetsIt() = runTest {
        var created = 0
        val registry = StorageRegistry()
        val make = { created++; StorageHolder { StorageOpenResult.Unavailable(PersistenceFailure.KeyMissing) } }
        val default = registry.holder("", make)
        assertSame(default, registry.holder("", make))
        assertNotSame(default, registry.holder("ns", make))
        default.lease().release()
        assertSame(default, registry.holder("", make), "release must not drop the holder (a new holder would race the pending close)")
        assertEquals(2, created)
    }

    @Test
    fun ownersLeaseTheSameStoreAndTheLatestFaultRequestAppliesToTheNextOpen() = runTest {
        val device = FakeDevice()
        val seen = mutableListOf<StorageFaultInjector?>()
        val fault = object : StorageFaultInjector {
            override fun failAfterTableWrite(command: String, table: String) = false
            override fun failBeforeCommit(command: String) = false
            override fun failAfterCommit(command: String) = false
        }
        val owners = StorageOwners(UnconfinedTestDispatcher(testScheduler)) { _, faults ->
            seen += faults
            val store = device.Store().also { device.stores += it }
            device.opens++
            device.open++
            device.peakOpen = maxOf(device.peakOpen, device.open)
            StorageOpenResult.Ready(store, "test") { store.closed = true; device.closes++; device.open-- }
        }
        val a = owners.lease("ns", null)
        val b = owners.lease("ns", fault)
        assertSame(a.get().store(), b.get().store())
        assertEquals(listOf<StorageFaultInjector?>(fault), seen)
        assertEquals(StorageDiagnostics(activeLeases = 2, openStores = 1, peakOpenStores = 1), owners.diagnostics("ns"))

        owners.releaseInBackground(a).join()
        assertEquals(1, owners.diagnostics("ns").openStores)
        owners.releaseInBackground(b).join()
        assertEquals(StorageDiagnostics(activeLeases = 0, openStores = 0, peakOpenStores = 1), owners.diagnostics("ns"))
        assertEquals(StorageDiagnostics(0, 0, 0), owners.diagnostics("other"))
    }
}
