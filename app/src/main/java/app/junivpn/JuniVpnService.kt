package app.junivpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import java.io.File
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import app.junivpn.core.VpnEngine
import org.json.JSONObject

/** Owns the Android TUN descriptor and the matching libXray instance. */
class JuniVpnService : VpnService() {
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var engine: VpnEngine? = null
    @Volatile private var cancelRequested = false
    @Volatile private var workerActive = false
    @Volatile private var serverAddress: String = "Сервер не определён"
    @Volatile private var trafficInterface: String? = null
    @Volatile private var lastRx = 0L
    @Volatile private var lastTx = 0L
    @Volatile private var lastTrafficAt = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val connectivityManager by lazy { getSystemService(android.net.ConnectivityManager::class.java) }
    @Volatile private var networkCallbackRegistered = false
    private val networkDiagnosticsCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) { logNetworkDetails("available", network) }
        override fun onLost(network: android.net.Network) {
            DiagnosticLog.append(this@JuniVpnService, "ANDROID_NETWORK", "event=lost; network=$network")
        }
        override fun onCapabilitiesChanged(network: android.net.Network, capabilities: android.net.NetworkCapabilities) {
            logNetworkDetails("capabilities_changed", network, capabilities)
        }
        override fun onLinkPropertiesChanged(network: android.net.Network, properties: android.net.LinkProperties) {
            DiagnosticLog.append(this@JuniVpnService, "ANDROID_NETWORK",
                "event=link_properties_changed; network=$network; interface=${properties.interfaceName}; dnsServers=${properties.dnsServers.joinToString(",")}; " +
                    "privateDnsActive=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) properties.isPrivateDnsActive else "unsupported"}")
        }
    }
    private val trafficUpdater = object : Runnable {
        override fun run() {
            if (engine == null || tun == null || cancelRequested) return
            updateTrafficNotification()
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> requestStop()
            ACTION_START -> {
                if (workerActive || engine != null) {
                    publishState(STATE_CONNECTING, "Подключение уже выполняется")
                    return START_NOT_STICKY
                }
                serverAddress = intent.getStringExtra(EXTRA_SERVER).orEmpty().ifBlank { "Сервер не определён" }
                val json = intent.getStringExtra(EXTRA_CONFIG)
                if (json.isNullOrBlank()) {
                    publishState(STATE_ERROR, "Конфигурация пуста")
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                cancelRequested = false
                workerActive = true
                startInForeground("Подготовка соединения")
                Thread({ connectWithRetries(json, startId) }, "JuniVpnConnect").start()
            }
        }
        return START_NOT_STICKY
    }

    private fun connectWithRetries(rawConfig: String, startId: Int) {
        DiagnosticLog.clear(this)
        DiagnosticLog.append(this, "CONNECT", "Начата проверка конфигурации")
        val config = try {
            XrayConfigValidator.validate(rawConfig)
        } catch (error: Throwable) {
            DiagnosticLog.append(this, "CONFIG", "Ошибка проверки конфигурации", error)
            finishWithError("Не удалось проверить конфигурацию")
            stopSelf(startId)
            return
        }

        for (attempt in 1..MAX_ATTEMPTS) {
            if (cancelRequested) {
                finishStopped(startId)
                return
            }
            val attemptMessage = "Проверка сервера · попытка $attempt из $MAX_ATTEMPTS"
            publishState(STATE_CONNECTING, attemptMessage)
            publishStatus(attemptMessage)
            val connectivityUrl = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                .getString(KEY_CONNECTIVITY_URL, DEFAULT_CONNECTIVITY_URL)
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_CONNECTIVITY_URL
            DiagnosticLog.append(this, "PING", "Попытка $attempt/$MAX_ATTEMPTS; timeout=${ATTEMPT_TIMEOUT_SECONDS}s; URL=$connectivityUrl")

            try {
                // pingBatch uses a bounded HTTP probe through the selected Xray outbound.
                // It runs in an isolated instance before the system-wide TUN is established.
                val pingStarted = System.currentTimeMillis()
                DiagnosticLog.append(this, "PING", "Вызов libXray pingBatch")
                val pingResult = LibXrayClient(this).probe(config, ATTEMPT_TIMEOUT_SECONDS, connectivityUrl)
                DiagnosticLog.append(this, "PING", "Успех за ${System.currentTimeMillis() - pingStarted} ms; success=${pingResult.optBoolean("success", false)}")

                if (cancelRequested) {
                    finishStopped(startId)
                    return
                }

                DiagnosticLog.append(this, "TUN", "Проверка пройдена; подготовка Android TUN")
                registerNetworkDiagnostics()
                logActiveNetworkSnapshot("before_tun")
                publishState(STATE_CONNECTING, "Сервер доступен. Запуск туннеля…")
                publishStatus("Сервер доступен. Запуск туннеля")

                val settings = app.junivpn.core.VpnSettingsStore(this).read()
                val ipv6Enabled = settings.ipv6Enabled
                val dnsAddress = settings.dnsOverride.trim().ifBlank { DNS_IPV4 }
                if (!ipv6Enabled && dnsAddress.contains(":")) {
                    error("IPv6 отключён, но в настройках DNS указан IPv6-адрес. Укажи IPv4 DNS или включи IPv6.")
                }
                val builder = Builder()
                    .setSession("Juni VPN")
                    .setMtu(1500)
                    .addAddress("10.77.0.1", 32)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer(dnsAddress)
                if (ipv6Enabled) {
                    builder.addAddress("fd77:4a75:6e69::1", 128)
                        .addRoute("::", 0)
                }

                val splitPreferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                val splitMode = splitPreferences.getString(KEY_SPLIT_MODE, SPLIT_OFF) ?: SPLIT_OFF
                val selectedPackages = splitPreferences.getStringSet(KEY_SPLIT_PACKAGES, emptySet()) ?: emptySet()
                val validSelectedPackages = selectedPackages.filter { selectedPackage ->
                    if (selectedPackage == packageName) return@filter false
                    val appInfo = runCatching {
                        packageManager.getApplicationInfo(selectedPackage, 0)
                    }.getOrNull() ?: return@filter false
                    (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0
                }
                val ignoredPackages = selectedPackages.size - validSelectedPackages.size
                if (ignoredPackages > 0) {
                    splitPreferences.edit()
                        .putStringSet(KEY_SPLIT_PACKAGES, validSelectedPackages.toSet())
                        .apply()
                    DiagnosticLog.append(this, "SPLIT_POLICY",
                        "Removed $ignoredPackages stale, system or self package entries from selection")
                }
                when (splitMode) {
                    SPLIT_BYPASS_SELECTED -> {
                        validSelectedPackages.forEach { builder.addDisallowedApplication(it) }
                        DiagnosticLog.append(this, "SPLIT_POLICY",
                            "mode=bypass_selected; selectedPackages=${validSelectedPackages.size}; allOtherApps=VPN")
                    }
                    SPLIT_VPN_SELECTED -> {
                        check(validSelectedPackages.isNotEmpty()) {
                            "Для режима «Только выбранные приложения через VPN» выбери хотя бы одно установленное приложение."
                        }
                        validSelectedPackages.forEach { builder.addAllowedApplication(it) }
                        DiagnosticLog.append(this, "SPLIT_POLICY",
                            "mode=vpn_selected; selectedPackages=${validSelectedPackages.size}; allOtherApps=direct")
                    }
                    else -> DiagnosticLog.append(this, "SPLIT_POLICY", "mode=off; allApps=VPN")
                }

                DiagnosticLog.append(this, "DNS", "DNS для Android TUN: $dnsAddress")
                DiagnosticLog.append(this, "IPV6_POLICY",
                    "IPv6 enabled=$ipv6Enabled; IPv4 default route=0.0.0.0/0; IPv6 default route=${if (ipv6Enabled) "::/0" else "not-installed"}")
                DiagnosticLog.append(this, "DNS_POLICY",
                    "Android VPN DNS=$dnsAddress; IPv4 default route=0.0.0.0/0; IPv6=${if (ipv6Enabled) "enabled (::/0)" else "disabled"}; MTU=1500")

                val established = builder.establish()
                    ?: error("Android не выдал TUN-интерфейс")
                DiagnosticLog.append(this, "TUN", "TUN-интерфейс создан; fd=${established.fd}")
                logActiveNetworkSnapshot("after_tun_establish")
                tun = established

                val client = LibXrayClient(this)
                engine = client
                val dnsEndpoint = if (dnsAddress.contains(":")) "[$dnsAddress]:53" else "$dnsAddress:53"
                DiagnosticLog.append(this, "DNS_POLICY", "Подготовка libXray DNS resolver: $dnsEndpoint")
                client.prepare(dnsEndpoint)
                DiagnosticLog.append(this, "DNS_POLICY", "libXray prepare завершился без исключения; проверяем фактические потоки отдельно")
                DiagnosticLog.append(this, "XRAY", "Вызов runXray")
                client.start(config, established.fd)
                DiagnosticLog.append(this, "XRAY", "runXray вернул управление")
                DiagnosticLog.append(this, "DNS_POLICY", "Запуск Xray завершён на уровне API; отсутствие DNS-утечек этим не подтверждается")

                check(!cancelRequested) { "Остановлено пользователем" }
                check(client.isRunning()) {
                    "Xray не перешёл в состояние running"
                }

                workerActive = false
                resetTrafficCounters()
                publishState(STATE_CONNECTED, "VPN подключён")
                publishStatus("Подключено · $serverAddress")
                mainHandler.removeCallbacks(trafficUpdater)
                mainHandler.post(trafficUpdater)
                return
            } catch (error: Throwable) {
                DiagnosticLog.append(this, "ATTEMPT", "Попытка $attempt завершилась ошибкой; tunOpen=${tun != null}; engineCreated=${engine != null}", error)
                cleanupTunnel()
                if (cancelRequested) {
                    finishStopped(startId)
                    return
                }
                if (attempt < MAX_ATTEMPTS) {
                    val retryMessage = "Попытка $attempt не удалась. Повтор через ${RETRY_DELAY_MS / 1000} сек."
                    publishState(STATE_CONNECTING, retryMessage)
                    try {
                        Thread.sleep(RETRY_DELAY_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        cancelRequested = true
                    }
                }
            }
        }

        if (cancelRequested) finishStopped(startId)
        else {
            DiagnosticLog.append(this, "CONNECT", "Все попытки исчерпаны")
            finishWithError("Не удалось установить соединение. Исчерпаны все попытки.")
        }
        stopSelf(startId)
    }

    private fun requestStop() {
        DiagnosticLog.append(this, "SERVICE", "Получена команда остановки")
        cancelRequested = true
        if (workerActive) {
            publishState(STATE_STOPPING, "Останавливаем подключение…")
            publishStatus("Останавливаем подключение…")
        } else {
            cleanupTunnel()
            publishState(STATE_DISCONNECTED, "VPN отключён")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun finishStopped(startId: Int) {
        cleanupTunnel()
        workerActive = false
        publishState(STATE_DISCONNECTED, "Подключение остановлено")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun finishWithError(message: String) {
        cleanupTunnel()
        workerActive = false
        publishState(STATE_ERROR, message)
        publishStatus(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun startInForeground(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Juni VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Juni VPN")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stopPendingIntent())
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun openAppPendingIntent() = PendingIntent.getActivity(
        this,
        2,
        Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun stopPendingIntent() = PendingIntent.getService(
        this, 1, Intent(this, JuniVpnService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun publishStatus(message: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Juni VPN")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stopPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }


    private fun registerNetworkDiagnostics() {
        if (networkCallbackRegistered) return
        try {
            connectivityManager.registerDefaultNetworkCallback(networkDiagnosticsCallback)
            networkCallbackRegistered = true
            DiagnosticLog.append(this, "ANDROID_NETWORK", "NetworkCallback зарегистрирован: наблюдение default network, capabilities и link properties")
        } catch (error: Throwable) {
            DiagnosticLog.append(this, "ANDROID_NETWORK", "Не удалось зарегистрировать NetworkCallback", error)
        }
    }

    private fun unregisterNetworkDiagnostics() {
        if (!networkCallbackRegistered) return
        runCatching { connectivityManager.unregisterNetworkCallback(networkDiagnosticsCallback) }
            .onFailure { DiagnosticLog.append(this, "ANDROID_NETWORK", "Ошибка снятия NetworkCallback", it) }
        networkCallbackRegistered = false
    }

    private fun logNetworkDetails(stage: String, network: android.net.Network, supplied: android.net.NetworkCapabilities? = null) {
        runCatching {
            val caps = supplied ?: connectivityManager.getNetworkCapabilities(network)
            val props = connectivityManager.getLinkProperties(network)
            val transports = listOf(
                android.net.NetworkCapabilities.TRANSPORT_WIFI to "WIFI",
                android.net.NetworkCapabilities.TRANSPORT_CELLULAR to "CELLULAR",
                android.net.NetworkCapabilities.TRANSPORT_ETHERNET to "ETHERNET",
                android.net.NetworkCapabilities.TRANSPORT_VPN to "VPN"
            ).filter { caps?.hasTransport(it.first) == true }.joinToString(",") { it.second }
            DiagnosticLog.append(this, "ANDROID_NETWORK",
                "event=$stage; network=$network; interface=${props?.interfaceName}; transports=$transports; " +
                    "validated=${caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)}; " +
                    "internet=${caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)}; " +
                    "dnsServers=${props?.dnsServers?.joinToString(",")}; " +
                    "privateDnsActive=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) props?.isPrivateDnsActive else "unsupported"}")
        }.onFailure { DiagnosticLog.append(this, "ANDROID_NETWORK", "Ошибка чтения network event=$stage", it) }
    }

    private fun logActiveNetworkSnapshot(stage: String) {
        runCatching {
            val network = connectivityManager.activeNetwork
            val caps = network?.let(connectivityManager::getNetworkCapabilities)
            val props = network?.let(connectivityManager::getLinkProperties)
            DiagnosticLog.append(this, "ANDROID_NETWORK",
                "stage=$stage; network=$network; interface=${props?.interfaceName}; " +
                    "validated=${caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)}; " +
                    "internet=${caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)}; " +
                    "dnsServers=${props?.dnsServers?.joinToString(",")}; " +
                    "privateDnsActive=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) props?.isPrivateDnsActive else "unsupported"}")
        }.onFailure { DiagnosticLog.append(this, "ANDROID_NETWORK", "Не удалось получить network snapshot: ${it.javaClass.simpleName}", it) }
    }

    private fun resetTrafficCounters() {
        lastRx = 0L
        lastTx = 0L
        lastTrafficAt = System.currentTimeMillis()
    }

    private fun updateTrafficNotification() {
        val iface = trafficInterface ?: findTunInterface()?.also { trafficInterface = it }
        if (iface == null) {
            DiagnosticLog.append(this, "TRAFFIC", "TUN-интерфейс не найден для чтения счётчиков")
            return
        }
        // Prefer Android's TrafficStats API; fall back to sysfs for devices that
        // expose per-interface counters there but not through TrafficStats.
        val rx = android.net.TrafficStats.getRxBytes(iface).takeIf { it >= 0L }
            ?: readInterfaceCounter(iface, "rx_bytes")
        val tx = android.net.TrafficStats.getTxBytes(iface).takeIf { it >= 0L }
            ?: readInterfaceCounter(iface, "tx_bytes")
        if (rx == null || tx == null) {
            DiagnosticLog.append(this, "TRAFFIC", "Не удалось прочитать счётчики TUN-интерфейса $iface")
            return
        }
        val now = System.currentTimeMillis()
        val elapsed = (now - lastTrafficAt).coerceAtLeast(1L) / 1000.0
        val down = if (lastRx == 0L) 0L else ((rx - lastRx).coerceAtLeast(0L) / elapsed).toLong()
        val up = if (lastTx == 0L) 0L else ((tx - lastTx).coerceAtLeast(0L) / elapsed).toLong()
        lastRx = rx
        lastTx = tx
        lastTrafficAt = now
        publishConnectedNotification(down, up)
    }

    private fun readInterfaceCounter(iface: String, counter: String): Long? = runCatching {
        File("/sys/class/net/$iface/statistics/$counter").readText().trim().toLong()
    }.getOrNull()

    private fun findTunInterface(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .firstOrNull { it.name.startsWith("tun") && it.isUp }?.name
    }.getOrNull()

    private fun formatRate(bytesPerSecond: Long): String {
        val value = bytesPerSecond.toDouble()
        return when {
            value >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f МБ/с", value / 1_048_576)
            value >= 1_024 -> String.format(java.util.Locale.US, "%.0f КБ/с", value / 1_024)
            else -> "$bytesPerSecond Б/с"
        }
    }

    private fun publishConnectedNotification(download: Long, upload: Long) {
        val trafficText = "↓ ${formatRate(download)}   ↑ ${formatRate(upload)}"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Juni VPN · Подключено")
            .setContentText("$serverAddress · $trafficText")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$serverAddress\n$trafficText"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .setShowWhen(false)
            .addAction(android.R.drawable.ic_media_pause, "Отключить", stopPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun publishState(state: String, message: String) {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_LAST_STATE, state)
            .putString(KEY_LAST_MESSAGE, message)
            .putLong(KEY_LAST_STATE_AT, System.currentTimeMillis())
            .apply()
        sendBroadcast(
            Intent(ACTION_STATUS).setPackage(packageName)
                .putExtra(EXTRA_STATE, state)
                .putExtra(EXTRA_MESSAGE, message)
        )
    }

    @Synchronized
    private fun cleanupTunnel() {
        mainHandler.removeCallbacks(trafficUpdater)
        trafficInterface = null
        resetTrafficCounters()
        runCatching { engine?.stop() }
        engine = null
        runCatching { tun?.close() }
        tun = null
    }

    override fun onRevoke() {
        DiagnosticLog.append(this, "VPN", "Android отозвал VPN-разрешение")
        cancelRequested = true
        cleanupTunnel()
        workerActive = false
        publishState(STATE_DISCONNECTED, "VPN отключён системой")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        cancelRequested = true
        unregisterNetworkDiagnostics()
        cleanupTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.junivpn.action.START"
        const val ACTION_STOP = "app.junivpn.action.STOP"
        const val ACTION_STATUS = "app.junivpn.action.STATUS"
        const val EXTRA_CONFIG = "app.junivpn.extra.CONFIG"
        const val EXTRA_SERVER = "app.junivpn.extra.SERVER"
        const val EXTRA_STATE = "app.junivpn.extra.STATE"
        const val EXTRA_MESSAGE = "app.junivpn.extra.MESSAGE"

        const val STATE_CONNECTING = "connecting"
        const val STATE_CONNECTED = "connected"
        const val STATE_STOPPING = "stopping"
        const val STATE_DISCONNECTED = "disconnected"
        const val STATE_ERROR = "error"

        private const val ATTEMPT_TIMEOUT_SECONDS = 30
        private const val MAX_ATTEMPTS = 4 // initial attempt + three retries
        private const val RETRY_DELAY_MS = 2_000L
        private const val PREFERENCES = "juni_preferences"
        private const val KEY_CONNECTIVITY_URL = "connectivity_url"
        private const val KEY_DNS_OVERRIDE = "dns_override"
        private const val KEY_DIAGNOSTIC_LOGS = "diagnostic_logs_enabled"
        private const val KEY_SPLIT_MODE = "split_tunnel_mode"
        private const val KEY_SPLIT_PACKAGES = "split_tunnel_packages"
        private const val SPLIT_OFF = "off"
        private const val SPLIT_BYPASS_SELECTED = "bypass_selected"
        private const val SPLIT_VPN_SELECTED = "vpn_selected"
        private const val KEY_LAST_STATE = "vpn_last_state"
        private const val KEY_LAST_MESSAGE = "vpn_last_message"
        private const val KEY_LAST_STATE_AT = "vpn_last_state_at"
        private const val DEFAULT_CONNECTIVITY_URL = "https://ya.ru/"
        private const val DNS_IPV4 = "1.1.1.1"
        private const val CHANNEL_ID = "juni_vpn_status"
        private const val NOTIFICATION_ID = 7001
    }
}
