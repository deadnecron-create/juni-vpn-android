package app.junivpn

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import org.json.JSONObject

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
                val json = intent.getStringExtra(EXTRA_CONFIG)
                if (json.isNullOrBlank()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                Thread({ startTunnel(json, startId) }, "JuniVpnStart").start()
            }
        }
        return START_NOT_STICKY
    }

    @Synchronized
    private fun startTunnel(rawConfig: String, startId: Int) {
        cleanupTunnel()
        try {
            val config = XrayConfigValidator.validate(rawConfig)
            val builder = Builder()
                .setSession("Juni VPN")
                .setMtu(1500)
                .addAddress("10.77.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(DNS_IPV4)

            // IPv6 is deliberately routed into the TUN as well. If the selected
            // Xray node cannot carry IPv6, the flow fails closed instead of
            // escaping over the physical interface.
            builder.addAddress("fd77:4a75:6e69::1", 128)
                .addRoute("::", 0)

            val established = builder.establish()
                ?: error("Android не выдал TUN-интерфейс")
            tun = established

            val client = LibXrayClient(this)
            engine = client
            client.prepareDnsAndSocketProtection("$DNS_IPV4:53")
            client.start(config, established.fd)

            val state = client.state()
            // The upstream state schema is intentionally not guessed here.
            // A successful runXray response is the minimum startup condition.
        } catch (error: Throwable) {
            runCatching { engine?.stop() }
            engine = null
            runCatching { tun?.close() }
            tun = null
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
        stopSelf()
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.junivpn.action.START"
        const val ACTION_STOP = "app.junivpn.action.STOP"
        const val EXTRA_CONFIG = "app.junivpn.extra.CONFIG"
        private const val DNS_IPV4 = "1.1.1.1"
    }
}
