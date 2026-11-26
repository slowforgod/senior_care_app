package carefull.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFBooleanGetTypeID
import platform.CoreFoundation.CFBooleanGetValue
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFGetTypeID
import platform.CoreFoundation.CFNumberGetTypeID
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCompare
import platform.CoreFoundation.CFStringGetTypeID
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFCompareEqualTo
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRetain
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecAttrSynchronizable
import platform.Security.kSecAttrSynchronizableAny
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecRandomDefault
import platform.Security.kSecReturnAttributes
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import kotlinx.cinterop.IntVar

/** iOS failure kinds of the encrypted-persistence spike (Architecture §6); mirrors the Android enum plus backup exclusion. */
enum class PersistenceFailure {
    KeyMissing, KeyAccessFailed, UnwrapFailed, CipherUnavailable, DatabaseReadFailed, BackupExclusionFailed, UnsupportedSchema,
}

sealed interface KeyResult {
    /** Raw database secret. Held only as long as needed to open the database. */
    class Secret(val bytes: ByteArray) : KeyResult
    class Failed(val failure: PersistenceFailure, val osStatus: Int? = null) : KeyResult
}

/** Attributes read back from the stored Keychain item (not the values that were requested). */
data class KeychainItemAttributes(val accessibleWhenUnlockedThisDeviceOnly: Boolean, val synchronizable: Boolean?)

/**
 * The DB secret (32 random bytes) is a Keychain generic password with `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`
 * and `kSecAttrSynchronizable=false`. The stored item's value and attributes are read back together; an item with
 * any other attributes, a wrong length, a duplicate or an OS error is a failure, never overwritten or replaced.
 * If the database already exists, a missing item is [PersistenceFailure.KeyMissing], never a reason to mint a new key.
 */
@OptIn(ExperimentalForeignApi::class)
class IosSecureKeyProvider(
    private val service: String = DEFAULT_SERVICE,
    private val account: String = DEFAULT_ACCOUNT,
) {
    fun loadOrCreate(dbExists: Boolean): KeyResult {
        when (val existing = keychainRead(service, account)) {
            is KeychainRead.Found -> return validated(existing)
            is KeychainRead.Error -> return KeyResult.Failed(PersistenceFailure.KeyAccessFailed, existing.status)
            KeychainRead.NotFound -> Unit
        }
        if (dbExists) return KeyResult.Failed(PersistenceFailure.KeyMissing)
        val secret = ByteArray(SECRET_BYTES)
        val random = secret.usePinned { SecRandomCopyBytes(kSecRandomDefault, SECRET_BYTES.convert(), it.addressOf(0)) }
        if (random != errSecSuccess) return KeyResult.Failed(PersistenceFailure.KeyAccessFailed, random)
        val added = keychainAdd(service, account, secret, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, synchronizable = false)
        secret.fill(0)
        // errSecDuplicateItem included: a concurrent/unknown item is never overwritten.
        if (added != errSecSuccess) return KeyResult.Failed(PersistenceFailure.KeyAccessFailed, added)
        return when (val stored = keychainRead(service, account)) {
            is KeychainRead.Found -> validated(stored)
            is KeychainRead.Error -> KeyResult.Failed(PersistenceFailure.KeyAccessFailed, stored.status)
            KeychainRead.NotFound -> KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        }
    }

    /** Read-back of the stored item's attributes for verification; null if there is no readable item. */
    fun storedAttributes(): KeychainItemAttributes? = when (val r = keychainRead(service, account)) {
        is KeychainRead.Found -> r.attributes.also { r.secret?.fill(0) }
        else -> null
    }

    private fun validated(found: KeychainRead.Found): KeyResult {
        val a = found.attributes
        val secret = found.secret
        if (!a.accessibleWhenUnlockedThisDeviceOnly || a.synchronizable != false || secret == null || secret.size != SECRET_BYTES) {
            secret?.fill(0)
            return KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        }
        return KeyResult.Secret(secret)
    }

    companion object {
        const val DEFAULT_SERVICE = "carefull.foundation.db"
        const val DEFAULT_ACCOUNT = "carefull.db.secret.v1"
        const val SECRET_BYTES = 32
    }
}

internal sealed interface KeychainRead {
    class Found(val secret: ByteArray?, val attributes: KeychainItemAttributes) : KeychainRead
    data object NotFound : KeychainRead
    class Error(val status: Int) : KeychainRead
}

@OptIn(ExperimentalForeignApi::class)
private inline fun <T> withDictionary(entries: List<Pair<CFStringRef?, CFTypeRef?>>, block: (CFDictionaryRef?) -> T): T {
    val dict = CFDictionaryCreateMutable(null, entries.size.convert(), kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    try {
        entries.forEach { (k, v) -> CFDictionaryAddValue(dict, k, v) }
        return block(dict)
    } finally {
        CFRelease(dict)
    }
}

/** Generic-password identity; any synchronizable state matches so that a wrongly synced item is seen and rejected. */
@OptIn(ExperimentalForeignApi::class)
private inline fun <T> withIdentity(service: String, account: String, block: (List<Pair<CFStringRef?, CFTypeRef?>>) -> T): T {
    val s = CFBridgingRetain(service)
    val a = CFBridgingRetain(account)
    try {
        return block(listOf(kSecClass to kSecClassGenericPassword, kSecAttrService to s, kSecAttrAccount to a))
    } finally {
        CFRelease(s)
        CFRelease(a)
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun keychainAdd(service: String, account: String, secret: ByteArray, accessible: CFStringRef?, synchronizable: Boolean): Int =
    withIdentity(service, account) { identity ->
        val data = secret.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), secret.size.convert()) }
        try {
            withDictionary(
                identity + listOf(
                    kSecValueData to data,
                    kSecAttrAccessible to accessible,
                    kSecAttrSynchronizable to (if (synchronizable) kCFBooleanTrue else kCFBooleanFalse),
                ),
            ) { SecItemAdd(it, null) }
        } finally {
            CFRelease(data)
        }
    }

@OptIn(ExperimentalForeignApi::class)
internal fun keychainDelete(service: String, account: String): Int = withIdentity(service, account) { identity ->
    withDictionary(identity + listOf(kSecAttrSynchronizable to kSecAttrSynchronizableAny)) { SecItemDelete(it) }
}

@OptIn(ExperimentalForeignApi::class)
internal fun keychainRead(service: String, account: String): KeychainRead = withIdentity(service, account) { identity ->
    withDictionary(
        identity + listOf(
            kSecAttrSynchronizable to kSecAttrSynchronizableAny,
            kSecReturnData to kCFBooleanTrue,
            kSecReturnAttributes to kCFBooleanTrue,
            kSecMatchLimit to kSecMatchLimitOne,
        ),
    ) { query ->
        memScoped {
            val out = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query, out.ptr)
            when {
                status == errSecItemNotFound -> KeychainRead.NotFound
                status != errSecSuccess -> KeychainRead.Error(status)
                else -> {
                    val result: CFDictionaryRef = out.value?.reinterpret() ?: return@memScoped KeychainRead.Error(status)
                    try {
                        val data: CFDataRef? = CFDictionaryGetValue(result, kSecValueData)?.reinterpret()
                        val secret = data?.let { d ->
                            val p = CFDataGetBytePtr(d)
                            ByteArray(CFDataGetLength(d).toInt()) { i -> p!![i].toByte() }
                        }
                        val accessible = CFDictionaryGetValue(result, kSecAttrAccessible)
                        val sync = CFDictionaryGetValue(result, kSecAttrSynchronizable)
                        KeychainRead.Found(
                            secret,
                            KeychainItemAttributes(
                                accessibleWhenUnlockedThisDeviceOnly = accessible != null && sameCfString(accessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly),
                                synchronizable = sync?.let { readCfFlag(it) },
                            ),
                        )
                    } finally {
                        CFRelease(result)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun sameCfString(ref: CFTypeRef, expected: CFStringRef?): Boolean =
    CFGetTypeID(ref) == CFStringGetTypeID() && CFStringCompare(ref.reinterpret(), expected, 0u) == kCFCompareEqualTo

/** The Keychain reports `sync` as a CFBoolean or a CFNumber; anything else is unknown (null), never "false". */
@OptIn(ExperimentalForeignApi::class)
private fun readCfFlag(ref: CFTypeRef): Boolean? = when (CFGetTypeID(ref)) {
    CFBooleanGetTypeID() -> CFBooleanGetValue(ref.reinterpret())
    CFNumberGetTypeID() -> memScoped {
        val v = alloc<IntVar>()
        val number: CFNumberRef = ref.reinterpret()
        if (CFNumberGetValue(number, kCFNumberIntType, v.ptr)) v.value != 0 else null
    }
    else -> null
}
