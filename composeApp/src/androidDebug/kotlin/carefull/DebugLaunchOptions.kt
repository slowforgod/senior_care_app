package carefull

import android.content.Intent
import carefull.auth.AuthBackend
import carefull.auth.AuthException
import carefull.auth.AuthFailure
import carefull.auth.ConsentItem
import carefull.auth.Me
import carefull.platform.StorageFaultInjector

/**
 * Debug variant only (source set `androidDebug`; the Release build compiles the inert twin instead).
 * Intent extras: `carefull.namespace=<id>` isolates a separate database/key; `carefull.fail_once=<command>:<table>`
 * (or `<command>:before_commit` / `<command>:after_commit`) fails exactly one matching write checkpoint of this
 * process, then disarms itself, so a relaunch without the extra behaves normally.
 */
class DebugLaunchOptions private constructor(
    val namespace: String?,
    val faults: StorageFaultInjector?,
    /** `carefull.test_session=1`: the login gate starts from a seeded in-memory session and an auth relay that is never reached. */
    val fakeAuthBackend: AuthBackend?,
    /** `carefull.test_checkin=1`: keep the check-in on in a fake-session launch (check-in UI tests). */
    val checkinInFakeSession: Boolean,
    /** `carefull.test_envelope=<scenario>`: a synthetic camera and reader for the envelope UI tests (no camera needed). */
    val envelopeFixture: String?,
) {
    companion object {
        fun from(intent: Intent?): DebugLaunchOptions {
            val spec = intent?.getStringExtra("carefull.fail_once")
            return DebugLaunchOptions(
                intent?.getStringExtra("carefull.namespace"),
                spec?.let(::OneShotFault),
                if (intent?.getStringExtra("carefull.test_session") == "1") OfflineAuthBackend else null,
                intent?.getStringExtra("carefull.test_checkin") == "1",
                intent?.getStringExtra("carefull.test_envelope"),
            )
        }
    }

    /** Every account call fails as if offline, so nothing reaches the relay. */
    private object OfflineAuthBackend : AuthBackend {
        override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>) = throw AuthException(AuthFailure.NETWORK)
        override suspend fun me(sessionToken: String): Me = throw AuthException(AuthFailure.NETWORK)
        override suspend fun logout(sessionToken: String) = throw AuthException(AuthFailure.NETWORK)
        override suspend fun withdraw(sessionToken: String): Boolean = throw AuthException(AuthFailure.NETWORK)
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
