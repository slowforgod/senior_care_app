@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.rag

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

/** Loads `<app>/rag/` (copied by the "Copy RAG bundle" Xcode phase). Throws [RagBundleException] on any problem. */
object IosRagBundle {
    fun load(directory: String = defaultDirectory()): RagBundle = RagBundle.load { name -> read("$directory/$name") }

    fun defaultDirectory(): String =
        (NSBundle.mainBundle.resourcePath ?: throw RagBundleException("no app resource path")) + "/rag"

    private fun read(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val out = ByteArray(data.length.toInt())
        if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return out
    }
}
