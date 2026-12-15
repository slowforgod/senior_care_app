package carefull.domain.care

/**
 * Test-only views over [CareSnapshot.schedules] for suites written when the snapshot had one schedule (a single period
 * and alarm list). Production code reads [CareSnapshot.schedules] directly.
 */
val CareSnapshot.allAlarms: List<AlarmEntry> get() = schedules.flatMap { it.alarms }

/** The period of the first schedule by display number (null when there is none, or it has no period record). */
val CareSnapshot.firstPeriod: MedicationPeriod? get() = schedules.firstOrNull()?.period
