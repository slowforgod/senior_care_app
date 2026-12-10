package carefull.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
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

/**
 * "아래에 더 있어요" at the bottom edge of a scrolling area while there is more below it (지침 5).
 *
 * It floats over the scroll area ([BoxScope]) and never takes room from it. A hint placed beside the scroll area changed
 * the viewport height each time it appeared or vanished; where the content was only a little taller than the viewport,
 * scrolling to the end hid the hint, the viewport grew, the content fit again and snapped back to the top, so a first
 * scroll looked frozen (현 2026-12-07).
 */
@Composable
fun BoxScope.MoreBelowHint(scroll: ScrollState, modifier: Modifier = Modifier) {
    if (!scroll.canScrollForward) return
    Text(
        "▼ 아래에 더 있어요",
        fontSize = CarefullSizes.Small,
        fontWeight = FontWeight.Bold,
        color = CarefullColors.Primary,
        modifier = modifier.align(Alignment.BottomCenter).fillMaxWidth().background(CarefullColors.Paper).testTag("more_below")
            .semantics { contentDescription = "아래에 더 있어요" },
    )
}

/** The fixed safety notice: plain text, no box (지침 1, 10). */
@Composable
fun SafetyNotice(lines: List<String>, modifier: Modifier = Modifier, tag: String) {
    Column(modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { Text(it, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2) }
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

/**
 * A choice that may be on together with others (복약시기, 알림받을 때): the whole row is pressable, the chosen row is filled,
 * shows a check and the word "선택됨"; the unchosen row says "선택 안 됨" in words too (지침 1, 7). A checkbox for screen readers.
 */
@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, note: String? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = CarefullSizes.ButtonHeight)
            .background(if (!enabled) CarefullColors.Quiet else if (checked) CarefullColors.PrimaryContainer else CarefullColors.Paper, ButtonShape)
            .border(if (checked) 3.dp else 2.dp, if (checked) CarefullColors.Primary else CarefullColors.Border, ButtonShape)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .semantics(mergeDescendants = true) { stateDescription = if (checked) "선택됨" else "선택 안 됨" }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (checked) "✓" else "",
            fontSize = 24.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary,
            modifier = Modifier.widthIn(min = 24.dp).clearAndSetSemantics { },
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = CarefullSizes.Body, fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
            if (note != null) Text(note, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2)
        }
        Text(
            if (checked) "선택됨" else "선택 안 됨",
            fontSize = CarefullSizes.Small, fontWeight = FontWeight.Bold,
            color = if (checked) CarefullColors.OnPrimaryContainer else CarefullColors.Ink2,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/**
 * One value of the photo confirmation: label above, value below (stacked, so large text never clips), the source of the
 * value in words, and "고치기" at the right edge. A blank value has a thick red border AND the word "빈칸" (지침 7). The
 * whole row is one pressable accessibility element read as "label, value, note, 눌러서 고치기".
 */
@Composable
fun FieldRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    blank: Boolean = false,
    note: String? = null,
    attention: String? = null,
    actionLabel: String = "고치기",
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val spoken = if (blank) "$label, 빈칸, 채워야 해요, 눌러서 채우기" else "$label, $value" + (note?.let { ", $it" } ?: "") + (attention?.let { ", $it" } ?: "") + ", 눌러서 고치기"
    Row(
        modifier.fillMaxWidth().heightIn(min = CarefullSizes.ButtonHeight)
            .background(if (blank) CarefullColors.DangerContainer else CarefullColors.Paper, ButtonShape)
            .border(if (blank) 4.dp else 2.dp, if (blank) CarefullColors.Danger else CarefullColors.Border, ButtonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (blank) CarefullColors.Danger else CarefullColors.Ink)
            if (note != null) Text(note, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2)
            if (attention != null) Text(attention, fontSize = CarefullSizes.Small, fontWeight = FontWeight.Bold, color = CarefullColors.Danger)
        }
        Text(actionLabel + " ›", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary)
    }
}

/**
 * The photo preview beside the read values (AC-06). It shows the bitmap handed in by the state and nothing else; the state
 * drops it in the same event as the photo is released, and nothing here animates it (a released Android bitmap is
 * recycled: drawing it again would crash). At a large text scale it is shorter so the values stay on the first screen.
 */
@Composable
fun ThumbnailBox(bitmap: ImageBitmap?, description: String, modifier: Modifier = Modifier) {
    val compact = LocalDensity.current.fontScale >= 1.5f
    Box(
        modifier.fillMaxWidth().heightIn(max = if (compact) 96.dp else 160.dp).background(CarefullColors.Quiet, ButtonShape)
            .border(2.dp, CarefullColors.Border, ButtonShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = description, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = if (compact) 96.dp else 160.dp))
        } else {
            Text("사진", fontSize = CarefullSizes.Small, modifier = Modifier.padding(16.dp).semantics { contentDescription = description })
        }
    }
}

/**
 * A modal message with its own buttons (the reject popup). Its own window layer, so screen readers cannot reach the screen
 * behind it; the title is the pane title and the first thing a screen reader lands on. Back and a tap outside call
 * [onDismiss]. Taller than the screen: the content scrolls and every button stays reachable.
 */
@Composable
fun ReasonDialog(title: String, body: String, onDismiss: () -> Unit, tag: String, bodyTag: String, buttons: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().imePadding().padding(16.dp)
                .semantics { paneTitle = title; isTraversalGroup = true }
                .testTag(tag),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .background(CarefullColors.Paper, RoundedCornerShape(16.dp)).padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
            ) {
                Text(title, fontSize = CarefullSizes.Title, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(body, fontSize = CarefullSizes.Body, modifier = Modifier.testTag(bodyTag))
                buttons()
            }
        }
    }
}
