package com.aether.feature.chat.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.sheet.AetherBottomSheet
import com.aether.core.designsystem.sheet.SheetDetent
import com.aether.core.designsystem.sheet.rememberAetherSheetState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.chat.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.collections.immutable.persistentListOf

/** Glass bottom sheet driven by a boolean: animates in when [visible] turns true and out when it turns false. */
@Composable
fun ChatSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    detent: SheetDetent = SheetDetent.Half,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberAetherSheetState(
        initial = SheetDetent.Hidden,
        detents = persistentListOf(SheetDetent.Hidden, SheetDetent.Half, SheetDetent.Expanded),
    )
    val motion = AetherTheme.motion
    LaunchedEffect(visible) { state.animateTo(if (visible) detent else SheetDetent.Hidden, motion.sheetDetent()) }
    AetherBottomSheet(state = state, onDismissRequest = onDismiss, modifier = modifier) { content() }
}

@Composable
fun SheetTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = AetherTheme.typography.title,
        color = AetherTheme.colors.ink,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

/** One tappable sheet row with a leading icon. */
@Composable
fun SheetRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    tag: String? = null,
) {
    val colors = AetherTheme.colors
    val tint = if (destructive) colors.error else colors.ink
    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = AetherTheme.typography.body, color = tint)
    }
}

/** Primary pill button used at the bottom of composer sheets. */
@Composable
fun SheetButton(label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    Text(
        label,
        style = AetherTheme.typography.bodyEmphasis,
        color = if (enabled) colors.onAccent else colors.inkTertiary,
        modifier = modifier
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(if (enabled) colors.accent else colors.surfaceElevated)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        textAlign = TextAlign.Center,
    )
}

/** Pure date/time arithmetic of the custom reminder and scheduled-send pickers (Phases 097 / 104). */
object ScheduleMath {
    /** Days offered by the picker: today and the next [DAYS_AHEAD] days. */
    const val DAYS_AHEAD = 13

    fun days(today: LocalDate): List<LocalDate> = (0..DAYS_AHEAD).map { today.plusDays(it.toLong()) }

    fun combine(
        day: LocalDate,
        hour: Int,
        minute: Int,
        zone: ZoneId,
    ): Instant = day.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant()

    /** Must be at least a minute in the future. */
    fun isValid(at: Instant, now: Instant): Boolean = at.isAfter(now.plusSeconds(MIN_LEAD_SECONDS))

    /** Default suggestion: the next full hour that is at least [MIN_LEAD_SECONDS] away. */
    fun suggestion(now: Instant, zone: ZoneId): Instant {
        val local = now.atZone(zone).plusHours(1).withMinute(0).withSecond(0).withNano(0)
        return local.toInstant()
    }

    private const val MIN_LEAD_SECONDS = 59L
}

/** Day chips + keyboard time entry; [onConfirm] receives an instant validated to be in the future. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimePicker(confirmLabel: String, now: () -> Instant, onConfirm: (Instant) -> Unit, modifier: Modifier = Modifier) {
    val zone = remember { ZoneId.systemDefault() }
    val start = remember { ScheduleMath.suggestion(now(), zone).atZone(zone) }
    var epochDay by remember { mutableLongStateOf(start.toLocalDate().toEpochDay()) }
    val time = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute)
    val today = remember { now().atZone(zone).toLocalDate() }
    val locale = Locale.getDefault()
    val dayFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val colors = AetherTheme.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.chat_pick_date),
            style = AetherTheme.typography.labelSmall,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ScheduleMath.days(today), key = { it.toEpochDay() }) { day ->
                val selected = day.toEpochDay() == epochDay
                Text(
                    dayFormat.format(day),
                    style = AetherTheme.typography.labelSmall,
                    color = if (selected) colors.onAccent else colors.ink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) colors.accent else colors.surfaceElevated)
                        .clickable(role = Role.RadioButton) { epochDay = day.toEpochDay() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("pick-day-${day.toEpochDay()}"),
                )
            }
        }
        Text(
            stringResource(R.string.chat_pick_time),
            style = AetherTheme.typography.labelSmall,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        TimeInput(
            state = time,
            modifier = Modifier.padding(horizontal = 20.dp),
            colors = TimePickerDefaults.colors(),
        )
        val at = ScheduleMath.combine(LocalDate.ofEpochDay(epochDay), time.hour, time.minute, zone)
        SheetButton(
            confirmLabel,
            enabled = ScheduleMath.isValid(at, now()),
            onClick = { onConfirm(at) },
            modifier = Modifier.testTag("pick-confirm"),
        )
    }
}
