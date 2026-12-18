package com.aether.feature.chat.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fa-rIR")
class SolarLabelsTest {
    @Test
    fun dayLabelsRespectNowruzAndLocalMidnight() {
        val zone = ZoneId.of("Asia/Tehran")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val labels = ChatFormatters(context.resources, Locale.forLanguageTag("fa-IR"), zone)
        val today = LocalDate.of(2025, 3, 23)
        val nowruz = LocalDate.of(2025, 3, 21)
        assertEquals("امروز", labels.day(today.toEpochDay(), today))
        assertEquals("دیروز", labels.day(today.minusDays(1).toEpochDay(), today))
        assertTrue(labels.day(nowruz.toEpochDay(), today).contains("۱ فروردین"))
        assertTrue(labels.day(nowruz.minusDays(1).toEpochDay(), today).contains("۱۴۰۳"))
        val atMidnight = nowruz.atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue(labels.dateTime(atMidnight).contains("۱ فروردین ۱۴۰۴"))
        assertTrue(labels.dateTime(atMidnight - 1).contains("اسفند ۱۴۰۳"))
    }
}
