package carefull

import android.content.Intent
import carefull.platform.StorageFaultInjector

/**
 * Debug variant only (source set `androidDebug`; the Release build compiles the inert twin instead).
 * Intent extras: `carefull.namespace=<id>` isolates a separate database/key; `carefull.fail_once=<command>:<table>`
 * (or `<command>:before_commit` / `<command>:after_commit`) fails exactly one matching write checkpoint of this
 * process, then disarms itself, so a relaunch without the extra behaves normally.
 */
class DebugLaunchOptions private constructor(val namespace: String?, val faults: StorageFaultInjector?) {
    companion object {
        fun from(intent: Intent?): DebugLaunchOptions {
            val spec = intent?.getStringExtra("carefull.fail_once")
            return DebugLaunchOptions(intent?.getStringExtra("carefull.namespace"), spec?.let(::OneShotFault))
        }
    }

    private class OneShotFault(spec: String) : StorageFaultInjector {
        private val command = spec.substringBefore(':')
        private val checkpoint = spec.substringAfter(':')
        private var armed = true

        private fun fire(forCommand: String, at: String): Boolean {
            if (!armed || forCommand != command || at != checkpoint) return false
            armed = false
            return true
        }

        override fun failAfterTableWrite(command: String, table: String) = fire(command, table)
        override fun failBeforeCommit(command: String) = fire(command, "before_commit")
        override fun failAfterCommit(command: String) = fire(command, "after_commit")
    }
}
