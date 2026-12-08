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

    @Test
    fun everyTextInputHasAnAccessibleNameAndVisibleLabelRemains() {
        launch()
        val nodes = tree()
        val edits = nodes.filter { it.className == "android.widget.EditText" }
        assertTrue(edits.size >= 4, "expected >= 4 text inputs, found ${edits.size}")
        val names = edits.map(::accessibleName)
        println("A11Y_EDIT_NAMES $names")
        edits.forEachIndexed { i, e ->
            assertTrue(names[i].isNotBlank(), "EditText #$i (text='${e.text}') has no accessible name")
        }
        for (expected in listOf("아침 식사 시간", "점심 식사 시간", "저녁 식사 시간", "식사 몇 분")) {
            assertTrue(names.any { it.contains(expected) }, "no input named '$expected': $names")
            assertTrue(nodes.any { it.text?.toString()?.contains(expected) == true }, "visible label '$expected' missing")
        }
    }
}
