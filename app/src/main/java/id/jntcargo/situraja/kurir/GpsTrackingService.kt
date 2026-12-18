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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.Executors

class GpsTrackingService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var activeCancelToken: CancellationTokenSource? = null

    private var lastSentMs: Long = 0L
    private var lastLat: Double = Double.NaN
    private var lastLng: Double = Double.NaN
    private var stationaryStreak: Int = 0
    private var lowAccStreak: Int = 0

    private val ecoCycleRunnable = object : Runnable {
        override fun run() {
            if (!isRunning || !SessionPrefs.isCourierActive(this@GpsTrackingService)) return

            // Tidur total di luar jam operasional (22:05 - 06:55 WIB) -> 0% kuras baterai malam hari!
            if (!isWithinOperationalHoursWib()) {
                stopSelf()
                return
            }

            triggerAdaptiveEcoSync()
            val nextDelayMs = computeNextAdaptiveDelayMs()
            mainHandler.postDelayed(this, nextDelayMs)
        }
    }

    companion object {
        // Adaptive Eco Intervals (Hemat Baterai hingga ~80% vs polling kontinu)
        private const val INTERVAL_MOVING_MS = 90_000L        // Bergerak: 1,5 menit
        private const val INTERVAL_IDLE_SHORT_MS = 180_000L   // Diam singkat / dalam gedung: 3 menit
        private const val INTERVAL_IDLE_DEEP_MS = 300_000L    // Parkir lama / baterai <=20%: 5 menit
        private const val INTERVAL_CRITICAL_BAT_MS = 600_000L // Baterai kritis <=12%: 10 menit
        private const val FIX_TIMEOUT_HIGH_MS = 5_000L
        private const val FIX_TIMEOUT_BALANCED_MS = 4_000L

        @Volatile
        var isRunning: Boolean = false

        fun isWithinOperationalHoursWib(): Boolean {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"))
            val hm = cal.get(Calendar.HOUR_OF_DAY) * 100 + cal.get(Calendar.MINUTE)
            return hm in 655..2205
        }

        fun startService(ctx: Context) {
            if (!SessionPrefs.isCourierActive(ctx)) return
            if (!isWithinOperationalHoursWib()) return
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!SessionPrefs.isCourierActive(this) || !isWithinOperationalHoursWib()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildForegroundNotification("Sinkronisasi data paket & setoran JFS aktif • ${SessionPrefs.getCourierName(this)}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ReminderNotifier.NOTIF_ID_SYNC,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(ReminderNotifier.NOTIF_ID_SYNC, notif)
        }

        mainHandler.removeCallbacks(ecoCycleRunnable)
        mainHandler.postDelayed(ecoCycleRunnable, 4_000L)
        return START_STICKY
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 101, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, ReminderNotifier.CHANNEL_SYNC_JFS)
            .setSmallIcon(R.drawable.ic_stat_jnt)
            .setContentTitle("J&T Cargo — Sinkron Data dengan JFS")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun isNetworkAvailable(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun computeNextAdaptiveDelayMs(): Long {
        val (batPct, isCharging) = getBatteryState()
        if (!isCharging && batPct <= 12) return INTERVAL_CRITICAL_BAT_MS
        if (!isCharging && batPct <= 20) return INTERVAL_IDLE_DEEP_MS
        if (stationaryStreak >= 3) return INTERVAL_IDLE_DEEP_MS
        if (stationaryStreak >= 1 || lowAccStreak >= 2) return INTERVAL_IDLE_SHORT_MS
        return INTERVAL_MOVING_MS
    }

    private fun triggerAdaptiveEcoSync() {
        val hasFine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return

        // Jika HP sedang tidak ada internet, tunda pengiriman agar tidak buang daya radio + HTTP timeout
        if (!isNetworkAvailable()) return

        val (batPct, isCharging) = getBatteryState()
        val useLowPower = (!isCharging && batPct <= 20) || stationaryStreak >= 2 || lowAccStreak >= 2

        val reqPriority = if (useLowPower) {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        } else {
            Priority.PRIORITY_HIGH_ACCURACY
        }
        val reqTimeout = if (useLowPower) FIX_TIMEOUT_BALANCED_MS else FIX_TIMEOUT_HIGH_MS

        try {
            activeCancelToken?.cancel()
            val cts = CancellationTokenSource()
            activeCancelToken = cts

            val req = CurrentLocationRequest.Builder()
                .setPriority(reqPriority)
                .setGranularity(Granularity.GRANULARITY_PERMISSION_LEVEL)
                .setDurationMillis(reqTimeout)
                .setMaxUpdateAgeMillis(30_000L)
                .build()

            fusedClient.getCurrentLocation(req, cts.token)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        handleNewLocation(loc, useLowPower)
                    } else {
                        lowAccStreak = (lowAccStreak + 1).coerceAtMost(5)
                    }
                }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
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

    private fun handleNewLocation(loc: Location, wasLowPower: Boolean) {
        val nowMs = System.currentTimeMillis()
        val acc = loc.accuracy
        val isMock = isLocationMocked(loc)

        // Deteksi apakah kurir sedang bergerak atau diam/parkir
        val movedMeters = if (!lastLat.isNaN() && !lastLng.isNaN()) {
            val res = FloatArray(1)
            Location.distanceBetween(lastLat, lastLng, loc.latitude, loc.longitude, res)
            res[0]
        } else {
            999f
        }

        if (movedMeters <= 35f && loc.speed < 1.2f) {
            stationaryStreak = (stationaryStreak + 1).coerceAtMost(10)
        } else {
            stationaryStreak = 0
            lastLat = loc.latitude
            lastLng = loc.longitude
        }

        if (acc > 35f) {
            lowAccStreak = (lowAccStreak + 1).coerceAtMost(5)
        } else {
            lowAccStreak = 0
        }

        // Pengaman jeda minimum kirim HTTP ke server
        val minSendInterval = if (stationaryStreak >= 2 || wasLowPower) 150_000L else 60_000L
        if ((nowMs - lastSentMs) < minSendInterval && !isMock) return
        lastSentMs = nowMs

        val (batteryPct, isCharging) = getBatteryState()
        val speedKmh = (loc.speed * 3.6f).coerceAtLeast(0f)
        val courierName = SessionPrefs.getCourierName(this)
        val outletCode = SessionPrefs.getOutletCode(this)
        val baseUrl = SessionPrefs.getBaseUrl(this)
        if (courierName.isBlank()) return

        val appStateTag = when {
            !isCharging && batteryPct <= 20 -> "eco_low_battery"
            stationaryStreak >= 2 -> "eco_stationary"
            else -> "eco_moving"
        }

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
            put("appState", appStateTag)
        }

        ioExecutor.execute {
            try {
                val url = URL("$baseUrl/api/gps/ping")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 10_000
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
        if (isWithinOperationalHoursWib()) {
            scheduleRestartAlarm()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacks(ecoCycleRunnable)
        try {
            activeCancelToken?.cancel()
        } catch (_: Exception) {}
        if (SessionPrefs.isCourierActive(this) && isWithinOperationalHoursWib()) {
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
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15_000L, pi)
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
