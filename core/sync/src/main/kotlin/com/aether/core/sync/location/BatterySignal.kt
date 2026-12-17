package com.aether.core.sync.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** True while the battery is low (≤ 15 %, not charging) or Battery Saver is on: live location then halves its rate. */
fun batteryLowSignal(context: Context): Flow<Boolean> = callbackFlow {
    fun evaluate(): Boolean {
        val power = ContextCompat.getSystemService(context, PowerManager::class.java)
        if (power?.isPowerSaveMode == true) return true
        val battery = ContextCompat.getSystemService(context, BatteryManager::class.java) ?: return false
        val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return percent in 0..LOW_BATTERY_PERCENT && !battery.isCharging
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            trySend(evaluate())
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_BATTERY_LOW)
        addAction(Intent.ACTION_BATTERY_OKAY)
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(evaluate())
    awaitClose { context.unregisterReceiver(receiver) }
}.distinctUntilChanged()

private const val LOW_BATTERY_PERCENT = 15
