package com.aether.feature.chat.ui

import android.content.res.Resources
import android.icu.text.SimpleDateFormat
import android.icu.util.TimeZone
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
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

/**
 * Locale-aware labels for timestamps, day pills, last-seen and durations. Immutable after construction (every field
 * uses a fixed locale and zone). Mutable ICU instances are private and accessed under their own locks.
 */
@Immutable
class ChatFormatters(private val resources: Resources, private val locale: Locale, private val zone: ZoneId) {
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale)
        .withDecimalStyle(DecimalStyle.of(locale))
    private val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .withDecimalStyle(DecimalStyle.of(locale))
    private val dayMonth = DateTimeFormatter.ofPattern("EEEE، d MMMM", locale).withDecimalStyle(DecimalStyle.of(locale))
    private val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
        .withDecimalStyle(DecimalStyle.of(locale))

    private val solar = if (locale.language == "fa") SolarLabels(zone) else null

    fun time(millis: Long): String = time.format(Instant.ofEpochMilli(millis).atZone(zone))

    fun dateTime(millis: Long): String = solar?.dateTime(millis) ?: full.format(Instant.ofEpochMilli(millis).atZone(zone))

    fun day(epochDay: Long, today: LocalDate = LocalDate.now(zone)): String {
        val day = LocalDate.ofEpochDay(epochDay)
        return when {
            day == today -> resources.getString(R.string.chat_today)
            day == today.minusDays(1) -> resources.getString(R.string.chat_yesterday)
            solar != null -> solar.day(day, today)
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
            else -> resources.getString(R.string.chat_last_seen_date, dateTime(millis))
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
            return if (h > 0) {
                String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.getDefault(), "%d:%02d", m, s)
            }
        }
    }
}

/** Use local noon for dividers, including dates when Tehran changed its offset at midnight. */
private class SolarLabels(private val zone: ZoneId) {
    private val persian = Locale.forLanguageTag("fa-IR-u-ca-persian")
    private fun pattern(value: String) = SimpleDateFormat(value, persian).apply { timeZone = TimeZone.getTimeZone(zone.id) }
    private val short = pattern("EEEE، d MMMM")
    private val long = pattern("d MMMM y")
    private val year = pattern("y")
    private val timestamp = pattern("d MMMM y، HH:mm")

    @Synchronized
    fun day(day: LocalDate, today: LocalDate): String {
        fun noon(date: LocalDate) = Date.from(date.atTime(12, 0).atZone(zone).toInstant())
        val at = noon(day)
        return if (year.format(at) == year.format(noon(today))) short.format(at) else long.format(at)
    }

    @Synchronized
    fun dateTime(millis: Long): String = timestamp.format(Date(millis))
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
