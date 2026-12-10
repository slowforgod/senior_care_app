package carefull.app

import carefull.auth.DeviceClaim
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhasedDeviceDataTest {
    private class Store {
        val records = mutableListOf<String>()
    }

    @Test
    fun screensStopAndTheirWritesLandBeforeTheEraseThenAFreshPhaseIsBuilt() = runTest {
        val store = Store()
        val events = mutableListOf<String>()
        val phaseScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        // An answer save in flight on the phase scope: it finishes even when cancelled (as a store write would).
        phaseScope.launch {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    store.records += "late answer"
                    events += "late write"
                }
            }
        }
        runCurrent()
        val data = PhasedDeviceData(
            CompletableDeferred(store),
            stopScreens = { events += "opening"; phaseScope },
            forgetMemory = { events += "forget" },
            erase = { events += "erase"; it.records.clear() },
            rebuild = { events += "rebuild" },
        )

        data.eraseAll()

        assertEquals(listOf("opening", "late write", "forget", "erase", "rebuild"), events)
        assertTrue(store.records.isEmpty(), "nothing written by the old screens survives the erase")
        assertFalse(phaseScope.coroutineContext[Job]!!.isActive)
    }

    @Test
    fun waitsForTheStoreToOpenAndIsUnavailableUntilThen() = runTest {
        val opened = CompletableDeferred<Store?>()
        val events = mutableListOf<String>()
        val data = PhasedDeviceData(opened, { events += "opening"; null }, { events += "forget" }, { events += "erase" }, { events += "rebuild" })
        assertFalse(data.available())

        val job = launch { data.eraseAll() }
        runCurrent()
        assertTrue(events.isEmpty(), "nothing happens before the store is open")

        opened.complete(Store())
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertTrue(data.available())
        assertEquals(listOf("opening", "forget", "erase", "rebuild"), events)
    }

    @Test
    fun aStoreThatCouldNotOpenIsUnavailableAndEraseThrowsWithoutTouchingTheScreens() = runTest {
        val events = mutableListOf<String>()
        val couldNotOpen = CompletableDeferred<Store?>().apply { complete(null) }
        val data = PhasedDeviceData(couldNotOpen, { events += "opening"; null }, { events += "forget" }, { events += "erase" }, { events += "rebuild" })
        assertFalse(data.available())
        assertFailsWith<IllegalStateException> { data.eraseAll() }
        assertTrue(events.isEmpty())
    }

    @Test
    fun aFailedEraseStillRebuildsThePhase() = runTest {
        val events = mutableListOf<String>()
        val data = PhasedDeviceData(CompletableDeferred(Store()), { null }, { events += "forget" }, { throw IllegalStateException("disk") }, { events += "rebuild" })
        assertFailsWith<IllegalStateException> { data.eraseAll() }
        assertEquals(listOf("forget", "rebuild"), events)
    }

    @Test
    fun claimOnAStoreThatCouldNotOpenFailsInsteadOfPassing() = runTest {
        // review F11: no session is kept without the account check
        val couldNotOpen = CompletableDeferred<Store?>().apply { complete(null) }
        val data = PhasedDeviceData(couldNotOpen, { null }, {}, {}, {}, bind = { _, _ -> true })
        assertFailsWith<IllegalStateException> { data.claim("a".repeat(64)) }
        assertFalse(data.eraseUnfinished())
    }

    @Test
    fun claimWaitsForTheStore() = runTest {
        val opened = CompletableDeferred<Store?>()
        val data = PhasedDeviceData(opened, { null }, {}, {}, {}, bind = { _, _ -> true })
        val claim = async { data.claim("a".repeat(64)) }
        runCurrent()
        assertFalse(claim.isCompleted)
        opened.complete(Store())
        assertEquals(DeviceClaim.Ours, claim.await())
    }

    @Test
    fun anUnfinishedEraseIsFinishedBeforeAnyAccountIsBound() = runTest {
        // review F9: whichever account signs in next, the erase completes first
        val events = mutableListOf<String>()
        var erasing = true
        val data = PhasedDeviceData(
            CompletableDeferred(Store()),
            stopScreens = { events += "opening"; null },
            forgetMemory = {},
            erase = { events += "erase"; erasing = false },
            rebuild = { events += "rebuild" },
            bind = { _, ref -> events += "bind:${ref.take(1)}"; true },
            erasing = { erasing },
        )
        assertTrue(data.eraseUnfinished())
        assertEquals(DeviceClaim.Ours, data.claim("a".repeat(64)))
        assertEquals(listOf("opening", "erase", "rebuild", "bind:a"), events)
        assertFalse(data.eraseUnfinished())
    }

    @Test
    fun anUnfinishedEraseThatFailsAgainFailsTheClaimWithoutBinding() = runTest {
        val events = mutableListOf<String>()
        val data = PhasedDeviceData(
            CompletableDeferred(Store()), { null }, {}, { throw IllegalStateException("disk") }, {},
            bind = { _, _ -> events += "bind"; true },
            erasing = { true },
        )
        assertFailsWith<IllegalStateException> { data.claim("a".repeat(64)) }
        assertTrue(events.isEmpty())
    }
}
