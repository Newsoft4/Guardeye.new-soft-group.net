package com.newsoftplc.guardfraud247.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.newsoftplc.guardfraud247.R
import com.newsoftplc.guardfraud247.data.AlertLog
import com.newsoftplc.guardfraud247.data.AlertRecord
import com.newsoftplc.guardfraud247.data.AlertType
import com.newsoftplc.guardfraud247.ui.MainActivity
import com.newsoftplc.guardfraud247.ui.ScamWarningActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Instant owner alerts (spec 3.4): a high-priority notification plus an entry in the 90-day log. */
object Alerts {
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_STATUS = "status"
    const val EXTRA_ALERT_ID = "alert_id"

    /** Bumped on every new alert so open screens can reload the log. */
    val changes = MutableStateFlow(0)

    fun createChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_alerts_desc)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_status_desc)
                setShowBadge(false)
            }
        )
    }

    /** True while a phone call or an internet call is in progress. Reads no call log, number or audio. */
    fun inCall(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /**
     * Logs the alert and notifies the owner.
     * With [scamWarning] the full-screen call-time warning is shown as well (spec 3.8).
     */
    fun raise(
        context: Context,
        type: AlertType,
        title: String,
        body: String,
        pkg: String? = null,
        details: Map<String, String> = emptyMap(),
        scamWarning: Boolean = false,
        silent: Boolean = false,
    ): AlertRecord {
        val rec = AlertLog.add(type, title, body, pkg, details)
        changes.value = changes.value + 1
        if (silent) return rec

        val open = PendingIntent.getActivity(
            context, rec.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ALERT_ID, rec.id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(context.getColor(R.color.guardfraud247_alert))
            .setAutoCancel(true)
            .setContentIntent(open)

        if (scamWarning) {
            val warn = Intent(context, ScamWarningActivity::class.java)
                .putExtra(ScamWarningActivity.EXTRA_TITLE, title)
                .putExtra(ScamWarningActivity.EXTRA_BODY, body)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.setFullScreenIntent(
                PendingIntent.getActivity(
                    context, rec.id.hashCode() + 1, warn,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
                true,
            )
            // Works when Guard Eye is on screen; in the background Android uses the full-screen intent above.
            runCatching { context.startActivity(warn) }
        }
        notify(context, rec.id.hashCode(), b.build())
        return rec
    }

    fun statusNotification(context: Context, title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(context.getColor(R.color.guardfraud247_blue))
            .setContentIntent(open)
            .build()
    }

    fun notify(context: Context, id: Int, n: Notification) {
        // Without the notification permission Android drops the notification; the alert is still in the log.
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            // Permission not granted.
        }
    }
}
