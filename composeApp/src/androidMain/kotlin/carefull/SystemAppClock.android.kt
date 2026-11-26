package carefull.core.time

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
actual class SystemAppClock actual constructor() : AppClock {
    actual override fun now(): Instant = Instant.fromEpochMilliseconds(System.currentTimeMillis())
}
