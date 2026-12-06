package carefull.app

import carefull.core.time.AppClock
import carefull.data.CareRepository
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RejectionReason
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.qa.history.QaHistoryStore
import carefull.sync.CloudLocalState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Erases what one user kept on this device (withdrawal, MVP §6.9.1/§7.1): medication schedules, doses and alarms
 * (the same delete-all as the medication screen), Q&A history and its profile, registered conditions, every pending
 * Carefull dose notification and those already delivered (still in Notification Center). Every step runs even when an earlier one fails; [erase] throws at the end if any
 * failed, so the caller can tell the user that something is left.
 */
class DeviceDataEraser(
    private val repository: CareRepository,
    private val qaHistory: QaHistoryStore,
    private val notifier: MedicationNotifier,
    private val clock: AppClock,
    private val ids: IdGenerator,
    /** Cloud-sync state of the store (cloud-history): unsent events, pending server work, the account binding. */
    private val cloud: CloudLocalState? = null,
) {
    suspend fun erase() {
        val failed = mutableListOf<String>()
        suspend fun step(name: String, block: suspend () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += name
            }
        }
        step("medication") { deleteMedication() }
        step("notifications") { notifier.replaceAll(emptyList()) }
        step("delivered_notifications") { notifier.removeDelivered() }
        step("qa_history") { qaHistory.deleteAllTurns(clock.now()) }
        step("qa_profile") { qaHistory.clearProfile() }
        step("conditions") { qaHistory.setConditions(emptySet(), clock.now()) }
        // last: the steps above queued server work (deletes, conditions) and tombstones that must never reach the next
        // account; the server copy is already gone with the account
        if (cloud != null) step("cloud") { cloud.forgetCloud() }
        if (failed.isNotEmpty()) throw DeviceEraseException(failed)
    }

    /** Delete-all is fenced by generation; background upkeep can move it, so a mismatch is retried a few times. */
    private suspend fun deleteMedication() {
        repeat(MAX_ATTEMPTS) {
            val generation = repository.observeSnapshot().first().generation
            when (val r = repository.deleteAll(DeleteAllCommand(ids.newId(), generation, clock.now()))) {
                is MutationResult.Success -> return
                is MutationResult.Rejected -> if (r.reason != RejectionReason.GenerationMismatch) throw DeviceEraseException(listOf(r.code))
            }
        }
        throw DeviceEraseException(listOf("generation_mismatch"))
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}

/** [steps] are fixed step names or rejection codes; never record contents. */
class DeviceEraseException(val steps: List<String>) : Exception("device data not erased: ${steps.joinToString()}")
