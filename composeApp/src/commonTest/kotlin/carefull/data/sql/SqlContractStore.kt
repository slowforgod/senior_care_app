package carefull.data.sql

import carefull.contract.SyncEvent
import carefull.data.ApplySyncResult
import carefull.data.CareStoreContract
import carefull.data.TestStore
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveMealTimesCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.flow.Flow
import kotlin.test.AfterTest
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
/** Contract adapter over the *production* opener of a platform env; `reopenFromDisk` closes and opens the same file. */
class SqlContractStore(private val env: SqlNativeEnv) : TestStore {
    private var ready: ProductionResult.Ready = open()

    private fun open(): ProductionResult.Ready = env.openProduction() as? ProductionResult.Ready ?: error("expected Ready")

    fun reopenFromDisk() {
        ready.close()
        ready = open()
    }

    fun close() = ready.close()

    override fun observeSnapshot(): Flow<CareSnapshot> = ready.store.observeSnapshot()
    override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult = ready.store.saveSchedule(command)
    override suspend fun recordResult(command: RecordResultCommand): MutationResult = ready.store.recordResult(command)
    override suspend fun deleteAll(command: DeleteAllCommand): MutationResult = ready.store.deleteAll(command)
    override suspend fun saveMealTimes(command: SaveMealTimesCommand): MutationResult = ready.store.saveMealTimes(command)
    override suspend fun deleteSchedule(command: DeleteScheduleCommand): MutationResult = ready.store.deleteSchedule(command)
    override suspend fun pending(limit: Int): List<SyncEvent> = ready.store.pending(limit)
    override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = ready.store.applyRemote(event)
    override suspend fun acknowledge(eventIds: Set<String>): Int = ready.store.acknowledge(eventIds)
    override suspend fun restoreSnapshot(records: List<SyncEvent>, fences: Map<String, Long>): Int? =
        ready.store.restoreSnapshot(records, fences)
    override suspend fun mergeSnapshot(records: List<SyncEvent>, fences: Map<String, Long>, now: Instant): Int =
        ready.store.mergeSnapshot(records, fences, now)
}

/** The shared adapter contract bound to a real encrypted store; platforms only supply [newEnv]. */
abstract class SqlCareStoreContract : CareStoreContract() {
    abstract fun newEnv(): SqlNativeEnv
    private val envs = mutableListOf<SqlNativeEnv>()
    private val stores = mutableListOf<SqlContractStore>()

    override suspend fun create(): TestStore {
        val env = newEnv().also { envs += it }
        return SqlContractStore(env).also { stores += it }
    }

    override suspend fun reopen(store: TestStore): TestStore {
        (store as SqlContractStore).reopenFromDisk()
        return store
    }

    @AfterTest
    fun tearDownContractStores() {
        stores.forEach { runCatching { it.close() } }
        envs.forEach { runCatching { it.cleanUp() } }
        stores.clear()
        envs.clear()
    }
}
