package id.jntcargo.situraja.kurir

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootAndRestartReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_RESTART_GPS = "id.jntcargo.situraja.kurir.RESTART_GPS_SERVICE"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_RESTART_GPS
        ) {
            if (SessionPrefs.isCourierActive(context)) {
                ReminderWatchdogWorker.schedulePeriodic(context)
                GpsTrackingService.startService(context)
            }
        }
    }
}
