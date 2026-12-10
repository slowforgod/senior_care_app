package carefull.fixtures

import carefull.core.time.AppClock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class FixedAppClock(var instant: Instant) : AppClock {
    override fun now(): Instant = instant
}
