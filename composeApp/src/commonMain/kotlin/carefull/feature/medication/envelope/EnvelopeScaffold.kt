package carefull.feature.medication.envelope

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.MoreBelowHint
import carefull.ui.SecondaryButton

/**
 * One screen of the envelope flow: "← 돌아가기" top left (지침 8), the 28sp title, scrolling content with "아래에 더 있어요",
 * and a [footer] pinned under the scroll area (the main action stays on the first screen at the largest text, 지침 5).
 * When [titleKey] changes the screen reader's focus moves to the new title.
 */
@Composable
internal fun EnvelopeScaffold(
    title: String,
    titleKey: Any,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(titleKey) { scroll.scrollTo(0); runCatching { focus.requestFocus() } }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).testTag("envelope_scroll"),
                verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
            ) {
                if (onBack != null) SecondaryButton("← 돌아가기", onBack, Modifier.testTag("envelope_back").semantics { contentDescription = "돌아가기" })
                Text(
                    title, fontSize = CarefullSizes.Title, fontWeight = FontWeight.Bold,
                    modifier = Modifier.focusRequester(focus).focusable().semantics { heading() }.testTag("envelope_title"),
                )
                content()
            }
            MoreBelowHint(scroll)
        }
        if (footer != null) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = footer)
    }
}

/** A result or error line: red/green AND words, announced when it appears (지침 7, 9). */
@Composable
internal fun ResultText(text: String, tag: String, ok: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        text, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold,
        color = if (ok) CarefullColors.Success else CarefullColors.Danger,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}

internal fun noticeText(n: EnvelopeNotice) = when (n) {
    EnvelopeNotice.ImageCleared -> EnvelopeCopy.NOTICE_IMAGE_CLEARED
    EnvelopeNotice.CameraEnabled -> EnvelopeCopy.CAMERA_ENABLED
    EnvelopeNotice.MealsSaved -> EnvelopeCopy.MEALS_SAVED
}
