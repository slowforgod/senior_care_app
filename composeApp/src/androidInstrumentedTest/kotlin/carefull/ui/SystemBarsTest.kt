package carefull.ui

import android.content.Intent
import android.os.Build
import android.view.WindowInsetsController
import androidx.test.platform.app.InstrumentationRegistry
import carefull.MainActivity
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * D-03: the app uses a fixed light scheme, so under system night mode the status/navigation bars must still ask for
 * dark icons (APPEARANCE_LIGHT_*_BARS), otherwise the clock and icons are white on the light surface.
 */
class SystemBarsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var activity: MainActivity? = null

    private fun shell(cmd: String) {
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).readBytes()
        }
    }

    @AfterTest
    fun tearDown() {
        activity?.runOnUiThread { activity?.finish() }
        shell("cmd uimode night no")
    }

    @Test
    fun systemBarIconsStayDarkOnTheLightSurfaceInNightMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return // WindowInsetsController appearance needs API 30
        shell("cmd uimode night yes")
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("carefull.namespace", "uitest-" + System.nanoTime()).putExtra("carefull.test_session", "1")
        val a = instrumentation.startActivitySync(intent) as MainActivity
        activity = a
        instrumentation.waitForIdleSync()
        var appearance = 0
        instrumentation.runOnMainSync { appearance = a.window.insetsController?.systemBarsAppearance ?: 0 }
        println("SYSTEM_BARS night appearance=$appearance")
        assertTrue(appearance and WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS != 0, "status bar icons are light on a light surface")
        assertTrue(appearance and WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS != 0, "navigation bar icons are light on a light surface")
    }
}
