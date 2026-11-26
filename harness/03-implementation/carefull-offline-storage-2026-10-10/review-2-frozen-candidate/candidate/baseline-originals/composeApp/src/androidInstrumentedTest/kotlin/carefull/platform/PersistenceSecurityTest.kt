package carefull.platform

import android.content.Context
import android.database.sqlite.SQLiteDatabase as PlainSqlite
import androidx.test.platform.app.InstrumentationRegistry
import carefull.R
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSqlite

/** Real-platform checks (AC-12, AC-13 Android half). Unit tests cannot stand in for these. */
@OptIn(ExperimentalTime::class)
class PersistenceSecurityTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val envs = mutableListOf<TestPersistenceEnv>()
    private fun env(hook: (String) -> Unit = {}) = TestPersistenceEnv(context, hook).also { envs += it }

    @After
    fun cleanUp() = envs.forEach { it.cleanUp() }

    private val marker = "Asia/Seoul"
    private val markerSlot = "breakfast"

    private fun saveCmd(op: Int, generation: Long = 0) = SaveScheduleCommand(
        "00000000-0000-4000-8000-" + op.toString().padStart(12, '0'), generation, Instant.parse("2026-10-06T20:00:00Z"),
        LocalDate(2026, 10, 7), TimeZone.of(marker), mapOf(MealSlot.Breakfast to LocalTime(8, 0)),
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)),
    )

    private fun allBytes(e: TestPersistenceEnv): List<Pair<String, ByteArray>> {
        val files = e.dbFile.parentFile!!.listFiles { f -> f.name.startsWith(e.dbFile.name.removeSuffix(".db")) }.orEmpty().toList() + listOfNotNull(e.envelope.takeIf { it.exists() })
        return files.map { it.name to it.readBytes() }
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    @Test
    fun cipherIsActiveAndDataSurvivesReopenWithTheSameKey() = runBlocking {
        val e = env()
        val first = e.openReady()
        assertTrue(first.store.saveSchedule(saveCmd(1)) is MutationResult.Success)
        val before = first.store.observeSnapshot().first()
        first.close()
        val second = e.openReady()
        assertEquals(before, second.store.observeSnapshot().first())
        second.close()
    }

    @Test
    fun rawFilesContainNeitherPlaintextMarkersNorTheKey() = runBlocking {
        val e = env()
        val ready = e.openReady()
        ready.store.saveSchedule(saveCmd(1))
        ready.close()
        val secret = (e.keyProvider.loadOrCreate(dbExists = true) as KeyResult.Secret).bytes
        for ((name, bytes) in allBytes(e)) {
            assertFalse("$name has plaintext marker", contains(bytes, marker.encodeToByteArray()))
            assertFalse("$name has plaintext slot", contains(bytes, markerSlot.encodeToByteArray()))
            assertFalse("$name has sqlite header", contains(bytes.copyOf(16), "SQLite format 3".encodeToByteArray()))
            assertFalse("$name contains raw key", contains(bytes, secret))
        }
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
    fun wrongKeyCannotReadTheDatabase() = runBlocking {
        val e = env()
        e.openReady().also { it.store.saveSchedule(saveCmd(1)); it.close() }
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
    fun missingEnvelopeFailsClosedAndKeepsTheDatabase() = runBlocking {
        val e = env()
        e.openReady().also { it.store.saveSchedule(saveCmd(1)); it.close() }
        val sizeBefore = e.dbFile.length()
        assertTrue(e.envelope.delete())
        val result = e.persistence().open()
        assertTrue(result is PersistenceOpen.Failed)
        assertEquals(PersistenceFailure.KeyMissing, (result as PersistenceOpen.Failed).failure)
        assertTrue(e.dbFile.exists())
        assertEquals(sizeBefore, e.dbFile.length())
        assertFalse("no fresh key minted", e.envelope.exists())
    }

    @Test
    fun lostKeystoreAliasFailsClosedWithoutOverwritingTheEnvelope() = runBlocking {
        val e = env()
        e.openReady().also { it.store.saveSchedule(saveCmd(1)); it.close() }
        val envelopeBefore = e.envelope.readBytes()
        e.keyProvider.deleteWrappingKeyForTest()
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.KeyMissing, (result as PersistenceOpen.Failed).failure)
        assertArrayEquals(envelopeBefore, e.envelope.readBytes())
        assertTrue(e.dbFile.exists())
    }

    @Test
    fun tamperedEnvelopeIsAnUnwrapFailureNotAFreshStart() = runBlocking {
        val e = env()
        e.openReady().also { it.store.saveSchedule(saveCmd(1)); it.close() }
        val bytes = e.envelope.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        e.envelope.writeBytes(bytes)
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.UnwrapFailed, (result as PersistenceOpen.Failed).failure)
        assertTrue(e.dbFile.exists())
    }

    @Test
    fun unsupportedSchemaVersionIsReportedAndDataKept() = runBlocking {
        val e = env()
        e.openReady().also { it.store.saveSchedule(saveCmd(1)); it.close() }
        val secret = (e.keyProvider.loadOrCreate(dbExists = true) as KeyResult.Secret).bytes
        System.loadLibrary("sqlcipher")
        CipherSqlite.openOrCreateDatabase(e.dbFile.path, secret, null, null, null).also {
            it.execSQL("PRAGMA user_version = 99")
            it.close()
        }
        val result = e.persistence().open()
        assertEquals(PersistenceFailure.UnsupportedSchema, (result as PersistenceOpen.Failed).failure)
        assertTrue(e.dbFile.exists())
    }

    @Test
    fun midTransactionWriteFailureRollsEverythingBack() = runBlocking {
        val e = env { table -> if (table == "outbox") throw IllegalStateException("injected write failure") }
        val failing = e.openReady()
        try {
            failing.store.saveSchedule(saveCmd(1))
            fail("expected PersistenceException")
        } catch (expected: PersistenceException) {
            assertEquals("commit", expected.stage)
        }
        assertTrue(failing.store.observeSnapshot().first().meals.isEmpty())
        failing.close()
        val clean = e.openReady(hook = {})
        assertTrue("rolled back on disk", clean.store.observeSnapshot().first().meals.isEmpty())
        assertTrue(clean.store.pending(100).isEmpty())
        clean.close()
    }

    @Test
    fun failedDeleteAllKeepsTheDataAndReopenShowsIt() = runBlocking {
        val e = env()
        val ready = e.openReady()
        ready.store.saveSchedule(saveCmd(1))
        val snapshot = ready.store.observeSnapshot().first()
        ready.close()
        val failing = e.openReady { table -> if (table == "tombstone") throw IllegalStateException("injected") }
        try {
            failing.store.deleteAll(DeleteAllCommand("00000000-0000-4000-8000-000000000002", snapshot.generation, Instant.parse("2026-10-06T21:00:00Z")))
            fail("expected PersistenceException")
        } catch (expected: PersistenceException) {
        }
        failing.close()
        val reopened = e.openReady(hook = {})
        assertEquals(snapshot, reopened.store.observeSnapshot().first())
        reopened.close()
    }

    // ---- AC-13 Android half: backup rules wired and consistent with the real storage paths ---------------------

    @Test
    fun storagePathsMatchTheBackupRules() {
        val production = EncryptedPersistence.forContext(context)
        val dbPath = EncryptedPersistence.databaseFile(context, "carefull.db")
        assertTrue(dbPath.path.startsWith(File(context.dataDir, "databases/carefull/").path))
        val keyPath = File(context.noBackupFilesDir, "carefull/key/db-key.envelope")
        assertTrue("key lives in no-backup dir", keyPath.path.startsWith(context.noBackupFilesDir.path))
        assertNotNull(production)
        for (resource in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            val excludes = parseExcludes(resource)
            assertTrue("database/carefull/ excluded in $resource", "database:carefull/" in excludes)
            assertTrue("file/carefull/ excluded in $resource", "file:carefull/" in excludes)
        }
        assertTrue("cloud-backup and device-transfer both declared", parseSections(R.xml.data_extraction_rules).containsAll(listOf("cloud-backup", "device-transfer")))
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
