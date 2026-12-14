package carefull.qa.history

import carefull.core.time.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * The 7-day retention of the Q&A history (spec §10.8): purges expired turns now (app start) and then once every
 * [period] while [scope] lives. A failed purge is retried at the next run; reads hide expired turns meanwhile.
 * Moved out of the removed "지난 대화" screen's view model (현 2026-12-14); the behaviour is unchanged.
 */
@OptIn(ExperimentalTime::class)
fun startQaHistoryRetention(history: QaHistoryStore, clock: AppClock, scope: CoroutineScope, period: Duration = 1.days): Job =
    scope.launch {
        while (isActive) {
            try {
                history.purgeExpired(clock.now())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // reads still hide expired turns; the next run retries
            }
            delay(period)
        }
    }
