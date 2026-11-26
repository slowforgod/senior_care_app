package carefull

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import carefull.app.App
import carefull.app.StorageHolder
import carefull.platform.AndroidStorage

class MainActivity : ComponentActivity() {
    private lateinit var lease: StorageHolder.Lease

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app has one fixed light color scheme, so the system bars must stay light-background/dark-icon even when
        // the device is in night mode (otherwise the clock and status icons turn white on the light app surface).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        // Debug builds may select an isolated test namespace and arm a storage fault from the launch intent; the
        // Release variant's DebugLaunchOptions always returns nothing.
        val options = DebugLaunchOptions.from(intent)
        lease = AndroidStorage.lease(applicationContext, options.namespace, options.faults)
        val storage = lease
        setContent {
            App(
                openStorage = { storage.get() },
                log = { marker -> Log.i("CarefullGraph", marker) },
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Every instance (rotation included) ends its own claim; the process-wide store closes, serialized against
        // writers and against any open, only after the last claim is gone, so a recreated activity never overlaps it.
        AndroidStorage.release(lease)
    }
}
