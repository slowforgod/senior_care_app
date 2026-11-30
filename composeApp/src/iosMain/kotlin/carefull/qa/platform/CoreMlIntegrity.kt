@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.platform

import carefull.qa.rag.RagBundleException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSData
import platform.Foundation.NSDataReadingMappedIfSafe
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile

/**
 * Checks the compiled e5 model in the app bundle against `e5-emb16.mlmodelc.sha256`, written at build time by
 * scripts/verify-coreml-ios.sh after the .mlpackage matched coreml-manifest.json (2026-11-30). Any missing file,
 * unreadable digest or hash difference throws, so the Q&A pipeline never comes up on a changed model.
 */
object CoreMlIntegrity {
    fun verify(modelDir: String, digestFile: String) {
        val listing = NSString.stringWithContentsOfFile(digestFile, NSUTF8StringEncoding, null)
            ?: throw RagBundleException("Core ML digest missing")
        val entries = listing.lines().filter { it.isNotBlank() }.map { line ->
            val hash = line.substringBefore("  ")
            val rel = line.substringAfter("  ", "")
            if (hash.length != 64 || rel.isEmpty() || rel.startsWith("/") || ".." in rel.split('/')) {
                throw RagBundleException("Core ML digest malformed")
            }
            rel to hash
        }
        if (entries.isEmpty()) throw RagBundleException("Core ML digest empty")
        for ((rel, want) in entries) {
            if (sha256Hex("$modelDir/$rel") != want) throw RagBundleException("Core ML model file changed")
        }
    }

    private fun sha256Hex(path: String): String {
        val data = NSData.dataWithContentsOfFile(path, NSDataReadingMappedIfSafe, null)
            ?: throw RagBundleException("Core ML model file missing")
        return memScoped {
            val out = allocArray<UByteVar>(CC_SHA256_DIGEST_LENGTH)
            CC_SHA256(data.bytes, data.length.toUInt(), out)
            (0 until CC_SHA256_DIGEST_LENGTH).joinToString("") { out[it].toString(16).padStart(2, '0') }
        }
    }
}
