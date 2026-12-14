package carefull.app

import carefull.checkin.CheckinStore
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
 * (the same delete-all as the medication screen), Q&A history and its profile, every pending
 * Carefull dose notification and those already delivered (still in Notification Center). Every step runs even when an earlier one fails; [erase] throws at the end if any
 * failed, so the caller can tell the user that something is left.
 *
 * With [cloud] (review F9) the erase is resumable and never sends anything: [CloudLocalState.beginErase] first drops
 * the unsent events and pending server work and sets a durable marker (if that fails nothing is erased); the steps'
 * own tombstones and queued deletes are dropped again by [CloudLocalState.forgetCloud]; the marker is cleared only when
 * every step succeeded. A marker left by a kill or a failed step makes the next start or login run [erase] again.
 */
class DeviceDataEraser(
    private val repository: CareRepository,
    private val qaHistory: QaHistoryStore,
    private val notifier: MedicationNotifier,
    private val clock: AppClock,
    private val ids: IdGenerator,
    /** Cloud-sync state of the store (cloud-history): unsent events, pending server work, the account binding. */
    private val cloud: CloudLocalState? = null,
    /** Check-in settings and answered days (device only); erased with withdrawal, not by the medication delete-all. */
    private val checkin: CheckinStore? = null,
) {
    suspend fun erase() {
        if (cloud != null) {
            try {
                cloud.beginErase()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw DeviceEraseException(listOf("cloud_mark"))
            }
        }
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
        step("checkin") { checkin?.clearAll() }
        // the steps above queued server work (deletes) and tombstones that must never be sent: neither to the
        // next account nor to the erased one (its server records stay as they are; after withdrawal they are gone)
        if (cloud != null) {
            step("cloud") { cloud.forgetCloud() }
            if (failed.isEmpty()) step("cloud_done") { cloud.eraseDone() }
        }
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
