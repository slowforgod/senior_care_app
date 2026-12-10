package carefull

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import carefull.app.App
import carefull.app.CloudWiring
import carefull.app.StorageHolder
import carefull.auth.AndroidKakaoLoginProvider
import carefull.auth.AndroidSessionStore
import carefull.auth.AuthApi
import carefull.auth.AuthViewModel
import carefull.auth.CloudApi
import carefull.auth.InMemoryPendingWithdrawal
import carefull.auth.InMemorySessionStore
import carefull.auth.PendingWithdrawal
import carefull.auth.SessionRejections
import carefull.auth.SessionStore
import carefull.auth.StoredSession
import carefull.auth.SharedPrefsPendingWithdrawal
import carefull.auth.liveToken
import carefull.checkin.CheckinSignals
import carefull.envelope.capture.AndroidEnvelopePlatform
import carefull.envelope.capture.EnvelopeCaptureHandoff
import carefull.envelope.capture.EnvelopeFixturePlatform
import carefull.feature.medication.envelope.EnvelopeSignals
import carefull.checkin.CheckinSlot
import carefull.feature.medication.alarm.MedicationSignals
import carefull.feature.medication.alarm.NotificationPlanner
import carefull.platform.AndroidHost
import carefull.platform.AndroidMedicationNotifier
import carefull.platform.AndroidStorage
import carefull.platform.NotificationDelivery
import carefull.qa.integration.AndroidQaPlatform
import carefull.qa.llm.relayHttpClient
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var lease: StorageHolder.Lease

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidHost.attach(this)
        // The app has one fixed light color scheme, so the system bars must stay light-background/dark-icon even when
        // the device is in night mode (otherwise the clock and status icons turn white on the light app surface).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        NotificationDelivery.ensureChannels(this)
        // Debug builds may select an isolated test namespace and arm a storage fault from the launch intent; the
        // Release variant's DebugLaunchOptions always returns nothing.
        val options = DebugLaunchOptions.from(intent)
        lease = AndroidStorage.lease(applicationContext, options.namespace, options.faults)
        val storage = lease
        // One relay config for Q&A and login; without a relay there is nothing to log in to, so the app opens as before.
        // A debug fake-session launch (UI tests) starts from a seeded in-memory session and an unreachable auth relay;
        // Q&A then sends the build's install token instead of a session. Release builds never have one.
        val fake = options.fakeAuthBackend
        val sessions: SessionStore =
            if (fake != null) InMemorySessionStore(StoredSession(UUID.randomUUID().toString(), Long.MAX_VALUE, "테스트")) else AndroidSessionStore(this, options.namespace)
        val pendingWithdrawal: PendingWithdrawal =
            if (fake != null) InMemoryPendingWithdrawal() else SharedPrefsPendingWithdrawal(this, options.namespace)
        val relay = AndroidQaPlatform.relayConfig(
            BuildConfig.CAREFULL_RELAY_URL,
            BuildConfig.CAREFULL_RELAY_TOKEN,
            sessionToken = { if (fake != null) null else sessions.liveToken(System.currentTimeMillis()) },
            onSessionRejected = { if (sessions.clearIfToken(it)) SessionRejections.shared.publish() },
            onConsentOutdated = { SessionRejections.shared.publishConsentOutdated(it) },
        )
        val kakao = AndroidKakaoLoginProvider(this)
        setContent {
            App(
                openStorage = { storage.get() },
                log = { marker -> Log.i("CarefullGraph", marker) },
                qaPlatform = { AndroidQaPlatform.create(applicationContext, relay) },
                notifier = AndroidMedicationNotifier(this),
                checkinEnabled = fake == null || options.checkinInFakeSession,
                envelope = { options.envelopeFixture?.let(EnvelopeFixturePlatform::create) ?: AndroidEnvelopePlatform.create(applicationContext) },
                cloud = relay?.takeIf { fake == null }?.let { config ->
                    CloudWiring(
                        backend = CloudApi(config, relayHttpClient()),
                        token = { sessions.liveToken(System.currentTimeMillis()) },
                        blocked = { pendingWithdrawal.isPending() },
                        onRejected = { if (sessions.clearIfToken(it)) SessionRejections.shared.publish() },
                        onConsentOutdated = { SessionRejections.shared.publishConsentOutdated(it) },
                    )
                },
                authViewModel = relay?.let { config ->
                    { scope, deviceData ->
                        AuthViewModel(
                            backend = fake ?: AuthApi(config, relayHttpClient()),
                            store = sessions,
                            kakao = kakao,
                            nowMs = System::currentTimeMillis,
                            scope = scope,
                            deviceData = deviceData,
                            pending = pendingWithdrawal,
                            rejections = SessionRejections.shared.events,
                            consentOutdated = SessionRejections.shared.consentOutdated,
                        )
                    }
                },
            )
        }
        handleNotificationIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        MedicationSignals.appBecameActive()
    }

    /**
     * A tapped notification: a check-in request id (`carefull.checkin.<slot>`) opens that question, every other Carefull
     * request the doses (the same rule as the iOS notification bridge).
     */
    private fun handleNotificationIntent(intent: Intent?) {
        val id = intent?.getStringExtra(NotificationDelivery.EXTRA_REQUEST_ID) ?: return
        intent.removeExtra(NotificationDelivery.EXTRA_REQUEST_ID)
        val slot = CheckinSlot.fromNotificationId(id)
        if (slot != null) CheckinSignals.requestOpenCheckin(slot)
        else if (id.startsWith(NotificationPlanner.PREFIX)) MedicationSignals.requestOpenMedication()
    }

    /** Out of sight (home, another app, lock): the envelope flow lets go of the photo (D-11). */
    override fun onStop() {
        super.onStop()
        EnvelopeSignals.appStopped()
        EnvelopeCaptureHandoff.clearIfIdle() // a camera photo nobody waits for does not stay in memory (F3)
    }

    override fun onDestroy() {
        super.onDestroy()
        // this activity's result launcher is gone: a camera photo arriving now has nobody to take it, so none is kept (F3)
        if (AndroidHost.activity === this) EnvelopeCaptureHandoff.close()
        AndroidHost.detach(this)
        // Every instance (rotation included) ends its own claim; the process-wide store closes, serialized against
        // writers and against any open, only after the last claim is gone, so a recreated activity never overlaps it.
        AndroidStorage.release(lease)
    }
}
