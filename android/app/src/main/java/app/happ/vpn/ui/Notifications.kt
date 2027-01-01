package app.happ.vpn.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.happ.vpn.MainActivity
import app.happ.vpn.R
import app.happ.vpn.service.BoxService

/**
 * Foreground-service notification. Flat, monochrome, no accent colour: the small icon is a
 * plain white glyph on a transparent background and the notification uses the default template.
 */
object Notifications {

    const val ID = 0x4841
    private const val CHANNEL_ID = "happ.vpn"
    private const val CHANNEL_TRAFFIC = "happ.vpn.traffic"

    private var lastText: String = ""

    fun ensureChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.channel_vpn),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                }
            )
        }
    }

    fun build(context: Context, text: String): Notification {
        lastText = text
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, BoxService::class.java).setAction(BoxService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setColorized(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .addAction(0, context.getString(R.string.action_disconnect), stopIntent)
            .build()
    }

    fun updateTraffic(context: Context, traffic: BoxService.Traffic) {
        val up = formatSpeed(traffic.uplink)
        val down = formatSpeed(traffic.downlink)
        val text = "${up} \u2191   ${down} \u2193"
        if (text == lastText) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(ID, build(context, text))
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        val value = bytesPerSecond.toDouble()
        return when {
            value >= 1_048_576 -> String.format("%.1f MB/s", value / 1_048_576)
            value >= 1_024 -> String.format("%.0f KB/s", value / 1_024)
            else -> String.format("%d B/s", bytesPerSecond)
        }
    }

    fun formatTotal(bytes: Long): String {
        val value = bytes.toDouble()
        return when {
            value >= 1_073_741_824 -> String.format("%.2f GB", value / 1_073_741_824)
            value >= 1_048_576 -> String.format("%.1f MB", value / 1_048_576)
            value >= 1_024 -> String.format("%.0f KB", value / 1_024)
            else -> String.format("%d B", bytes)
        }
    }
}
