========================================================================
J&T CARGO SITURAJA (SUM006A) — ANDROID KURIR APK V2.0 (GITHUB ACTIONS READY)
========================================================================
FITUR UTAMA APK V2.0:
1. Auto-Update OTA Otomatis:
   - Setiap kali APK dibuka, otomatis mengecek http://139.190.108.37/api/apk/latest
   - Jika Owner mengunggah APK dengan versionCode lebih tinggi di WebApp VPS,
     muncul dialog pembaruan otomatis + progress bar download + langsung install!
2. GPS Satelit Presisi Tinggi (FusedLocationProviderClient PRIORITY_HIGH_ACCURACY):
   - Filter ketat akurasi <= 25 meter di HP & VPS, kunci titik parkir anti-drift,
     deteksi Fake GPS otomatis, kirim baterai & status aplikasi ke Owner.
3. Tetap Aktif di Latar Belakang & Setelah Restart HP:
   - Foreground Service (START_STICKY + foregroundServiceType="location")
   - Auto-Restart via AlarmManager saat aplikasi di-swipe dari Recent Apps
   - Auto-Start saat HP menyala ulang (BOOT_COMPLETED) & setelah update APK
   - WorkManager Watchdog setiap 15 menit + permintaan Bebas Optimasi Baterai
4. Notifikasi Mirip WA Reminder (High-Priority + Suara & Getar + Expandable):
   - 🚨 Paket Stuck / Tanpa Status (jumlah + daftar resi)
   - ⚠️ Paket Bermasalah (jumlah + daftar resi + alasan)
   - 💰 Total Uang Wajib Setor ke Admin & Sisa Belum Setor + batas jam 22:00 WIB

CARA BUILD FILE .APK OTOMATIS LEWAT GITHUB ACTIONS (TANPA ANDROID STUDIO):
1. Ekstrak seluruh isi folder ini lalu upload/push ke repository GitHub Anda
   (misalnya repo `jnt-situraja-apk` di akun GitHub Anda).
2. Buka tab "Actions" di GitHub -> workflow "Build J&T Situraja Kurir APK (V2.0)"
   akan otomatis berjalan (~2-3 menit).
3. Klik hasil build hijau -> unduh Artifact "JNT_Situraja_Kurir_APK_v2.0.0"
   -> ambil file `JNT_Situraja_Kurir_v2.0.0_RELEASE.apk`.
4. Buka WebApp VPS (http://139.190.108.37) -> login Owner -> menu
   "⚙️ Sistem & Setting -> 📲 Aplikasi APK Kurir & OTA" -> Upload file .apk
   dengan Version Code = 2, Version Name = 2.0.0 -> Klik Upload & Publikasikan!
5. Bagikan link http://139.190.108.37/download-apk atau QR Code ke kurir.

CARA MERILIS UPDATE APK BERIKUTNYA DI MASA DEPAN:
1. Ubah `versionCode = 3` dan `versionName = "2.1.0"` di `app/build.gradle.kts`.
2. Push ke GitHub -> unduh APK hasil build -> upload di menu VPS dengan
   Version Code = 3, Version Name = 2.1.0 -> seluruh HP kurir otomatis minta update!
========================================================================
