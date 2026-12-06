package carefull.auth

import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserDefaultsPendingWithdrawalTest {
    private val namespace = "test-" + NSUUID().UUIDString()
    private val defaults = NSUserDefaults.standardUserDefaults

    @AfterTest
    fun cleanUp() {
        defaults.removeObjectForKey(UserDefaultsPendingWithdrawal(namespace).key)
    }

    @Test
    fun markSurvivesANewInstanceAndClearRemovesTheKey() {
        val first = UserDefaultsPendingWithdrawal(namespace)
        assertFalse(first.isPending())
        first.mark()
        assertTrue(UserDefaultsPendingWithdrawal(namespace).isPending(), "a later start (new instance) sees the flag")
        assertTrue(defaults.boolForKey("${UserDefaultsPendingWithdrawal.KEY}.$namespace"))
        assertFalse(first.isServerConfirmed(), "started is not confirmed")
        first.markServerConfirmed()
        val later = UserDefaultsPendingWithdrawal(namespace)
        assertTrue(later.isPending() && later.isServerConfirmed(), "a later start sees the confirmed server deletion")
        UserDefaultsPendingWithdrawal(namespace).clear()
        assertFalse(first.isPending())
        assertFalse(first.isServerConfirmed())
        assertEquals(null, defaults.objectForKey(first.key))
    }

    @Test
    fun aFlagWrittenAsABooleanByRound6ReadsAsStartedNotConfirmed() {
        defaults.setBool(true, forKey = UserDefaultsPendingWithdrawal.keyFor(namespace))
        val flag = UserDefaultsPendingWithdrawal(namespace)
        assertTrue(flag.isPending())
        assertFalse(flag.isServerConfirmed())
    }

    @Test
    fun namespacesDoNotShareTheFlag() {
        UserDefaultsPendingWithdrawal(namespace).mark()
        assertFalse(UserDefaultsPendingWithdrawal("$namespace-other").isPending())
        assertEquals(UserDefaultsPendingWithdrawal.KEY, UserDefaultsPendingWithdrawal(null).key)
        assertEquals(UserDefaultsPendingWithdrawal.KEY, UserDefaultsPendingWithdrawal("").key)
    }
}
