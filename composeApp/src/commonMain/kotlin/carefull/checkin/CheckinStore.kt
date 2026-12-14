package carefull.checkin

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * Device-only check-in data in the encrypted store (schema v6): the settings and, per local day and slot, whether it
 * was answered or skipped. Never synced, never sent. "Delete all data" and withdrawal wipe it.
 */
interface CheckinStore {
    /** The saved settings; null when the user never changed them (defaults apply). */
    suspend fun settings(): CheckinSettings?
    suspend fun saveSettings(settings: CheckinSettings)

    suspend fun dayState(date: LocalDate, slot: CheckinSlot): CheckinDayState

    /** One record per slot and day: writes only when there is none yet. True when this call wrote it. */
    suspend fun markDay(date: LocalDate, slot: CheckinSlot, state: CheckinDayState): Boolean

    /** Withdrawal: the answered/skipped days go and the settings become the default times with both slots off. */
    suspend fun clearAll()
}

/** What the notification planner reads: the saved settings, or everything off. */
fun CheckinStore.planSource(): suspend () -> CheckinSettings = { CheckinSettings.fromStore(settings()) }

/** Tests and explicit demos only; same rules as the SQL store, nothing persisted. */
class InMemoryCheckinStore : CheckinStore {
    private val lock = Mutex()
    private var saved: CheckinSettings? = null
    private val days = mutableMapOf<Pair<LocalDate, CheckinSlot>, CheckinDayState>()

    override suspend fun settings(): CheckinSettings? = lock.withLock { saved }

    override suspend fun saveSettings(settings: CheckinSettings) = lock.withLock {
        require(settings.valid()) { "checkin settings" }
        saved = settings
    }

    override suspend fun dayState(date: LocalDate, slot: CheckinSlot): CheckinDayState =
        lock.withLock { days[date to slot] ?: CheckinDayState.None }

    override suspend fun markDay(date: LocalDate, slot: CheckinSlot, state: CheckinDayState): Boolean = lock.withLock {
        require(state != CheckinDayState.None) { "checkin state" }
        if ((date to slot) in days) false else { days[date to slot] = state; true }
    }

    /** What withdrawal does: the days go, the settings become the defaults with both slots off (never silently on again). */
    override suspend fun clearAll() = lock.withLock { saved = CheckinSettings.defaults(false); days.clear() }
}

/** Behind a failed store open: nothing is kept, every call refuses. */
object UnavailableCheckinStore : CheckinStore {
    private fun refuse(): Nothing = throw IllegalStateException("checkin store unavailable")
    override suspend fun settings(): CheckinSettings? = refuse()
    override suspend fun saveSettings(settings: CheckinSettings) = refuse()
    override suspend fun dayState(date: LocalDate, slot: CheckinSlot): CheckinDayState = refuse()
    override suspend fun markDay(date: LocalDate, slot: CheckinSlot, state: CheckinDayState): Boolean = refuse()
    override suspend fun clearAll() = refuse()
}
