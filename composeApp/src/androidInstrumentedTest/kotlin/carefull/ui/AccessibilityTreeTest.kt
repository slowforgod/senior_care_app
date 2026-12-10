package carefull.ui

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import carefull.MainActivity
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * D-01 regression at the Android accessibility boundary: the node tree TalkBack / uiautomator read. Uses the
 * framework UiAutomation (no new dependency). Every editable node must expose a non-blank accessible name, and the
 * visible Korean label must still be on screen.
 */
class AccessibilityTreeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var activity: MainActivity? = null

    @AfterTest
    fun tearDown() {
        activity?.runOnUiThread { activity?.finish() }
    }

    private fun launch(): MainActivity {
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("carefull.namespace", "uitest-" + System.nanoTime()).putExtra("carefull.test_session", "1")
        return (instrumentation.startActivitySync(intent) as MainActivity).also { activity = it }
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        out += node
        for (i in 0 until node.childCount) collect(node.getChild(i), out)
    }

    private fun snapshot(): List<AccessibilityNodeInfo> {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collect(instrumentation.uiAutomation.rootInActiveWindow, nodes)
        return nodes
    }

    /** Waits for a node whose visible text is [text], walks up to its clickable ancestor and clicks it. */
    private fun clickText(text: String) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val label = snapshot().firstOrNull { it.text?.toString() == text }
            if (label != null) {
                var target: AccessibilityNodeInfo? = label
                while (target != null && !target.isClickable) target = target.parent
                assertTrue(target != null, "'$text' is not exposed as a clickable node")
                assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK), "click on '$text' failed")
                return
            }
            Thread.sleep(250)
        }
        error("'$text' not found in the accessibility tree")
    }

    /** Waits until a node whose visible text starts with [prefix] is on screen (used to know a step change has finished). */
    private fun waitForTextStartingWith(prefix: String) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (snapshot().any { it.text?.toString()?.startsWith(prefix) == true }) return
            Thread.sleep(250)
        }
        error("no text starting with '$prefix' appeared in the accessibility tree")
    }

    /**
     * Asserts that every input on the current screen has an accessible name and that every expected name and visible
     * label is present. It polls until the expected names show up, so a screen that is still replacing the previous
     * one does not give a false result; on timeout it fails with what was last seen.
     */
    private fun assertInputsNamed(screen: String, expected: List<String>) {
        val deadline = System.currentTimeMillis() + 30_000
        var nodes = tree()
        var names = nodes.filter { it.className == "android.widget.EditText" }.map(::accessibleName)
        while (System.currentTimeMillis() < deadline && !expected.all { e -> names.any { it.contains(e) } }) {
            Thread.sleep(250)
            nodes = tree()
            names = nodes.filter { it.className == "android.widget.EditText" }.map(::accessibleName)
        }
        val edits = nodes.filter { it.className == "android.widget.EditText" }
        println("A11Y_EDIT_NAMES[$screen] $names")
        edits.forEachIndexed { i, e ->
            assertTrue(names[i].isNotBlank(), "$screen: EditText #$i (text='${e.text}') has no accessible name")
        }
        for (label in expected) {
            assertTrue(names.any { it.contains(label) }, "$screen: no input named '$label': $names")
            assertTrue(nodes.any { it.text?.toString()?.contains(label) == true }, "$screen: visible label '$label' missing")
        }
    }

    private fun tree(): List<AccessibilityNodeInfo> {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            collect(instrumentation.uiAutomation.rootInActiveWindow, nodes)
            if (nodes.any { it.className == "android.widget.EditText" }) return nodes
            Thread.sleep(250)
        }
        error("no EditText nodes found in the accessibility tree")
    }

    /**
     * The name TalkBack speaks for an input: the node's own content description / hint / label, otherwise the content
     * description or text of its non-focusable descendants (how Compose exposes a text field's semantics: the field is
     * the focusable EditText node and carries its name as a child node).
     */
    private fun accessibleName(edit: AccessibilityNodeInfo): String {
        val own = listOfNotNull(edit.contentDescription, edit.hintText, edit.labeledBy?.text).joinToString("|")
        if (own.isNotBlank()) return own
        val descendants = mutableListOf<AccessibilityNodeInfo>()
        for (i in 0 until edit.childCount) collect(edit.getChild(i), descendants)
        return descendants.filter { !it.isFocusable }
            .mapNotNull { (it.contentDescription ?: it.text)?.toString()?.takeIf(String::isNotBlank) }
            .joinToString("|")
    }

    /**
     * The first medication screen now has the two envelope entry buttons and no text inputs, so the check walks the
     * manual alarm editor (reached through the 직접 입력하기 button): the 먹는 날 수 input on step 1, and the 알림받을
     * 시간 inputs on step 3. Every input must keep a non-blank accessible name and its visible label.
     */
    @Test
    fun everyTextInputHasAnAccessibleNameAndVisibleLabelRemains() {
        launch()
        clickText("직접 입력하기")
        clickText("정한 날 수만큼 먹어요")
        assertInputsNamed("1/3 기간", listOf("먹는 날 수"))
        clickText("다음 단계")
        waitForTextStartingWith("2/3")
        clickText("다음 단계")
        waitForTextStartingWith("3/3")
        assertInputsNamed("3/3 알림 시간", listOf("알림받을 시간 1"))
    }
}
