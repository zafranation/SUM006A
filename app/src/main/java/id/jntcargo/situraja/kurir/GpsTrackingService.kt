package id.jntcargo.situraja.kurir

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class GpsTrackingService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var lastSentMs: Long = 0L
    private var lastAccuracyText: String = "Sinkronisasi aktif"

    companion object {
        @Volatile
        var isRunning: Boolean = false

        fun startService(ctx: Context) {
            if (!SessionPrefs.isCourierActive(ctx)) return
            val intent = Intent(ctx, GpsTrackingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stopService(ctx: Context) {
            ctx.stopService(Intent(ctx, GpsTrackingService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ReminderNotifier.ensureChannels(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                handleNewLocation(loc)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!SessionPrefs.isCourierActive(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildForegroundNotification("Layanan operasional & pengingat aktif • ${SessionPrefs.getCourierName(this)}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ReminderNotifier.NOTIF_ID_GPS,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(ReminderNotifier.NOTIF_ID_GPS, notif)
        }

        startHighAccuracyLocationUpdates()
        return START_STICKY
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 101, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, ReminderNotifier.CHANNEL_GPS_FOREGROUND)
            .setSmallIcon(R.drawable.ic_stat_jnt)
            .setContentTitle("J&T Cargo Kurir — Sinkronisasi Aktif")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun startHighAccuracyLocationUpdates() {
        val hasFine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return

        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 25_000L)
            .setMinUpdateIntervalMillis(15_000L)
            .setMaxUpdateDelayMillis(30_000L)
            .setWaitForAccurateLocation(true)
            .build()

        try {
            fusedClient.removeLocationUpdates(locationCallback)
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
        }
    }

    @Suppress("DEPRECATION")
    private fun isLocationMocked(loc: Location): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            loc.isMock
        } else {
            loc.isFromMockProvider
        }
    }

    private fun getBatteryState(): Pair<Int, Boolean> {
        val bm = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: 100
        val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100) / scale) else 100
        val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Pair(pct.coerceIn(0, 100), charging)
    }

    private fun handleNewLocation(loc: Location) {
        val nowMs = System.currentTimeMillis()
        val acc = loc.accuracy
        val isMock = isLocationMocked(loc)

        // Filter ketat di sisi HP:
        // - Jika akurasi <= 25m -> kirim setiap >= 20 detik
        // - Jika akurasi > 25m (mis. di dalam gedung) -> kirim heartbeat hanya setiap 3 menit agar Owner tahu HP tetap hidup
        val minInterval = if (acc <= 25f || isMock) 20_000L else 180_000L
        if ((nowMs - lastSentMs) < minInterval) return
        lastSentMs = nowMs

        val (batteryPct, isCharging) = getBatteryState()
        val speedKmh = (loc.speed * 3.6f).coerceAtLeast(0f)
        val courierName = SessionPrefs.getCourierName(this)
        val outletCode = SessionPrefs.getOutletCode(this)
        val baseUrl = SessionPrefs.getBaseUrl(this)
        if (courierName.isBlank()) return

        lastAccuracyText = "Akurasi ±${acc.toInt()}m • Baterai $batteryPct%"

        val payload = JSONObject().apply {
            put("action", "PING_GPS")
            put("outlet_code", outletCode)
            put("courierName", courierName)
            put("lat", loc.latitude)
            put("lng", loc.longitude)
            put("accuracy", acc.toDouble())
            put("speed", speedKmh.toDouble())
            put("bearing", loc.bearing.toDouble())
            put("battery", batteryPct)
            put("isCharging", isCharging)
            put("provider", loc.provider ?: "fused")
            put("isMock", isMock)
            put("appVersion", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            put("appState", "background_service")
        }

        ioExecutor.execute {
            try {
                val url = URL("$baseUrl/api/gps/ping")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    doOutput = true
                    connectTimeout = 12_000
                    readTimeout = 12_000
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
                if (conn.responseCode in 200..299) {
                    val respText = conn.inputStream.bufferedReader().use { it.readText() }
                    val respJson = JSONObject(respText)
                    val remObj = respJson.optJSONObject("reminder")
                    ReminderNotifier.showFromReminderJson(this, remObj, forceShow = false)
                }
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Saat kurir meng-swipe aplikasi dari Recent Apps -> jadwalkan restart otomatis dalam 5 detik!
        scheduleRestartAlarm()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        try {
            fusedClient.removeLocationUpdates(locationCallback)
        } catch (_: Exception) {}
        if (SessionPrefs.isCourierActive(this)) {
            scheduleRestartAlarm()
        }
        super.onDestroy()
    }

    private fun scheduleRestartAlarm() {
        if (!SessionPrefs.isCourierActive(this)) return
        try {
            val intent = Intent(this, BootAndRestartReceiver::class.java).apply {
                action = BootAndRestartReceiver.ACTION_RESTART_GPS
            }
            val pi = PendingIntent.getBroadcast(
                this,
                303,
                intent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 5_000L, pi)
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
