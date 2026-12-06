package carefull.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared parts for docs/ux/시니어-UX-UI-지침.md. Anything pressable looks like a button with a text label (지침 1);
 * the one main action per screen is [PrimaryButton], others [SecondaryButton], erasing [DangerButton].
 */
private val ButtonShape = RoundedCornerShape(12.dp)
private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        contentPadding = ButtonPadding,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = CarefullColors.Quiet, disabledContentColor = CarefullColors.Ink2),
        border = if (enabled) null else BorderStroke(2.dp, CarefullColors.Border),
        modifier = modifier.heightIn(min = CarefullSizes.PrimaryButtonHeight),
    ) { Text(text, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fontSize: androidx.compose.ui.unit.TextUnit = 20.sp,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        contentPadding = ButtonPadding,
        border = BorderStroke(2.dp, if (enabled) CarefullColors.Primary else CarefullColors.Border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = CarefullColors.Primary, disabledContainerColor = CarefullColors.Quiet, disabledContentColor = CarefullColors.Ink2),
        modifier = modifier.heightIn(min = CarefullSizes.ButtonHeight),
    ) { Text(text, fontSize = fontSize, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

/** Erasing and withdrawing: red. [filled] for the confirming press, outlined for the first one. */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, filled: Boolean = false) {
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = ButtonShape,
            contentPadding = ButtonPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = CarefullColors.Danger, contentColor = CarefullColors.Paper,
                disabledContainerColor = CarefullColors.Quiet, disabledContentColor = CarefullColors.Ink2,
            ),
            border = if (enabled) null else BorderStroke(2.dp, CarefullColors.Border),
            modifier = modifier.heightIn(min = CarefullSizes.ButtonHeight),
        ) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = ButtonShape,
            contentPadding = ButtonPadding,
            border = BorderStroke(2.dp, if (enabled) CarefullColors.Danger else CarefullColors.Border),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = CarefullColors.Danger, disabledContainerColor = CarefullColors.Quiet, disabledContentColor = CarefullColors.Ink2),
            modifier = modifier.heightIn(min = CarefullSizes.ButtonHeight),
        ) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
    }
}

/**
 * One choice of a single-choice list (지침 1): the whole row is pressable; the chosen row is filled, shows a check and
 * the word "선택됨", and reports itself selected to VoiceOver/TalkBack.
 */
@Composable
fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().heightIn(min = CarefullSizes.ButtonHeight)
            // Disabled rows are greyed (dark text stays readable) so they do not look pressable (지침 1, 7).
            .background(if (!enabled) CarefullColors.Quiet else if (selected) CarefullColors.PrimaryContainer else CarefullColors.Paper, ButtonShape)
            .border(if (selected) 3.dp else 2.dp, if (selected) CarefullColors.Primary else CarefullColors.Border, ButtonShape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { stateDescription = if (selected) "선택됨" else "선택 안 됨" }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (selected) "✓" else "",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = CarefullColors.Primary,
            modifier = Modifier.widthIn(min = 24.dp).clearAndSetSemantics { },
        )
        Text(label, fontSize = CarefullSizes.Body, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (selected) {
            Text("선택됨", fontSize = CarefullSizes.Small, fontWeight = FontWeight.Bold, color = CarefullColors.OnPrimaryContainer, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

/**
 * Screen title (28sp bold, 지침 6). A sub-screen passes [onBack]: the same "돌아가기" button sits at the top left
 * (지침 8). [backTag] keeps each screen's existing test tag.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backTag: String = "back",
    titleTag: String? = null,
    backEnabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) {
            SecondaryButton("← 돌아가기", onBack, Modifier.testTag(backTag).semantics { contentDescription = "돌아가기" }, enabled = backEnabled)
        }
        Text(
            title,
            fontSize = CarefullSizes.Title,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() }.let { if (titleTag != null) it.testTag(titleTag) else it },
        )
    }
}

/** "아래에 더 있어요" under a scrolling area while there is more below it (지침 5). */
@Composable
fun MoreBelowHint(scroll: ScrollState, modifier: Modifier = Modifier) {
    if (!scroll.canScrollForward) return
    Text(
        "▼ 아래에 더 있어요",
        fontSize = CarefullSizes.Small,
        fontWeight = FontWeight.Bold,
        color = CarefullColors.Primary,
        modifier = modifier.fillMaxWidth().testTag("more_below").semantics { contentDescription = "아래에 더 있어요" },
    )
}

/** The fixed safety notice: plain text, no box (지침 1, 10). */
@Composable
fun SafetyNotice(lines: List<String>, modifier: Modifier = Modifier, tag: String) {
    Column(modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { Text(it, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2) }
    }
}

/**
 * "119에 전화하기" (지침 10, MVP §6.7): opens the phone app's dial screen only; the user places the call.
 * [emphasized] is the large form shown when an emergency expression was detected; [compact] (56dp, 지침 6 minimum)
 * is used above the keyboard.
 */
@Composable
fun Call119Button(tag: String, modifier: Modifier = Modifier, emphasized: Boolean = false, compact: Boolean = false) {
    val uri = LocalUriHandler.current
    Button(
        onClick = { runCatching { uri.openUri("tel:119") } },
        shape = ButtonShape,
        contentPadding = if (compact) PaddingValues(horizontal = 16.dp, vertical = 4.dp) else ButtonPadding,
        colors = ButtonDefaults.buttonColors(containerColor = CarefullColors.Danger, contentColor = CarefullColors.Paper),
        modifier = modifier.fillMaxWidth().heightIn(min = if (emphasized) 72.dp else if (compact) 56.dp else CarefullSizes.ButtonHeight).testTag(tag),
    ) {
        Text("119에 전화하기", fontSize = if (emphasized) 26.sp else if (compact) 20.sp else 22.sp, fontWeight = FontWeight.Bold)
    }
}

/** Bottom tab bar (지침 8): icon and word together, the current tab filled. */
data class BottomTab(val label: String, val icon: String, val tag: String, val selected: Boolean, val onClick: () -> Unit)

@Composable
fun BottomTabBar(tabs: List<BottomTab>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(CarefullColors.Border).padding(top = 2.dp).background(CarefullColors.Paper)) {
            tabs.forEach { t ->
                Column(
                    Modifier.weight(1f).heightIn(min = 72.dp)
                        .padding(4.dp)
                        .background(if (t.selected) CarefullColors.Primary else CarefullColors.Paper, ButtonShape)
                        .selectable(selected = t.selected, role = Role.Tab, onClick = t.onClick)
                        .semantics(mergeDescendants = true) { contentDescription = t.label; stateDescription = if (t.selected) "지금 화면" else "" }
                        .testTag(t.tag)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(t.icon, fontSize = 24.sp, modifier = Modifier.clearAndSetSemantics { })
                    Text(
                        t.label,
                        fontSize = CarefullSizes.Small,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        color = if (t.selected) CarefullColors.Paper else CarefullColors.Ink,
                    )
                }
            }
        }
    }
}
