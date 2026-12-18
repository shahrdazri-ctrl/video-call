package com.aether.feature.auth.phone

import androidx.test.core.app.ApplicationProvider
import com.aether.feature.auth.sms.SmsCodeExtractor
import io.michaelrocks.libphonenumber.android.PhoneNumberUtil
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhoneNumbersTest {
    private val numbers = PhoneNumbers(PhoneNumberUtil.createInstance(ApplicationProvider.getApplicationContext<android.content.Context>()))

    @Test
    fun validNumbersBecomeE164AndInvalidOnesAreRejected() {
        assertEquals("+447400123456", numbers.toE164("GB", "07400 123456"))
        assertEquals("+14155552671", numbers.toE164("US", "(415) 555-2671"))
        assertEquals("+447400123456", numbers.toE164("US", "+44 7400 123456"))
        assertNull(numbers.toE164("GB", "07400 12"))
        assertNull(numbers.toE164("US", "555"))
        assertNull(numbers.toE164("DE", "abc"))
    }

    @Test
    fun formatsAsYouTypeInTheRegionsNationalStyle() {
        assertEquals("020 7946 0958", numbers.formatAsYouType("GB", "02079460958"))
        assertEquals("(415) 555-2671", numbers.formatAsYouType("US", "4155552671"))
        assertEquals("+44 20 7946 0958", numbers.formatInternational("+442079460958"))
    }

    @Test
    fun countryListIsLocalizedSortedAndCarriesCallingCodes() {
        val countries = numbers.countries(Locale.US)
        assertTrue(countries.size > 200)
        val uk = countries.single { it.regionCode == "GB" }
        assertEquals(44, uk.callingCode)
        assertEquals("+44", uk.dialPrefix)
        assertEquals("\uD83C\uDDEC\uD83C\uDDE7", uk.flag)
        assertEquals(countries.map { it.name }, countries.map { it.name }.sortedWith(java.text.Collator.getInstance(Locale.US)))
    }

    @Test
    fun countrySearchMatchesNamesAccentsCallingCodesAndRegionCodes() {
        val countries = listOf(
            Country("CI", "Côte d’Ivoire", 225),
            Country("GB", "United Kingdom", 44),
            Country("US", "United States", 1),
            Country("AE", "United Arab Emirates", 971),
        )
        assertEquals(listOf("CI"), CountrySearch.filter(countries, "cote").map { it.regionCode })
        assertEquals(listOf("GB"), CountrySearch.filter(countries, "+44").map { it.regionCode })
        assertEquals(listOf("GB"), CountrySearch.filter(countries, "gb").map { it.regionCode })
        assertEquals(listOf("AE", "GB", "US"), CountrySearch.filter(countries, "united").map { it.regionCode }.sorted())
        assertEquals(countries, CountrySearch.filter(countries, "  "))
    }

    @Test
    fun smsCodesAreExtractedFromCommonMessageShapes() {
        assertEquals("123456", SmsCodeExtractor.extract("Your Aether code is 123456. Do not share it."))
        assertEquals("482913", SmsCodeExtractor.extract("482-913 is your Aether verification code"))
        assertNull(SmsCodeExtractor.extract("Call 0123456789 now"))
        assertEquals("123456", SmsCodeExtractor.extract("کد ورود شما ۱۲۳۴۵۶"))
        assertEquals("123456", SmsCodeExtractor.extract("١٢٣-٤٥٦"))
        assertNull(SmsCodeExtractor.extract(null))
    }
}
