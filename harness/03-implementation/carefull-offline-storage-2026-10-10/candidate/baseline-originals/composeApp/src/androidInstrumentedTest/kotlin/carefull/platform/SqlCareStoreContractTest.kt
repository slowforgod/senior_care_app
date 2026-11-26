package carefull.platform

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import carefull.contract.SyncEvent
import carefull.data.ApplySyncResult
import carefull.data.CareStoreContract
import carefull.data.TestStore
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID

/** Test fixture: an isolated database + key envelope + Keystore alias per test instance. */
class TestPersistenceEnv(val context: Context, val afterTableWrite: (String) -> Unit = {}) {
    private val id = UUID.randomUUID().toString().take(8)
    val dbFile = EncryptedPersistence.databaseFile(context, "test-$id.db")
    val envelope = File(context.noBackupFilesDir, "carefull/key/test-$id.envelope")
    val alias = "carefull_test_$id"
    val keyProvider = AndroidSecureKeyProvider(envelope, alias)

    fun persistence(hook: (String) -> Unit = afterTableWrite) = EncryptedPersistence(dbFile, keyProvider, hook)

    fun openReady(hook: (String) -> Unit = afterTableWrite): PersistenceOpen.Ready =
        persistence(hook).open() as? PersistenceOpen.Ready ?: error("expected Ready")

    fun cleanUp() {
        runCatching { keyProvider.deleteWrappingKeyForTest() }
        dbFile.parentFile?.listFiles { f -> f.name.startsWith("test-$id") }?.forEach { it.delete() }
        envelope.delete()
    }
}

/** Forwards to the current encrypted store; [reopenFromDisk] closes the handle and opens the same file again. */
class SqlTestStore(private val env: TestPersistenceEnv) : TestStore {
    var ready: PersistenceOpen.Ready = env.openReady()
    private val store get() = ready.store

    fun reopenFromDisk() {
        ready.close()
        ready = env.openReady()
    }

    override fun observeSnapshot(): Flow<CareSnapshot> = store.observeSnapshot()
    override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult = store.saveSchedule(command)
    override suspend fun recordResult(command: RecordResultCommand): MutationResult = store.recordResult(command)
    override suspend fun deleteAll(command: DeleteAllCommand): MutationResult = store.deleteAll(command)
    override suspend fun pending(limit: Int): List<SyncEvent> = store.pending(limit)
    override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = store.applyRemote(event)
}

/** The shared adapter contract, bound to the real SQLCipher + Keystore stack on the emulator. */
class SqlCareStoreContractTest : CareStoreContract() {
    private val envs = mutableListOf<TestPersistenceEnv>()
    private val stores = mutableListOf<SqlTestStore>()

    override suspend fun create(): TestStore {
        val env = TestPersistenceEnv(InstrumentationRegistry.getInstrumentation().targetContext).also { envs += it }
        return SqlTestStore(env).also { stores += it }
    }

    override suspend fun reopen(store: TestStore): TestStore {
        (store as SqlTestStore).reopenFromDisk()
        return store
    }

    @org.junit.After
    fun tearDown() {
        stores.forEach { runCatching { it.ready.close() } }
        envs.forEach { it.cleanUp() }
    }
}
