package carefull

import android.content.Intent
import carefull.platform.StorageFaultInjector

/** Release variant: no test namespace and no fault injection exist. */
class DebugLaunchOptions private constructor() {
    val namespace: String? get() = null
    val faults: StorageFaultInjector? get() = null

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun from(intent: Intent?) = DebugLaunchOptions()
    }
}
