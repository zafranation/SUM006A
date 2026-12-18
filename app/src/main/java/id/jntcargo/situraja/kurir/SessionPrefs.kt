package id.jntcargo.situraja.kurir

import android.content.Context

object SessionPrefs {
    private const val PREF_NAME = "jnt_kurir_v2_prefs"
    private const val KEY_COURIER_NAME = "courier_name"
    private const val KEY_USERNAME = "username"
    private const val KEY_ROLE = "role"
    private const val KEY_OUTLET_CODE = "outlet_code"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_LAST_ALERT_HASH = "last_alert_hash"
    private const val KEY_LAST_ALERT_TS = "last_alert_ts"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun saveSession(ctx: Context, courierName: String, username: String, role: String, outletCode: String, baseUrl: String) {
        prefs(ctx).edit()
            .putString(KEY_COURIER_NAME, courierName.trim())
            .putString(KEY_USERNAME, username.trim())
            .putString(KEY_ROLE, role.trim().lowercase())
            .putString(KEY_OUTLET_CODE, outletCode.ifBlank { BuildConfig.DEFAULT_OUTLET_CODE })
            .putString(KEY_BASE_URL, baseUrl.trimEnd('/').ifBlank { BuildConfig.DEFAULT_VPS_URL })
            .apply()
    }

    fun clearSession(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_COURIER_NAME)
            .remove(KEY_USERNAME)
            .remove(KEY_ROLE)
            .apply()
    }

    fun getCourierName(ctx: Context): String = prefs(ctx).getString(KEY_COURIER_NAME, "") ?: ""
    fun getRole(ctx: Context): String = prefs(ctx).getString(KEY_ROLE, "") ?: ""
    fun getOutletCode(ctx: Context): String = prefs(ctx).getString(KEY_OUTLET_CODE, BuildConfig.DEFAULT_OUTLET_CODE) ?: BuildConfig.DEFAULT_OUTLET_CODE
    fun getBaseUrl(ctx: Context): String = (prefs(ctx).getString(KEY_BASE_URL, BuildConfig.DEFAULT_VPS_URL) ?: BuildConfig.DEFAULT_VPS_URL).trimEnd('/')

    fun isCourierActive(ctx: Context): Boolean {
        val name = getCourierName(ctx)
        val role = getRole(ctx)
        return name.isNotBlank() && role == "kurir"
    }

    fun getLastAlertHash(ctx: Context): String = prefs(ctx).getString(KEY_LAST_ALERT_HASH, "") ?: ""
    fun getLastAlertTs(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_ALERT_TS, 0L)

    fun saveLastAlert(ctx: Context, hash: String, ts: Long) {
        prefs(ctx).edit()
            .putString(KEY_LAST_ALERT_HASH, hash)
            .putLong(KEY_LAST_ALERT_TS, ts)
            .apply()
    }
}
