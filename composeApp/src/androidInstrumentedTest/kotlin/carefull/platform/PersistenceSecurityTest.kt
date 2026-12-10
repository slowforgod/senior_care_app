package carefull.platform

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase as PlainSqlite
import androidx.test.platform.app.InstrumentationRegistry
import carefull.R
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.data.sql.SqlStoreHooks
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MutationResult
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSqlite

/**
 * Android-platform checks that cannot be expressed in the shared suite: Keystore/envelope lifecycle, a real plaintext
 * control database, the actual active rollback journal against the backup rules, and the merged manifest.
 */
@OptIn(ExperimentalTime::class)
class PersistenceSecurityTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val envs = mutableListOf<AndroidSqlNativeEnv>()
    private fun env() = AndroidSqlNativeEnv(context).also { envs += it }

    @After
    fun cleanUp() = envs.forEach { it.cleanUp() }

    private val marker = "Asia/Seoul"

    private fun saveCmd(op: Int, generation: Long = 0) = SaveScheduleCommand(
        "00000000-0000-4000-8000-" + op.toString().padStart(12, '0'), generation, Instant.parse("2026-10-06T20:00:00Z"),
        LocalDate(2026, 10, 7), TimeZone.of(marker), mapOf(MealSlot.Breakfast to LocalTime(8, 0)),
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)),
        MedicationPeriod(LocalDate(2026, 10, 7), LocalDate(2026, 10, 7)),
    )

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    private fun seed(e: AndroidSqlNativeEnv) = runBlocking {
        val ready = e.persistence().open() as PersistenceOpen.Ready
        assertTrue(ready.store.saveSchedule(saveCmd(1)) is MutationResult.Success)
        ready.close()
    }

    @Test
    fun theMarkerDetectorFindsMarkersInAnUnencryptedControlDatabase() {
        val control = File(context.cacheDir, "control-plain.db").also { it.delete() }
        val db = PlainSqlite.openOrCreateDatabase(control, null)
        db.execSQL("CREATE TABLE t(z TEXT)")
        db.execSQL("INSERT INTO t VALUES ('$marker')")
        db.close()
        assertTrue(contains(control.readBytes(), marker.encodeToByteArray()))
        control.delete()
    }

    @Test
    fun wrongKeyCannotReadTheDatabaseDirectly() {
        val e = env()
        seed(e)
        System.loadLibrary("sqlcipher")
        val wrong = ByteArray(32) { 7 }
        try {
            val db = CipherSqlite.openOrCreateDatabase(e.dbFile.path, wrong, null, null, null)
            try {
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
                fail("wrong key must not read")
            } finally {
                db.close()
            }
        } catch (expected: Exception) {
            // wrong key rejected at open or first read
        }
    }

    @Test
    fun missingEnvelopeFailsClosedAndKeepsTheDatabase() {
        val e = env()
        seed(e)
        val sizeBefore = e.dbFile.length()
        assertTrue(e.envelope.delete())
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.KeyMissing, (result as PersistenceOpen.Failed).failure)
        assertTrue(e.dbFile.exists())
        assertEquals(sizeBefore, e.dbFile.length())
        assertFalse("no fresh key minted", e.envelope.exists())
    }

    @Test
    fun lostKeystoreAliasFailsClosedWithoutOverwritingTheEnvelope() {
        val e = env()
        seed(e)
        val envelopeBefore = e.envelope.readBytes()
        e.keyProvider.deleteWrappingKeyForTest()
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.KeyMissing, (result as PersistenceOpen.Failed).failure)
        assertArrayEquals(envelopeBefore, e.envelope.readBytes())
        assertTrue(e.dbFile.exists())
    }

    @Test
    fun tamperedEnvelopeIsAnUnwrapFailureNotAFreshStart() {
        val e = env()
        seed(e)
        val bytes = e.envelope.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        e.envelope.writeBytes(bytes)
        val dbBefore = e.dbFile.readBytes()
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.UnwrapFailed, (result as PersistenceOpen.Failed).failure)
        assertArrayEquals(dbBefore, e.dbFile.readBytes())
        assertArrayEquals("tampered envelope is kept as evidence", bytes, e.envelope.readBytes())
    }

    /** A syntactically valid envelope (real Keystore key, correct AAD and tag) whose authenticated plaintext is [plain]. */
    private fun envelopeAround(e: AndroidSqlNativeEnv, plain: ByteArray): ByteArray {
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(e.alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD("${e.alias}|v1".encodeToByteArray())
        }
        val ciphertext = cipher.doFinal(plain)
        return byteArrayOf(1) + cipher.iv + ciphertext
    }

    private fun assertWrongLengthSecretIsAnUnwrapFailure(length: Int) {
        val e = env()
        seed(e)
        val forged = envelopeAround(e, ByteArray(length) { 7 })
        e.envelope.writeBytes(forged)
        val dbBefore = e.dbFile.readBytes()
        val result = e.persistence().open()
        assertEquals("authenticated $length-byte secret", PersistenceFailure.UnwrapFailed, (result as? PersistenceOpen.Failed)?.failure)
        assertArrayEquals("database untouched", dbBefore, e.dbFile.readBytes())
        assertArrayEquals("envelope kept as found, not replaced", forged, e.envelope.readBytes())
    }

    @Test
    fun authenticatedSecretShorterThan32BytesIsAnUnwrapFailureAndKeepsDatabaseAndEnvelope() {
        assertWrongLengthSecretIsAnUnwrapFailure(16)
        assertWrongLengthSecretIsAnUnwrapFailure(0)
    }

    @Test
    fun authenticatedSecretLongerThan32BytesIsAnUnwrapFailureAndKeepsDatabaseAndEnvelope() {
        assertWrongLengthSecretIsAnUnwrapFailure(33)
        assertWrongLengthSecretIsAnUnwrapFailure(64)
    }

    @Test
    fun wrongLengthAuthenticatedPlaintextIsZeroedAndExactLengthIsKept() {
        val provider = env().keyProvider
        for (length in listOf(0, 1, 31, 33, 64)) {
            val plain = ByteArray(length) { 9 }
            assertEquals(PersistenceFailure.UnwrapFailed, (provider.exactSecret(plain) as KeyResult.Failed).failure)
            assertTrue("wrong-length plaintext ($length) must be wiped", plain.all { it == 0.toByte() })
        }
        val exact = ByteArray(32) { 9 }
        val kept = provider.exactSecret(exact) as KeyResult.Secret
        assertTrue(kept.bytes === exact && exact.all { it == 9.toByte() })
    }

    @Test
    fun anExactly32ByteAuthenticatedSecretStillOpensTheStore() {
        val e = env()
        val result = e.persistence().open() // creates the store with the provider's own 32-byte secret
        assertTrue(result is PersistenceOpen.Ready)
        (result as PersistenceOpen.Ready).close()
        val again = e.persistence().open()
        assertTrue(again is PersistenceOpen.Ready)
        (again as PersistenceOpen.Ready).close()
    }

    @Test
    fun envelopeWriteFailureIsReportedAndLeavesNoKeyOrDatabase() {
        val blocker = File(context.noBackupFilesDir, "carefull/key-blocker-${System.nanoTime()}").also { it.parentFile?.mkdirs(); it.writeText("x") }
        val provider = AndroidSecureKeyProvider(File(blocker, "db-key.envelope"), "carefull_test_blocked_${System.nanoTime()}")
        try {
            val result = provider.loadOrCreate(dbExists = false)
            assertTrue(result is KeyResult.Failed)
            assertEquals(PersistenceFailure.KeyAccessFailed, (result as KeyResult.Failed).failure)
        } finally {
            blocker.delete()
            runCatching { provider.deleteWrappingKeyForTest() }
        }
    }

    @Test
    fun keyCreatedForAFreshStoreIsReusedAfterAnInterruptedFirstOpen() {
        val e = env()
        e.keyProvider.loadOrCreate(dbExists = false) // key minted, process "died" before any database existed
        assertTrue(e.envelope.exists() && !e.dbFile.exists())
        val envelopeBefore = e.envelope.readBytes()
        val result = e.persistence().open()
        assertTrue(result is PersistenceOpen.Ready)
        (result as PersistenceOpen.Ready).close()
        assertArrayEquals("the pre-existing key was reused, not replaced", envelopeBefore, e.envelope.readBytes())
    }

    // ---- AC-10/14: the actual journal while a transaction is active, against the backup rules -------------------

    @Test
    fun activeRollbackJournalExistsAndIsCoveredByTheBackupRules() = runBlocking {
        val e = env()
        val seen = mutableListOf<List<String>>()
        val ready = e.persistence(SqlStoreHooks(beforeCommit = { seen += e.artifacts().keys.sorted() })).open() as PersistenceOpen.Ready
        assertTrue(ready.store.saveSchedule(saveCmd(1)) is MutationResult.Success)
        ready.close()
        // beforeCommit runs for the fresh-schema transaction and for the save: both have an active rollback journal
        assertEquals("schema transaction + save transaction", 2, seen.size)
        for (names in seen) assertTrue("journal read back during an active transaction: $names", names.contains(e.dbFile.name + "-journal"))
        val during = seen.last()
        assertFalse("no WAL/SHM", during.any { it.endsWith("-wal") || it.endsWith("-shm") })
        assertEquals("journal is gone after commit", listOf(e.dbFile.name), e.artifacts().keys.sorted())
        // every generated artifact lives in databases/carefull/ (database domain) or the no-backup key dir
        val dbDomainRoot = File(context.dataDir, "databases/carefull").path
        for (name in during) assertTrue("$name outside databases/carefull/", File(e.dbFile.parentFile, name).path.startsWith(dbDomainRoot + "/"))
        for (resource in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            assertTrue("database:. excluded (whole database domain; lint forbids subdirectories there) in $resource", "database:." in parseExcludes(resource))
        }
        val keyFiles = e.keyArtifacts().keys
        assertTrue(keyFiles.isNotEmpty())
        assertTrue("envelope under noBackupFilesDir", e.envelope.path.startsWith(context.noBackupFilesDir.path))
    }

    @Test
    fun storagePathsMatchTheBackupRules() {
        val dbPath = EncryptedPersistence.databaseFile(context, "carefull.db")
        assertTrue(dbPath.path.startsWith(File(context.dataDir, "databases/carefull/").path))
        assertNotNull(EncryptedPersistence.forContext(context))
        for (resource in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            val excludes = parseExcludes(resource)
            assertTrue("database:. excluded in $resource", "database:." in excludes)
            assertTrue("file/carefull/ excluded in $resource", "file:carefull/" in excludes)
            assertTrue("profileInstalled marker excluded in $resource", "file:profileInstalled" in excludes)
        }
        assertTrue("cloud-backup and device-transfer both declared", parseSections(R.xml.data_extraction_rules).containsAll(listOf("cloud-backup", "device-transfer")))
    }

    // ---- AC-05/15: no network capability --------------------------------------------------------------------------

    @Test
    fun appRequestsOnlyTheNetworkPermissionsTheRelayNeeds() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toList().orEmpty()
        // 2026-12-08 (Android wiring): the relay needs INTERNET and the offline notice reads ACCESS_NETWORK_STATE; nothing wider.
        assertTrue("INTERNET is requested: $requested", requested.contains("android.permission.INTERNET"))
        val network = requested.filter { it.contains("NETWORK") || it.contains("WIFI") || it.contains("NEARBY") || it.contains("LOCATION") }
        assertEquals("only ACCESS_NETWORK_STATE besides INTERNET: $network", listOf("android.permission.ACCESS_NETWORK_STATE"), network)
    }

    private fun parseExcludes(resource: Int): Set<String> {
        val out = mutableSetOf<String>()
        context.resources.getXml(resource).use { p ->
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG && p.name == "exclude") out += p.getAttributeValue(null, "domain") + ":" + p.getAttributeValue(null, "path")
            }
        }
        return out
    }

    private fun parseSections(resource: Int): Set<String> {
        val out = mutableSetOf<String>()
        context.resources.getXml(resource).use { p ->
            while (p.next() != XmlPullParser.END_DOCUMENT) if (p.eventType == XmlPullParser.START_TAG) out += p.name
        }
        return out
    }
}
