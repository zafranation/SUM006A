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
import java.util.concurrent.TimeUnit

class ReminderWatchdogWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    companion object {
        private const val WORK_NAME = "jnt_kurir_watchdog_reminder_v3"

        fun schedulePeriodic(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            // Interval 30 menit (sangat hemat baterai; saat jam kerja reminder juga ditarik bareng sinkronisasi)
            val req = PeriodicWorkRequestBuilder<ReminderWatchdogWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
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

        // 1. Kelola jam operasional otomatis (06:55 - 22:05 WIB): nyala pagi, mati total malam hari!
        if (GpsTrackingService.isWithinOperationalHoursWib()) {
            if (!GpsTrackingService.isRunning) {
                try {
                    GpsTrackingService.startService(ctx)
                } catch (_: Exception) {}
            }
        } else {
            if (GpsTrackingService.isRunning) {
                try {
                    GpsTrackingService.stopService(ctx)
                } catch (_: Exception) {}
            }
            return Result.success()
        }

        // 2. Tarik Pengingat Paket & Setoran JFS
        val baseUrl = SessionPrefs.getBaseUrl(ctx)
        val outletCode = SessionPrefs.getOutletCode(ctx)
        val courierName = SessionPrefs.getCourierName(ctx)
        val encName = URLEncoder.encode(courierName, "UTF-8")
        val endpoint = "$baseUrl/api/apk/courier-reminder?courierName=$encName&outlet_code=$outletCode"

        return try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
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
