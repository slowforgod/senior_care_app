package carefull.core.time

/**
 * Clock shift for UI tests. Always 0 in a Release build: the only writer is the Swift `DebugLaunch.applyClockOffset()`,
 * whose body exists only under `#if DEBUG`. [SystemAppClock] adds it to the real time.
 */
object DebugClockOffset {
    var millis: Long = 0
}
