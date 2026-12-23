package app.junivpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat

/**
 * Owns the Android TUN descriptor and the matching libXray instance.
 * The interface is only established after the VPN consent flow.
 */
class JuniVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var engine: LibXrayClient? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopTunnel()
            ACTION_START -> {
                // A VPN must remain a user-visible foreground service while active.
                startInForeground("Подготовка защищённого соединения")
                val json = intent.getStringExtra(EXTRA_CONFIG)
                if (json.isNullOrBlank()) {
                    publishStatus("Ошибка: конфигурация пуста")
                    stopTunnel()
                    return START_NOT_STICKY
                }
                Thread({ startTunnel(json, startId) }, "JuniVpnStart").start()
            }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Juni VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, JuniVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Juni VPN")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Отключить", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun publishStatus(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Juni VPN")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    @Synchronized
    private fun startTunnel(rawConfig: String, startId: Int) {
        cleanupTunnel()
        try {
            publishStatus("Создание VPN-интерфейса")
            val config = XrayConfigValidator.validate(rawConfig)
            val builder = Builder()
                .setSession("Juni VPN")
                .setMtu(1500)
                .addAddress("10.77.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(DNS_IPV4)
                .addAddress("fd77:4a75:6e69::1", 128)
                .addRoute("::", 0)

            val established = builder.establish()
                ?: error("Android не выдал TUN-интерфейс")
            tun = established

            publishStatus("Запуск Xray")
            val client = LibXrayClient(this)
            engine = client
            client.prepareDnsAndSocketProtection("$DNS_IPV4:53")
            client.start(config, established.fd)

            publishStatus("Движок запущен. Проверка маршрута ещё не выполнена")
        } catch (error: Throwable) {
            runCatching { engine?.stop() }
            engine = null
            runCatching { tun?.close() }
            tun = null
            // Never surface native-engine exception text: it may contain config fragments or credentials.
            publishStatus("Не удалось запустить VPN. Проверь профиль и подключение к серверу.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    @Synchronized
    private fun cleanupTunnel() {
        runCatching { engine?.stop() }
        engine = null
        runCatching { tun?.close() }
        tun = null
    }

    @Synchronized
    private fun stopTunnel() {
        cleanupTunnel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        cleanupTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.junivpn.action.START"
        const val ACTION_STOP = "app.junivpn.action.STOP"
        const val EXTRA_CONFIG = "app.junivpn.extra.CONFIG"
        private const val DNS_IPV4 = "1.1.1.1"
        private const val CHANNEL_ID = "juni_vpn_status"
        private const val NOTIFICATION_ID = 7001
    }
}
