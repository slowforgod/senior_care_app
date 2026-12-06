package carefull.platform

import carefull.auth.UserDefaultsPendingWithdrawal
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MedicationNotificationBridgeWithdrawalTest {
    private val namespace = "test-" + NSUUID().UUIDString()

    @AfterTest
    fun cleanUp() {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(UserDefaultsPendingWithdrawal.keyFor(namespace))
    }

    @Test
    fun aDoseActionDuringAWithdrawalIsIgnoredWithoutOpeningTheStore() {
        assertFalse(MedicationNotificationBridge.withdrawalBlocksActions(namespace))
        UserDefaultsPendingWithdrawal(namespace).mark()
        assertTrue(MedicationNotificationBridge.withdrawalBlocksActions(namespace))

        var completed = false
        MedicationNotificationBridge.handleResponse(
            IosMedicationNotifier.ACTION_TAKEN, "alarm-key", "carefull.dose.x", 0.0, namespace, completion = { completed = true },
        )
        // Ignored: completion runs at once, no coroutine started (a recorded action completes later, on Main).
        assertTrue(completed)

        UserDefaultsPendingWithdrawal(namespace).markServerConfirmed()
        assertTrue(MedicationNotificationBridge.withdrawalBlocksActions(namespace), "blocked until the erase finished")
        UserDefaultsPendingWithdrawal(namespace).clear()
        assertFalse(MedicationNotificationBridge.withdrawalBlocksActions(namespace))
    }
}
