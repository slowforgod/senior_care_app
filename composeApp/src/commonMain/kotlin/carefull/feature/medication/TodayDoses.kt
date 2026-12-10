package carefull.feature.medication

import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.care.CareSnapshot
import carefull.domain.care.EnvelopeLabels
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** One envelope's dose in "오늘 드실 약": answered per envelope with `repository.recordResult(occurrenceRecordId)` (AC-14). */
@OptIn(ExperimentalTime::class)
data class TodayItem(
    val scheduleId: String,
    val labelNumber: Int,
    val label: String,
    val occurrenceRecordId: String,
    val scheduledAt: Instant,
    val systemStatus: SystemStatus,
    val userResult: UserResult?,
)

/** The doses ringing at one minute ([time]); envelopes in label order, as the merged notification lists them. */
data class TodayGroup(val time: LocalTime, val items: List<TodayItem>)

/** Pure: today's stored doses grouped by the minute they ring at (the same grouping as the notifications, T2 §7.1). */
@OptIn(ExperimentalTime::class)
object TodayDoses {
    fun of(snapshot: CareSnapshot, today: LocalDate, zone: TimeZone): List<TodayGroup> {
        val numbers = snapshot.envelopes.associate { it.scheduleId to it.labelNumber }
        return snapshot.occurrences.mapNotNull { o ->
            val sid = o.scheduleId ?: return@mapNotNull null
            val number = numbers[sid] ?: return@mapNotNull null
            val local = o.scheduledAt.toLocalDateTime(zone)
            if (local.date != today) return@mapNotNull null
            LocalTime(local.hour, local.minute) to TodayItem(sid, number, EnvelopeLabels.short(number), o.recordId, o.scheduledAt, o.systemStatus, o.userResult)
        }.groupBy({ it.first }, { it.second }).entries.sortedBy { it.key }
            .map { (time, items) -> TodayGroup(time, items.sortedWith(compareBy({ it.labelNumber }, { it.scheduledAt }, { it.occurrenceRecordId }))) }
    }
}
