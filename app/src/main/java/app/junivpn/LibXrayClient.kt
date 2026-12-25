package app.junivpn

import android.net.VpnService
import app.junivpn.core.VpnEngine
import app.junivpn.core.XrayConfigPolicy
import org.json.JSONObject
import java.lang.reflect.Proxy

/** libXray API adapter. Keeps gomobile reflection details outside service/UI. */
internal class LibXrayClient(private val vpnService: VpnService) : VpnEngine {
    private val apiClass by lazy { Class.forName("libXray.LibXray") }

    private fun invoke(method: String, payload: JSONObject = JSONObject()): JSONObject {
        DiagnosticLog.append(vpnService, "LIBXRAY", "Вызов метода $method")
        val request = JSONObject().put("apiVersion", 3).put("method", method).put("payload", payload)
        val raw = apiClass.getMethod("invoke", String::class.java).invoke(null, request.toString()) as? String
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
                    val fd = (args?.getOrNull(0) as? Number)?.toInt() ?: return@newProxyInstance false
                    vpnService.protect(fd)
                }
                "toString" -> "JuniVpnSocketProtector"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> false
            }
        }
    }

    override fun prepare(dnsEndpoint: String) {
        val controller = dialerController()
        val type = controller.javaClass.interfaces.first()
        apiClass.getMethod("registerDialerController", type).invoke(null, controller)
        apiClass.getMethod("registerListenerController", type).invoke(null, controller)
        apiClass.getMethod("setDNS", type, String::class.java).invoke(null, controller, dnsEndpoint)
    }

    override fun start(sourceConfig: JSONObject, tunFd: Int) {
        val policy = XrayConfigPolicy.forQuic(sourceConfig)
        val config = policy.config
        policy.changes.forEach { DiagnosticLog.append(vpnService, "QUIC_POLICY", it) }

        val env = config.optJSONObject("env") ?: JSONObject().also { config.put("env", it) }
        env.put("xray.tun.fd", tunFd.toString())
        config.put("inbounds", org.json.JSONArray().put(
            JSONObject()
                .put("tag", "juni-tun")
                .put("protocol", "tun")
                .put("port", 0)
                .put("settings", JSONObject().put("name", "juni-tun").put("mtu", 1500))
        ))
        invoke("runXray", JSONObject().put("xrayJson", config.toString()))
    }

    override fun stop() {
        try {
            invoke("stopXray")
        } finally {
            apiClass.getMethod("resetDNS").invoke(null)
        }
    }

    override fun probe(config: JSONObject, timeoutSeconds: Int, url: String): JSONObject {
        val outbounds = config.optJSONArray("outbounds")
        val selected = (0 until (outbounds?.length() ?: 0))
            .mapNotNull { outbounds?.optJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" } ?: outbounds?.optJSONObject(0)
        DiagnosticLog.append(vpnService, "PING", "Выбран outbound: tag=${selected?.optString("tag")}; protocol=${selected?.optString("protocol")}")
        val result = invoke("pingBatch", JSONObject()
            .put("configs", org.json.JSONArray().put(JSONObject().put("xrayJson", config.toString())))
            .put("timeout", timeoutSeconds)
            .put("url", url))
            .optJSONObject("data")?.optJSONArray("results")?.optJSONObject(0)
            ?: error("Проверка соединения не вернула результат")
        DiagnosticLog.append(vpnService, "PING", "pingBatch result: success=${result.optBoolean("success")}; delay=${result.optLong("delay")}; error=${result.optString("error")}")
        check(result.optBoolean("success", false)) {
            result.optString("error").ifBlank { "Сервер не ответил на проверочный запрос" }
        }
        return result
    }

    override fun isRunning(): Boolean =
        invoke("getXrayState").optJSONObject("data")?.optBoolean("running", false) == true
}
