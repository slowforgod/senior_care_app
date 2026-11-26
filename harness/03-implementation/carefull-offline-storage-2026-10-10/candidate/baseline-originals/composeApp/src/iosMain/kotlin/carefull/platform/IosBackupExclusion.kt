package carefull.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask

/**
 * iOS backup exclusion with read-back (Architecture §6): the store directory is excluded before any file is created,
 * then the database and every sidecar that exists. A value is accepted only when a fresh URL reads it back as true;
 * nil, an error or false is [PersistenceFailure.BackupExclusionFailed].
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
object IosBackupExclusion {
    const val STORE_DIRECTORY = "CarefullStore"
    const val DATABASE_FILE = "carefull.db"
    val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

    /** `Application Support/CarefullStore`, or null if the system cannot resolve Application Support. */
    fun defaultStoreDirectory(): String? =
        (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String)
            ?.let { "$it/$STORE_DIRECTORY" }

    /** Creates [directory] if needed and excludes it from backup. Returns null on success. */
    fun prepareDirectory(directory: String): PersistenceFailure? {
        val created = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            NSFileManager.defaultManager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = err.ptr)
        }
        if (!created) return PersistenceFailure.BackupExclusionFailed
        return if (excludeAndVerify(directory)) null else PersistenceFailure.BackupExclusionFailed
    }

    /** Excludes the database (required) and each existing sidecar; re-run after every open/reopen/recreate. */
    fun excludeDatabaseFiles(directory: String, database: String = DATABASE_FILE): PersistenceFailure? {
        val db = "$directory/$database"
        if (!excludeAndVerify(db)) return PersistenceFailure.BackupExclusionFailed
        for (suffix in SIDECAR_SUFFIXES) {
            val path = db + suffix
            if (NSFileManager.defaultManager.fileExistsAtPath(path) && !excludeAndVerify(path)) return PersistenceFailure.BackupExclusionFailed
        }
        return null
    }

    fun excludeAndVerify(path: String): Boolean {
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return false
        val set = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            NSURL.fileURLWithPath(path).setResourceValue(true, NSURLIsExcludedFromBackupKey, err.ptr)
        }
        return set && isExcluded(path) == true
    }

    /** Read-back through a new URL (NSURL caches resource values per instance). Null when missing or unreadable. */
    fun isExcluded(path: String): Boolean? = if (!NSFileManager.defaultManager.fileExistsAtPath(path)) null else memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        val values = NSURL.fileURLWithPath(path).resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), err.ptr) ?: return@memScoped null
        (values[NSURLIsExcludedFromBackupKey] as? NSNumber)?.boolValue
    }
}
