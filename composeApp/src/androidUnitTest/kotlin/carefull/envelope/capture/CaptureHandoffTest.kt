package carefull.envelope.capture

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The camera → caller slot never keeps a photo nobody is waiting for (safety review 2026-12-10, F3): the main screen was
 * recreated while the camera was in front, or the capture was cancelled. Photos are stand-ins for bitmaps here.
 */
class CaptureHandoffTest {
    private class Photo(val name: String) { var wiped = false }

    private fun handoff() = CaptureHandoff<Photo> { it.wiped = true }

    @Test
    fun aWaitingCaptureTakesThePhotoOnce() {
        val slot = handoff()
        val photo = Photo("a")
        slot.open()
        slot.put(photo, 90)
        assertEquals(photo to 90, slot.take())
        assertNull(slot.take())
        slot.close()
        assertEquals(false, photo.wiped, "the taken photo belongs to the caller now")
    }

    @Test
    fun aPhotoArrivingWithNoOneWaitingIsWipedAtOnce() {
        val slot = handoff()
        val photo = Photo("late")
        slot.put(photo, 0)
        assertEquals(true, photo.wiped)
        assertNull(slot.take())
    }

    @Test
    fun closingWithoutTakingWipesThePhoto() {
        val slot = handoff()
        val photo = Photo("left")
        slot.open()
        slot.put(photo, 0)
        slot.close()
        assertEquals(true, photo.wiped)
        assertNull(slot.take())
    }

    @Test
    fun aCancelledCaptureLeavesNothingBehind() = runTest {
        val slot = handoff()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.open()
            try {
                awaitCancellation() // the camera screen is in front
            } finally {
                slot.close()
            }
        }
        waiting.cancel() // the main screen was destroyed: its capture coroutine is cancelled
        waiting.join()
        val photo = Photo("after")
        slot.put(photo, 0) // the user still takes the picture
        assertEquals(true, photo.wiped)
        assertNull(slot.take())
    }

    @Test
    fun stoppingTheAppClearsOnlyWhenNoCaptureIsWaiting() {
        val slot = handoff()
        val photo = Photo("held")
        slot.open()
        slot.put(photo, 0)
        slot.clearIfIdle() // the main screen stops because the camera screen covers it
        assertEquals(false, photo.wiped)
        slot.close()
        assertEquals(true, photo.wiped)

        val second = Photo("second")
        slot.open()
        slot.put(second, 0)
        slot.close()
        slot.clearIfIdle()
        assertEquals(true, second.wiped)
    }

    @Test
    fun aSecondPhotoReplacesAndWipesTheFirst() {
        val slot = handoff()
        val first = Photo("1")
        val second = Photo("2")
        slot.open()
        slot.put(first, 0)
        slot.put(second, 0)
        assertEquals(true, first.wiped)
        assertEquals(second to 0, slot.take())
        slot.close()
    }
}
