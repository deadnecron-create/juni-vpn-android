package app.junivpn

import android.net.VpnService
import android.os.Build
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
        val request = JSONObject()
            .put("apiVersion", 3)
            .put("method", method)
            .put("payload", payload)
        val raw = apiClass.getMethod("invoke", String::class.java)
            .invoke(null, request.toString()) as? String
            ?: error("libXray вернул пустой ответ")
        val response = JSONObject(raw)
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
                    vpnService.protect(fd)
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
        apiClass.getMethod("registerDialerController", controller.javaClass.interfaces.first())
            .invoke(null, controller)
        apiClass.getMethod("registerListenerController", controller.javaClass.interfaces.first())
            .invoke(null, controller)
        apiClass.getMethod(
            "setDNS",
            controller.javaClass.interfaces.first(),
            String::class.java
        ).invoke(null, controller, dnsEndpoint)
    }

    fun start(config: JSONObject, tunFd: Int) {
        val env = config.optJSONObject("env") ?: JSONObject().also { config.put("env", it) }
        val xrayEnv = env.optJSONObject("xray") ?: JSONObject().also { env.put("xray", it) }
        val tunEnv = xrayEnv.optJSONObject("tun") ?: JSONObject().also { xrayEnv.put("tun", it) }
        tunEnv.put("fd", tunFd)

        val inbounds = config.optJSONArray("inbounds")
            ?: org.json.JSONArray().also { config.put("inbounds", it) }
        val hasTun = (0 until inbounds.length()).any { index ->
            inbounds.optJSONObject(index)?.optString("protocol") == "tun"
        }
        if (!hasTun) {
            inbounds.put(
                JSONObject()
                    .put("tag", "juni-tun")
                    .put("protocol", "tun")
                    .put("settings", JSONObject().put("mtu", 1500))
            )
        }
        invoke("runXray", JSONObject().put("xrayJson", config.toString()))
    }

    fun stop() {
        try {
            invoke("stopXray")
        } finally {
            apiClass.getMethod("resetDNS").invoke(null)
        }
    }

    fun state(): JSONObject = invoke("getXrayState")
}
