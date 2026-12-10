package carefull.core.time

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The only seam through which common code learns the current time. */
@OptIn(ExperimentalTime::class)
fun interface AppClock {
    fun now(): Instant
}

/** Platform clock; actual implementations live in androidMain / iosMain. */
@OptIn(ExperimentalTime::class)
expect class SystemAppClock() : AppClock {
    override fun now(): Instant
}
