package carefull.core.time

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
actual class SystemAppClock actual constructor() : AppClock {
    actual override fun now(): Instant = Instant.fromEpochMilliseconds((NSDate().timeIntervalSince1970 * 1000.0).toLong() + DebugClockOffset.millis)
}
