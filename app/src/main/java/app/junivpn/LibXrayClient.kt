package app.junivpn

import android.net.VpnService
import org.json.JSONObject
import java.lang.reflect.Proxy

/**
 * Thin adapter for the pinned gomobile API. Callback interfaces are generated
 * by gomobile, so use their actual runtime interfaces rather than guessed
 * Kotlin declarations.
 */
internal class LibXrayClient(private val vpnService: VpnService) {
    private val apiClass by lazy { Class.forName("libXray.LibXray") }

    private fun invoke(method: String, payload: JSONObject = JSONObject()): JSONObject {
        DiagnosticLog.append(vpnService, "LIBXRAY", "Вызов метода $method")
        val request = JSONObject()
            .put("apiVersion", 3)
            .put("method", method)
            .put("payload", payload)
        val raw = apiClass.getMethod("invoke", String::class.java)
            .invoke(null, request.toString()) as? String
            ?: error("libXray вернул пустой ответ")
        val response = JSONObject(raw)
        DiagnosticLog.append(vpnService, "LIBXRAY", "Ответ метода $method: success=${response.optBoolean("success", false)}")
        check(response.optBoolean("success", false)) {
            response.optString("error").ifBlank { "Ошибка libXray: $method" }
        }
        return response
    }

    private fun dialerController(): Any {
        val type = Class.forName("libXray.DialerController")
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "protectFd" -> {
                    val fd = (args?.getOrNull(0) as? Number)?.toInt()
                        ?: return@newProxyInstance false
                    val protected = vpnService.protect(fd)
                    if (!protected) {
                        DiagnosticLog.append(vpnService, "SOCKET_PROTECT", "VpnService.protect() отказал для fd=$fd")
                    }
                    protected
                }
                "toString" -> "JuniVpnSocketProtector"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> false
            }
        }
    }

    fun prepareDnsAndSocketProtection(dnsEndpoint: String) {
        val controller = dialerController()
        val controllerType = controller.javaClass.interfaces.first()
        DiagnosticLog.append(vpnService, "SOCKET_PROTECT", "Регистрация libXray dialer/listener protect callbacks")
        apiClass.getMethod("registerDialerController", controllerType)
            .invoke(null, controller)
        apiClass.getMethod("registerListenerController", controllerType)
            .invoke(null, controller)
        DiagnosticLog.append(vpnService, "DNS_POLICY", "Вызов libXray setDNS($dnsEndpoint)")
        try {
            apiClass.getMethod("setDNS", controllerType, String::class.java)
                .invoke(null, controller, dnsEndpoint)
            DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray setDNS завершился без исключения")
        } catch (error: Throwable) {
            DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray setDNS завершился ошибкой", error)
            throw error
        }
    }

    fun start(config: JSONObject, tunFd: Int) {
        // libXray v26.12.22 expects runtime environment values as strings
        // in the root env object. The TUN fd is passed via xray.tun.fd.
        val env = config.optJSONObject("env") ?: JSONObject().also { config.put("env", it) }
        env.put("xray.tun.fd", tunFd.toString())

        // Do not preserve imported local SOCKS/HTTP listeners in a system VPN.
        // The Android TUN is the only inbound this app exposes.
        config.put(
            "inbounds",
            org.json.JSONArray().put(
                JSONObject()
                    .put("tag", "juni-tun")
                    .put("protocol", "tun")
                    .put("port", 0)
                    .put(
                        "settings",
                        JSONObject()
                            .put("name", "juni-tun")
                            .put("mtu", 1500)
                    )
            )
        )
        invoke("runXray", JSONObject().put("xrayJson", config.toString()))
    }

    fun stop() {
        try {
            invoke("stopXray")
        } finally {
            try {
                apiClass.getMethod("resetDNS").invoke(null)
                DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray resetDNS выполнен; системный resolver процесса восстановлен")
            } catch (error: Throwable) {
                DiagnosticLog.append(vpnService, "DNS_POLICY", "Ошибка libXray resetDNS", error)
                throw error
            }
        }
    }

    fun ping(config: JSONObject, timeoutSeconds: Int, url: String): JSONObject {
        val outbounds = config.optJSONArray("outbounds")
        val selectedOutbound = (0 until (outbounds?.length() ?: 0))
            .mapNotNull { index -> outbounds?.optJSONObject(index) }
            .firstOrNull { it.optString("tag") == "proxy" }
            ?: outbounds?.optJSONObject(0)
        val outboundTag = selectedOutbound?.optString("tag")?.ifBlank { "<без тега>" } ?: "<не найден>"
        val outboundProtocol = selectedOutbound?.optString("protocol") ?: "<неизвестен>"
        DiagnosticLog.append(vpnService, "PING", "Выбран outbound: tag=$outboundTag; protocol=$outboundProtocol")
        val item = JSONObject()
            .put("xrayJson", config.toString())
        val result = invoke(
            "pingBatch",
            JSONObject()
                .put("configs", org.json.JSONArray().put(item))
                .put("timeout", timeoutSeconds)
                .put("url", url)
        ).optJSONObject("data")?.optJSONArray("results")
            ?.optJSONObject(0)
            ?: error("Проверка соединения не вернула результат")
        val probeSuccess = result.optBoolean("success", false)
        val probeDelay = result.optLong("delay", Long.MIN_VALUE)
        val probeError = result.optString("error").ifBlank { "<нет>" }
        DiagnosticLog.append(vpnService, "PING", "pingBatch result: success=$probeSuccess; delay=$probeDelay; error=$probeError")
        check(probeSuccess) {
            result.optString("error").ifBlank { "Сервер не ответил на проверочный запрос" }
        }
        return result
    }

    fun state(): JSONObject = invoke("getXrayState")
}
