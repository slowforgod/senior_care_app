package carefull.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalTime

private fun twoDigits(n: Int) = n.toString().padStart(2, '0')

/** Minutes offered: every 5 minutes, plus [current] when it is off that step (a time saved earlier stays choosable). */
internal fun minuteOptions(current: Int?): List<Int> =
    ((0..55 step 5) + listOfNotNull(current)).distinct().sorted()

/**
 * A time as two select fields side by side, 시 (00-23) and 분 (5-minute steps), instead of typing or −/+ buttons.
 * [time] null: nothing chosen yet; the 분 field waits until an hour is chosen (the hour alone gives HH:00).
 * Test tags: `<tag>_hour`, `<tag>_minute`, and each option `<tag>_hour_08`, `<tag>_minute_30`.
 */
@Composable
fun TimeSelect(label: String, time: LocalTime?, onChange: (LocalTime) -> Unit, tag: String, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("${tag}_label"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
            SelectField(
                shown = time?.let { "${twoDigits(it.hour)}시" },
                placeholder = "시 고르기",
                description = "$label, 시" + (time?.let { ", ${it.hour}시" } ?: ", 고르지 않음"),
                options = (0..23).toList(),
                optionText = { "${twoDigits(it)}시" },
                onPick = { h -> onChange(LocalTime(h, time?.minute ?: 0)) },
                tag = "${tag}_hour",
                enabled = enabled,
                modifier = Modifier.weight(1f),
            )
            SelectField(
                shown = time?.let { "${twoDigits(it.minute)}분" },
                placeholder = "분",
                description = "$label, 분" + (time?.let { ", ${it.minute}분" } ?: ", 시를 먼저 골라 주세요"),
                options = minuteOptions(time?.minute),
                optionText = { "${twoDigits(it)}분" },
                onPick = { m -> time?.let { onChange(LocalTime(it.hour, m)) } },
                tag = "${tag}_minute",
                enabled = enabled && time != null,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** One select field: a big outlined box showing the choice (▼); pressing it opens the list. */
@Composable
private fun SelectField(
    shown: String?,
    placeholder: String,
    description: String,
    options: List<Int>,
    optionText: (Int) -> String,
    onPick: (Int) -> Unit,
    tag: String,
    enabled: Boolean,
    modifier: Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            border = BorderStroke(2.dp, if (enabled) CarefullColors.Primary else CarefullColors.Border),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = CarefullColors.Ink, disabledContainerColor = CarefullColors.Quiet, disabledContentColor = CarefullColors.Ink2),
            modifier = Modifier.fillMaxWidth().heightIn(min = CarefullSizes.ButtonHeight).testTag(tag).semantics { contentDescription = description },
        ) {
            Text(shown ?: placeholder, fontSize = if (shown != null) 26.sp else 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("▼", fontSize = 18.sp, color = if (enabled) CarefullColors.Primary else CarefullColors.Ink2)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { v ->
                DropdownMenuItem(
                    text = { Text(optionText(v), fontSize = CarefullSizes.Body, fontWeight = if (optionText(v) == shown) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; onPick(v) },
                    modifier = Modifier.heightIn(min = CarefullSizes.ButtonHeight).testTag("${tag}_${twoDigits(v)}"),
                )
            }
        }
    }
}
