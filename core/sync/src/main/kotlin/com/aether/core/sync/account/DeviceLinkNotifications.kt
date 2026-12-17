package com.aether.core.sync.account

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aether.core.common.log.SafeLogger
import com.aether.core.crypto.device.DeviceLabel
import com.aether.core.crypto.device.DevicePlatformKind
import com.aether.core.sync.R

/** Posts a high-importance security notification when a device joins the account without being linked here. */
class DeviceLinkNotifications(private val context: Context) : NewDeviceAlerts {
    override fun deviceLinked(deviceId: Int, label: String?) {
        ensureChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            SafeLogger.i(TAG) { "notification permission missing; new-device alert not shown" }
            return
        }
        val text = label?.let { context.getString(R.string.device_linked_named, it) } ?: context.getString(R.string.device_linked_unnamed)
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_device_linked)
            .setContentTitle(context.getString(R.string.device_linked_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .apply {
                launch?.let { setContentIntent(PendingIntent.getActivity(context, deviceId, it, PendingIntent.FLAG_IMMUTABLE)) }
            }
            .build()
        NotificationManagerCompat.from(context).notify(TAG, deviceId, notification)
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val name = context.getString(R.string.device_linked_channel)
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_HIGH)
        channel.description = context.getString(R.string.device_linked_channel_description)
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "aether.device_linked"
        private const val TAG = "DeviceLinked"

        /** This device's label as other devices of the account will see it. */
        fun selfLabel(): DeviceLabel {
            val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
            val model = Build.MODEL.orEmpty()
            val name = if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim()
            return DeviceLabel(name.ifBlank { "Android" }, DevicePlatformKind.Android)
        }
    }
}
