package carefull.platform

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import carefull.auth.AndroidSessionStore
import carefull.auth.SharedPrefsPendingWithdrawal
import carefull.auth.StoredSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The login session (Keystore-sealed) and the withdrawal flag on a real device/emulator. */
class AndroidAuthStoresTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val ns = "authtest"
    private val store get() = AndroidSessionStore(context, ns)

    @Before
    @After
    fun clean() {
        store.clear()
        SharedPrefsPendingWithdrawal(context, ns).clear()
    }

    @Test
    fun sessionRoundTripsAndIsNotStoredAsPlainText() {
        val session = StoredSession("tok-secret-123", 1_900_000_000_000L, "닉네임")
        assertTrue(store.save(session))
        assertEquals(session, store.load())
        val raw = context.getSharedPreferences(AndroidSessionStore.PREFS, Context.MODE_PRIVATE).all.values.joinToString()
        assertFalse("token must not be in the preferences file", raw.contains("tok-secret-123"))
        assertFalse(raw.contains("닉네임"))
    }

    @Test
    fun clearAndClearIfTokenOnlyRemoveTheMatchingSession() {
        store.save(StoredSession("a", 1L, null))
        assertFalse(store.clearIfToken("other"))
        assertNotNull(store.load())
        assertTrue(store.clearIfToken("a"))
        assertNull(store.load())
        store.save(StoredSession("b", 1L, null))
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun aDamagedValueIsDeletedAndTreatedAsNoSession() {
        store.save(StoredSession("a", 1L, null))
        context.getSharedPreferences(AndroidSessionStore.PREFS, Context.MODE_PRIVATE).edit().putString("session.$ns", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").commit()
        assertNull(store.load())
        assertTrue(context.getSharedPreferences(AndroidSessionStore.PREFS, Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun namespacesAreSeparate() {
        store.save(StoredSession("a", 1L, null))
        assertNull(AndroidSessionStore(context, null).load())
    }

    @Test
    fun withdrawalFlagStatesFollowTheContract() {
        val flag = SharedPrefsPendingWithdrawal(context, ns)
        assertFalse(flag.isPending())
        flag.mark()
        assertTrue(flag.isPending())
        assertFalse(flag.isServerConfirmed())
        flag.markServerConfirmed()
        assertTrue(flag.isServerConfirmed())
        assertTrue(SharedPrefsPendingWithdrawal(context, ns).isPending())
        flag.clear()
        assertFalse(flag.isPending())
    }
}
