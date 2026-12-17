package com.aether.feature.auth.phone

import android.content.Context
import android.telephony.TelephonyManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject

/** The region to preselect in the country picker. */
fun interface DefaultRegionSource {
    fun regionCode(): String
}

/** SIM country, then the registered network's country, then the device locale; `US` when none is known. */
class TelephonyDefaultRegion @Inject constructor(@ApplicationContext private val context: Context) : DefaultRegionSource {
    override fun regionCode(): String {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        return sequenceOf(telephony?.simCountryIso, telephony?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrBlank() && it.length == 2 }
            ?.uppercase(Locale.ROOT)
            ?: FALLBACK
    }

    private companion object {
        const val FALLBACK = "US"
    }
}
