package carefull.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.writeToFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Real file-attribute read-back on the Simulator (AC-13 iOS half, adapter level) with Foundation APIs.
 * Keychain checks need an app-hosted keychain and live in iosApp/iosAppTests (the standalone test binary gets
 * errSecNotAvailable). Not SQLCipher: the files here are synthetic marker files, not an encrypted database.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosBackupExclusionTest {
    private val tempDir = NSTemporaryDirectory() + "carefull-test-" + NSUUID().UUIDString

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    private fun writeMarker(path: String) {
        val bytes = "synthetic-marker".encodeToByteArray()
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        assertTrue(data.writeToFile(path, atomically = true), "could not write $path")
    }

    @Test
    fun storeDirectoryDatabaseAndSidecarsReadBackExcluded() {
        assertNull(IosBackupExclusion.prepareDirectory(tempDir))
        assertEquals(true, IosBackupExclusion.isExcluded(tempDir))
        val db = "$tempDir/${IosBackupExclusion.DATABASE_FILE}"
        writeMarker(db)
        writeMarker("$db-wal")
        writeMarker("$db-shm")
        // Negative control: a fresh file is NOT excluded, so the read-back is not a default "true".
        assertEquals(false, IosBackupExclusion.isExcluded("$db-wal"))
        assertNull(IosBackupExclusion.excludeDatabaseFiles(tempDir))
        for (p in listOf(db, "$db-wal", "$db-shm")) assertEquals(true, IosBackupExclusion.isExcluded(p), "$p not excluded")
    }

    @Test
    fun missingDatabaseIsAFailureNotASuccess() {
        assertNull(IosBackupExclusion.prepareDirectory(tempDir))
        assertEquals(PersistenceFailure.BackupExclusionFailed, IosBackupExclusion.excludeDatabaseFiles(tempDir))
        assertNull(IosBackupExclusion.isExcluded("$tempDir/does-not-exist"))
    }

    @Test
    fun defaultStoreDirectoryIsApplicationSupportCarefullStore() {
        val dir = assertNotNull(IosBackupExclusion.defaultStoreDirectory())
        assertTrue(dir.endsWith("/Library/Application Support/CarefullStore"), dir)
    }
}

