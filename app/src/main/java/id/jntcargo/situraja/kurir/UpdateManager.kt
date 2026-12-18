package id.jntcargo.situraja.kurir

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object UpdateManager {
    private val executor = Executors.newSingleThreadExecutor()
    private var lastCheckMs: Long = 0L

    fun checkForUpdate(activity: Activity, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastCheckMs) < 60_000L) return
        lastCheckMs = now

        val baseUrl = SessionPrefs.getBaseUrl(activity)
        val outletCode = SessionPrefs.getOutletCode(activity)
        val manifestUrl = "$baseUrl/api/apk/latest?outlet_code=$outletCode"

        executor.execute {
            try {
                val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                if (conn.responseCode !in 200..299) return@execute
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                if (!json.optBoolean("hasRelease", false)) return@execute

                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "1.0.0")
                val mandatory = json.optBoolean("mandatory", false)
                val changelog = json.optString("changelog", "Pembaruan fitur, performa & notifikasi operasional kurir.")
                val downloadUrl = json.optString("downloadUrl", "")
                val sizeMb = json.optDouble("fileSizeMb", 0.0)

                if (remoteCode > BuildConfig.VERSION_CODE && downloadUrl.isNotBlank()) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            showUpdateDialog(activity, remoteName, remoteCode, sizeMb, changelog, downloadUrl, mandatory)
                        }
                    }
                }
            } catch (_: Exception) {
                // Silent fail saat offline agar aplikasi tetap bisa dibuka
            }
        }
    }

    private fun showUpdateDialog(
        activity: Activity,
        verName: String,
        verCode: Int,
        sizeMb: Double,
        changelog: String,
        downloadUrl: String,
        mandatory: Boolean
    ) {
        val msg = buildString {
            append("Versi terbaru aplikasi Kurir telah tersedia!\n\n")
            append("• Versi Saat Ini: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})\n")
            append("• Versi Terbaru: v$verName (Build $verCode • ${String.format("%.2f", sizeMb)} MB)\n\n")
            if (changelog.isNotBlank()) {
                append("Pembaruan:\n$changelog\n\n")
            }
            if (mandatory) {
                append("⚠️ Pembaruan ini WAJIB dipasang agar aplikasi & notifikasi pengantaran berjalan optimal.")
            }
        }

        val builder = AlertDialog.Builder(activity)
            .setTitle("📲 Pembaruan Aplikasi Tersedia")
            .setMessage(msg)
            .setCancelable(!mandatory)
            .setPositiveButton("⬇️ Update Sekarang") { _, _ ->
                downloadAndInstallApk(activity, downloadUrl, verName)
            }

        if (!mandatory) {
            builder.setNegativeButton("Nanti Saja", null)
        }
        builder.show()
    }

    @Suppress("DEPRECATION")
    private fun downloadAndInstallApk(activity: Activity, downloadUrl: String, verName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(activity, "Aktifkan izin 'Install Aplikasi Tidak Dikenal' lalu coba lagi.", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
            activity.startActivity(intent)
            return
        }

        val progress = ProgressDialog(activity).apply {
            setTitle("Mengunduh Pembaruan v$verName")
            setMessage("Mohon tunggu, sedang mengunduh file APK...")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setCancelable(false)
            show()
        }

        executor.execute {
            try {
                val outFile = File(activity.cacheDir, "jnt_kurir_update_$verName.apk")
                if (outFile.exists()) outFile.delete()

                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }
                val totalBytes = conn.contentLengthLong.coerceAtLeast(1L)
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read: Int
                        while (input.read(buf).also { read = it } != -1) {
                            output.write(buf, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            activity.runOnUiThread { progress.progress = pct }
                        }
                    }
                }
                conn.disconnect()

                activity.runOnUiThread {
                    progress.dismiss()
                    launchApkInstaller(activity, outFile)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    progress.dismiss()
                    Toast.makeText(activity, "Gagal mengunduh update: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchApkInstaller(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(intent)
    }
}
