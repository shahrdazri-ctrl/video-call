package com.aether.core.network.device

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import androidx.core.content.ContextCompat
import com.aether.core.common.log.SafeLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** System Data Saver (`ConnectivityManager.getRestrictBackgroundStatus`) as it applies to this app. */
enum class DataSaverState {
    /** Data Saver is off. */
    DISABLED,

    /** Data Saver is on but the user exempted Aether. */
    WHITELISTED,

    /** Data Saver is on and Aether is restricted on metered networks. */
    ENABLED,
}

/** Raw device signals behind [DeviceConstraints]. */
interface SystemConstraintsSource {
    val dataSaver: StateFlow<DataSaverState>

    /** `ActivityManager.isLowRamDevice` — fixed for the lifetime of the device. */
    val lowRamDevice: Boolean

    fun start()

    fun stop()
}

/**
 * Reads Data Saver from `ConnectivityManager.restrictBackgroundStatus` and refreshes it on
 * `ACTION_RESTRICT_BACKGROUND_CHANGED` (only delivered to receivers registered at runtime, hence [start]).
 */
class AndroidSystemConstraintsSource(
    private val context: Context,
    private val connectivityManager: ConnectivityManager,
    activityManager: ActivityManager,
) : SystemConstraintsSource {
    private val _dataSaver = MutableStateFlow(read())
    private val lock = Any()
    private var registered = false

    override val dataSaver: StateFlow<DataSaverState> = _dataSaver.asStateFlow()
    override val lowRamDevice: Boolean = activityManager.isLowRamDevice

    internal val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh()
        }
    }

    override fun start() = synchronized(lock) {
        if (registered) return@synchronized
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
        refresh()
    }

    override fun stop() = synchronized(lock) {
        if (!registered) return@synchronized
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    /** Re-reads the status; also useful when the app returns to the foreground. */
    fun refresh() {
        val state = read()
        if (_dataSaver.value != state) SafeLogger.i(TAG) { "data saver: $state" }
        _dataSaver.value = state
    }

    private fun read(): DataSaverState = when (connectivityManager.restrictBackgroundStatus) {
        ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> DataSaverState.ENABLED
        ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> DataSaverState.WHITELISTED
        else -> DataSaverState.DISABLED
    }

    private companion object {
        const val TAG = "DeviceConstraints"
    }
}
