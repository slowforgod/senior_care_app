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
    /** Files an SQLite rollback-journal store may legitimately contain; anything else is reported by [unexpectedFiles]. */
    val EXPECTED_SUFFIXES = listOf("", "-journal")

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

    /** Names of everything that is really in [directory] right now (no fixed suffix list); null if unreadable. */
    fun inventory(directory: String): List<String>? = memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(directory, err.ptr) as? List<*>)?.filterIsInstance<String>()?.sorted()
    }

    /**
     * Excludes and reads back the directory and every entry that actually exists in it (database, rollback journal,
     * any temp or unexpected file), then requires the database file itself to be among them. Re-run at every real write
     * checkpoint, after reopen, delete and re-creation. Null = all true.
     */
    fun excludeDatabaseFiles(directory: String, database: String = DATABASE_FILE): PersistenceFailure? {
        if (isExcluded(directory) != true) return PersistenceFailure.BackupExclusionFailed
        val names = inventory(directory) ?: return PersistenceFailure.BackupExclusionFailed
        if (database !in names) return PersistenceFailure.BackupExclusionFailed
        for (name in names) if (!excludeAndVerify("$directory/$name")) return PersistenceFailure.BackupExclusionFailed
        return null
    }

    /** Entries in [directory] that are neither the database nor its rollback journal (e.g. WAL/SHM or stray temp files). */
    fun unexpectedFiles(directory: String, database: String = DATABASE_FILE): List<String> =
        (inventory(directory) ?: emptyList()).filter { n -> EXPECTED_SUFFIXES.none { n == database + it } }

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
