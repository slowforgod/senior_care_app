package carefull.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * The visible activity, for the pieces that need one (the permission prompts and Kakao login). Set by MainActivity at
 * create and cleared at destroy; held weakly so a finished activity is never kept alive.
 */
object AndroidHost {
    @Volatile private var ref: WeakReference<ComponentActivity>? = null
    @Volatile private var permissions: PermissionPrompter? = null
    @Volatile private var photoPicker: ResultPrompter<PickVisualMediaRequest, Uri?>? = null
    @Volatile private var envelopeCamera: ResultPrompter<Intent, ActivityResult>? = null

    val activity: ComponentActivity? get() = ref?.get()

    /** Must be called from `ComponentActivity.onCreate` (the result launcher has to be registered before STARTED). */
    fun attach(activity: ComponentActivity) {
        ref = WeakReference(activity)
        permissions = PermissionPrompter(activity)
        photoPicker = ResultPrompter(activity, ActivityResultContracts.PickVisualMedia())
        envelopeCamera = ResultPrompter(activity, ActivityResultContracts.StartActivityForResult())
    }

    fun detach(activity: ComponentActivity) {
        if (ref?.get() === activity) {
            ref = null
            permissions = null
            photoPicker = null
            envelopeCamera = null
        }
    }

    /** True when [permission] is granted. */
    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Shows the system prompt for [permission] and returns the answer; false without a visible activity or when the
     * system shows no prompt any more (denied twice).
     */
    suspend fun request(permission: String): Boolean = permissions?.request(permission) ?: false

    fun shouldAskAgain(permission: String): Boolean = activity?.shouldShowRequestPermissionRationale(permission) == true

    /**
     * The system photo picker (images only, one item; no storage permission). Null when the user closed it or no activity
     * is visible. The returned `content://` URI is read once into memory; no persistable permission is taken.
     */
    suspend fun pickImage(): Uri? =
        photoPicker?.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    /** Starts [intent] (the in-app envelope camera) for a result; null without a visible activity. */
    suspend fun startForResult(intent: Intent): ActivityResult? = envelopeCamera?.launch(intent)
}

/** One launcher registered at create; one request at a time (the same pattern as [PermissionPrompter]). */
private class ResultPrompter<I, O>(activity: ComponentActivity, contract: ActivityResultContract<I, O>) {
    private val mutex = Mutex()
    private var pending: CompletableDeferred<O>? = null
    private val launcher = activity.registerForActivityResult(contract) { result -> pending?.complete(result) }

    suspend fun launch(input: I): O = mutex.withLock {
        val answer = CompletableDeferred<O>()
        pending = answer
        try {
            withContext(Dispatchers.Main.immediate) { launcher.launch(input) }
            answer.await()
        } finally {
            pending = null
        }
    }
}

private class PermissionPrompter(private val activity: ComponentActivity) {
    private val mutex = Mutex()
    private var pending: CompletableDeferred<Boolean>? = null
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.complete(granted)
    }

    suspend fun request(permission: String): Boolean = mutex.withLock {
        if (AndroidHost.isGranted(activity, permission)) return@withLock true
        val answer = CompletableDeferred<Boolean>()
        pending = answer
        try {
            withContext(Dispatchers.Main.immediate) { launcher.launch(permission) }
            answer.await()
        } finally {
            pending = null
        }
    }
}

/** The notification, microphone and camera permissions of this app, with Android's own "asked before" bookkeeping. */
object AndroidPermissions {
    const val NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS
    const val MICROPHONE = Manifest.permission.RECORD_AUDIO
    const val CAMERA = Manifest.permission.CAMERA

    private const val PREFS = "carefull_permissions"

    fun asked(context: Context, permission: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(permission, false)

    fun markAsked(context: Context, permission: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(permission, true).apply()
    }

    /** Android 13+ asks at run time; below that notifications are on unless the user switched them off in Settings. */
    val notificationsNeedPrompt: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}
