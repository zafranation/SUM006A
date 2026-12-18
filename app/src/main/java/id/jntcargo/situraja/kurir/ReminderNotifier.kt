package id.jntcargo.situraja.kurir

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

object ReminderNotifier {
    private const val OLD_CHANNEL_ID = "jnt_gps_foreground_v2"
    const val CHANNEL_SYNC_JFS = "jnt_jfs_sync_v3"
    const val CHANNEL_REMINDER_WA = "jnt_wa_style_reminder_v2"
    const val NOTIF_ID_SYNC = 1001
    const val NOTIF_ID_REMINDER = 2002

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Hapus channel lama agar nama channel lama tidak tersisa di Pengaturan HP
        try {
            nm.deleteNotificationChannel(OLD_CHANNEL_ID)
        } catch (_: Exception) {}

        val syncCh = NotificationChannel(
            CHANNEL_SYNC_JFS,
            "Sinkronisasi Data JFS",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Menjaga sinkronisasi data paket, setoran & pengingat JFS tetap aktif."
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(syncCh)

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val remCh = NotificationChannel(
            CHANNEL_REMINDER_WA,
            "Pengingat Paket & Setoran JFS",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Pengingat paket belum TTD, paket bermasalah & total wajib setor ke Admin."
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 260L, 140L, 260L)
            setSound(soundUri, audioAttr)
            setShowBadge(true)
        }
        nm.createNotificationChannel(remCh)
    }

    fun showFromReminderJson(ctx: Context, reminderObj: JSONObject?, forceShow: Boolean = false) {
        if (reminderObj == null) return
        if (!reminderObj.optBoolean("success", false)) return
        val hasAlert = reminderObj.optBoolean("hasAlert", false)
        if (!hasAlert) return

        val alertHash = reminderObj.optString("alertHash", "")
        val alertLevel = reminderObj.optString("alertLevel", "INFO")
        val title = reminderObj.optString("title", "Pengingat Paket & Setoran JFS")
        val shortText = reminderObj.optString("shortText", "")
        val bigText = reminderObj.optString("bigText", shortText)

        // Anti-spam pintar:
        // - Jika data resi/nominal berubah (alertHash berbeda) -> langsung bunyi!
        // - Jika sama -> ingatkan berkala (20 mnt saat >= 20:00 WIB, 45 mnt saat >= 17:00 WIB, 90 mnt siang hari)
        val nowMs = System.currentTimeMillis()
        val lastHash = SessionPrefs.getLastAlertHash(ctx)
        val lastTs = SessionPrefs.getLastAlertTs(ctx)
        val calWib = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"))
        val hourWib = calWib.get(Calendar.HOUR_OF_DAY)
        val cooldownMs = when {
            hourWib >= 20 -> 20L * 60L * 1000L
            hourWib >= 17 -> 45L * 60L * 1000L
            alertLevel == "URGENT" -> 60L * 60L * 1000L
            else -> 90L * 60L * 1000L
        }

        if (!forceShow && alertHash.isNotBlank() && alertHash == lastHash && (nowMs - lastTs) < cooldownMs) {
            return
        }
        SessionPrefs.saveLastAlert(ctx, alertHash, nowMs)

        ensureChannels(ctx)
        val tapIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(ctx, 202, tapIntent, piFlags)

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notif = NotificationCompat.Builder(ctx, CHANNEL_REMINDER_WA)
            .setSmallIcon(R.drawable.ic_stat_jnt)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText).setBigContentTitle(title))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0L, 260L, 140L, 260L))
            .setContentIntent(pendingIntent)
            .build()

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_REMINDER, notif)
    }
}
