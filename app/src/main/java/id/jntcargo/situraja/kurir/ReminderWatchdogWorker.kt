package id.jntcargo.situraja.kurir

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class ReminderWatchdogWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    companion object {
        private const val WORK_NAME = "jnt_kurir_watchdog_reminder_v2"

        fun schedulePeriodic(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<ReminderWatchdogWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME)
        }
    }

    override fun doWork(): Result {
        val ctx = applicationContext
        if (!SessionPrefs.isCourierActive(ctx)) return Result.success()

        // 1. Pastikan GPS Service tetap menyala pada jam operasional (06:30 - 22:30 WIB)
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"))
        val hm = cal.get(Calendar.HOUR_OF_DAY) * 100 + cal.get(Calendar.MINUTE)
        if (hm in 630..2230 && !GpsTrackingService.isRunning) {
            try {
                GpsTrackingService.startService(ctx)
            } catch (_: Exception) {}
        }

        // 2. Tarik WA-Style Reminder (Paket Stuck Tanpa Status, Bermasalah, & Total Wajib Setor Admin)
        val baseUrl = SessionPrefs.getBaseUrl(ctx)
        val outletCode = SessionPrefs.getOutletCode(ctx)
        val courierName = SessionPrefs.getCourierName(ctx)
        val encName = URLEncoder.encode(courierName, "UTF-8")
        val endpoint = "$baseUrl/api/apk/courier-reminder?courierName=$encName&outlet_code=$outletCode"

        return try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                ReminderNotifier.showFromReminderJson(ctx, json, forceShow = false)
            }
            conn.disconnect()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
