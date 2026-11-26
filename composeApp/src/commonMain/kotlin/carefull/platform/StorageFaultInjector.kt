package carefull.platform

import carefull.data.sql.SqlStoreHooks

/**
 * Debug/test seam, consulted at storage checkpoints. Production composition never installs one; only the debug
 * build sources (Android `androidDebug`, Swift `#if DEBUG`) implement it, so Release contains the hook points but no
 * injection behavior. Implementations decide "once" semantics themselves.
 */
interface StorageFaultInjector {
    fun failAfterTableWrite(command: String, table: String): Boolean
    fun failBeforeCommit(command: String): Boolean
    fun failAfterCommit(command: String): Boolean
}

/** Thrown by [injectedHooks] so a simulated failure is an ordinary exception at the checkpoint. */
class InjectedStorageFault(val checkpoint: String) : Exception("injected storage fault at $checkpoint")

/** Wraps [base] so every checkpoint also asks [injector]. A null injector returns [base] unchanged. */
fun injectedHooks(base: SqlStoreHooks, injector: StorageFaultInjector?): SqlStoreHooks {
    if (injector == null) return base
    var command = ""
    return SqlStoreHooks(
        afterTableWrite = { table ->
            base.afterTableWrite(table)
            if (injector.failAfterTableWrite(command, table)) throw InjectedStorageFault("after_$table")
        },
        beforeCommit = {
            base.beforeCommit()
            if (injector.failBeforeCommit(command)) throw InjectedStorageFault("before_commit")
        },
        afterCommit = {
            base.afterCommit()
            if (injector.failAfterCommit(command)) throw InjectedStorageFault("after_commit")
        },
        onCommand = { kind ->
            command = kind
            base.onCommand(kind)
        },
    )
}
