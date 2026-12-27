package app.junivpn.core

import android.content.Context

data class VpnSettings(
    val connectivityUrl: String = DEFAULT_CONNECTIVITY_URL,
    val dnsOverride: String = "",
    val diagnosticsEnabled: Boolean = false,
    val ipv6Enabled: Boolean = false
) {
    companion object {
        const val DEFAULT_CONNECTIVITY_URL = "https://google.com/"
    }
}

class VpnSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("juni_preferences", Context.MODE_PRIVATE)

    fun read() = VpnSettings(
        connectivityUrl = prefs.getString(KEY_URL, VpnSettings.DEFAULT_CONNECTIVITY_URL)
            ?.takeIf(String::isNotBlank)
            ?.let { if (it == "https://ya.ru/") VpnSettings.DEFAULT_CONNECTIVITY_URL else it }
            ?: VpnSettings.DEFAULT_CONNECTIVITY_URL,
        dnsOverride = prefs.getString(KEY_DNS, "").orEmpty(),
        diagnosticsEnabled = prefs.getBoolean(KEY_LOGS, false),
        ipv6Enabled = prefs.getBoolean(KEY_IPV6, false)
    )

    fun write(settings: VpnSettings) {
        prefs.edit()
            .putString(KEY_URL, settings.connectivityUrl)
            .putString(KEY_DNS, settings.dnsOverride)
            .putBoolean(KEY_LOGS, settings.diagnosticsEnabled)
            .putBoolean(KEY_IPV6, settings.ipv6Enabled)
            .apply()
    }

    private companion object {
        const val KEY_URL = "connectivity_url"
        const val KEY_DNS = "dns_override"
        const val KEY_LOGS = "diagnostic_logs_enabled"
        const val KEY_IPV6 = "ipv6_enabled"
    }
}
