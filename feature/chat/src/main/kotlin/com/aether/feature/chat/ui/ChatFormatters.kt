package com.aether.feature.chat.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.ConfigurationCompat
import com.aether.feature.chat.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Locale-aware labels for timestamps, day pills, last-seen and durations. Immutable after construction (every field
 * is a thread-safe `java.time` formatter fixed to one locale and zone), so it is a stable composable parameter.
 */
@Immutable
class ChatFormatters(private val resources: Resources, private val locale: Locale, private val zone: ZoneId) {
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    private val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    private val dayMonth = DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)
    private val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)

    fun time(millis: Long): String = time.format(Instant.ofEpochMilli(millis).atZone(zone))

    fun dateTime(millis: Long): String = full.format(Instant.ofEpochMilli(millis).atZone(zone))

    fun day(epochDay: Long, today: LocalDate = LocalDate.now(zone)): String {
        val day = LocalDate.ofEpochDay(epochDay)
        return when {
            day == today -> resources.getString(R.string.chat_today)
            day == today.minusDays(1) -> resources.getString(R.string.chat_yesterday)
            day.year == today.year -> dayMonth.format(day)
            else -> date.format(day)
        }
    }

    fun lastSeen(millis: Long?, today: LocalDate = LocalDate.now(zone)): String {
        if (millis == null) return resources.getString(R.string.chat_last_seen_recently)
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        return when (at.toLocalDate()) {
            today -> resources.getString(R.string.chat_last_seen_today, time.format(at))
            today.minusDays(1) -> resources.getString(R.string.chat_last_seen_yesterday, time.format(at))
            else -> resources.getString(R.string.chat_last_seen_date, full.format(at))
        }
    }

    fun timer(seconds: Long): String = resources.getString(
        when (seconds) {
            30L -> R.string.chat_timer_30s
            5 * 60L -> R.string.chat_timer_5m
            60 * 60L -> R.string.chat_timer_1h
            24 * 60 * 60L -> R.string.chat_timer_24h
            7 * 24 * 60 * 60L -> R.string.chat_timer_7d
            30 * 24 * 60 * 60L -> R.string.chat_timer_30d
            else -> R.string.chat_timer_90d
        },
    )

    companion object {
        fun duration(millis: Long): String {
            val total = (millis / 1000).coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
        }
    }
}

@Composable
fun rememberChatFormatters(): ChatFormatters {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(configuration) {
        val locale = ConfigurationCompat.getLocales(configuration)[0] ?: Locale.getDefault()
        ChatFormatters(context.resources, locale, ZoneId.systemDefault())
    }
}
