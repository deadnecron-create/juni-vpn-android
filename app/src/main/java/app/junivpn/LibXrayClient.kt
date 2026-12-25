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
    // Keep the gomobile callback strongly reachable for the lifetime of Xray.
    private var tunFlowAdmission: Any? = null
    private var processFinder: Any? = null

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
                    val protectStarted = System.nanoTime()
                    val protected = vpnService.protect(fd)
                    val elapsedMs = (System.nanoTime() - protectStarted) / 1_000_000
                    DiagnosticLog.append(
                        vpnService,
                        "SOCKET_PROTECT",
                        "VpnService.protect(fd=$fd) result=$protected; elapsed=${elapsedMs}ms"
                    )
                    protected
                }
                "toString" -> "JuniVpnSocketProtector"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> false
            }
        }
    }

    private fun registerTunFlowDiagnostics() {
        val admissionType = Class.forName("libXray.TunFlowAdmission")
        val admission = Proxy.newProxyInstance(
            admissionType.classLoader,
            arrayOf(admissionType)
        ) { _, method, args ->
            when (method.name) {
                "admit" -> {
                    val network = args?.getOrNull(0)?.toString() ?: "unknown"
                    val sourceIp = args?.getOrNull(1)?.toString() ?: "?"
                    val sourcePort = (args?.getOrNull(2) as? Number)?.toInt() ?: -1
                    val destinationIp = args?.getOrNull(3)?.toString() ?: "?"
                    val destinationPort = (args?.getOrNull(4) as? Number)?.toInt() ?: -1

                    // Admission is not proof of delivery or a response. Log every flow.
                    val protocol = when (destinationPort) {
                        53 -> "DNS"
                        853 -> "DoT"
                        443 -> if (network.equals("udp", true)) "QUIC-or-UDP443" else "TLS-or-HTTPS"
                        else -> "OTHER"
                    }
                    DiagnosticLog.append(
                        vpnService,
                        "TUN_FLOW",
                        "class=$protocol; network=$network; $sourceIp:$sourcePort -> $destinationIp:$destinationPort; admitted=true"
                    )
                    true
                }
                "toString" -> "JuniVpnTunFlowAdmission"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> false
            }
        }
        apiClass.getMethod("setTunFlowAdmission", admissionType).invoke(null, admission)
        tunFlowAdmission = admission
        DiagnosticLog.append(vpnService, "TUN_DNS", "libXray TUN flow admission callback зарегистрирован; наблюдение UDP/TCP 53 и 853 включено")
    }

    private fun registerProcessDiagnostics() {
        val finderType = Class.forName("libXray.ProcessFinder")
        val finder = Proxy.newProxyInstance(finderType.classLoader, arrayOf(finderType)) { _, method, args ->
            when (method.name) {
                "findProcessByConnection" -> {
                    val network = args?.getOrNull(0)?.toString()?.lowercase() ?: "unknown"
                    val srcIp = args?.getOrNull(1)?.toString() ?: ""
                    val srcPort = (args?.getOrNull(2) as? Number)?.toInt() ?: -1
                    val dstIp = args?.getOrNull(3)?.toString() ?: ""
                    val dstPort = (args?.getOrNull(4) as? Number)?.toInt() ?: -1
                    val uid = runCatching {
                        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) -1L else {
                            val protocol = when (network) { "tcp" -> 6; "udp" -> 17; else -> return@runCatching -1 }
                            val local = java.net.InetSocketAddress(java.net.InetAddress.getByName(srcIp), srcPort)
                            val remote = java.net.InetSocketAddress(java.net.InetAddress.getByName(dstIp), dstPort)
                            vpnService.getSystemService(android.net.ConnectivityManager::class.java)
                                .getConnectionOwnerUid(protocol, local, remote)
                                .toLong()
                        }
                    }.getOrElse { error ->
                        DiagnosticLog.append(vpnService, "PROCESS_UID", "lookup_failed; network=$network; $srcIp:$srcPort -> $dstIp:$dstPort; error=${error.javaClass.simpleName}")
                        -1L
                    }
                    DiagnosticLog.append(vpnService, "PROCESS_UID", "network=$network; $srcIp:$srcPort -> $dstIp:$dstPort; uid=$uid")
                    uid
                }
                "toString" -> "JuniVpnProcessFinder"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> -1
            }
        }
        apiClass.getMethod("registerProcessFinder", finderType, Long::class.javaPrimitiveType)
            .invoke(null, finder, android.os.Build.VERSION.SDK_INT.toLong())
        processFinder = finder
        DiagnosticLog.append(vpnService, "PROCESS_UID", "ProcessFinder зарегистрирован; API=${android.os.Build.VERSION.SDK_INT}")
    }
    fun prepareDnsAndSocketProtection(dnsEndpoint: String) {
        val controller = dialerController()
        val controllerType = controller.javaClass.interfaces.first()
        DiagnosticLog.append(vpnService, "SOCKET_PROTECT", "Регистрация libXray dialer/listener protect callbacks")
        apiClass.getMethod("registerDialerController", controllerType)
            .invoke(null, controller)
        apiClass.getMethod("registerListenerController", controllerType)
            .invoke(null, controller)
        registerTunFlowDiagnostics()
        registerProcessDiagnostics()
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
        logConfigSummary(config, tunFd)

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

    /**
     * Structural metadata only: never serialize imported config or credentials.
     */
    private fun logConfigSummary(config: JSONObject, tunFd: Int) {
        val outbounds = config.optJSONArray("outbounds")
        val outboundSummary = (0 until (outbounds?.length() ?: 0)).mapNotNull { index ->
            outbounds?.optJSONObject(index)?.let { outbound ->
                "${outbound.optString("tag", "<no-tag>")}:${outbound.optString("protocol", "<no-protocol>")}"
            }
        }
        val routingRules = config.optJSONObject("routing")?.optJSONArray("rules")
        val dnsServers = config.optJSONObject("dns")?.optJSONArray("servers")
        val dnsSummary = (0 until (dnsServers?.length() ?: 0)).mapNotNull { index ->
            when (val server = dnsServers?.opt(index)) {
                is String -> server.substringBefore("/")
                is JSONObject -> server.optString("address").ifBlank { "<object>" }
                else -> null
            }
        }
        DiagnosticLog.append(
            vpnService,
            "XRAY_CONFIG",
            "TUN fd=$tunFd; outbounds=${outboundSummary.joinToString(",")}; " +
                "routingRules=${routingRules?.length() ?: 0}; dnsServers=${dnsSummary.joinToString(",")}; " +
                "sniffingConfigured=${config.toString().contains("\"sniffing\"")}"
        )
    }

    fun stop() {
        try {
            invoke("stopXray")
        } finally {
            try {
                apiClass.getMethod("setTunFlowAdmission", Class.forName("libXray.TunFlowAdmission"))
                    .invoke(null, null)
                tunFlowAdmission = null
                DiagnosticLog.append(vpnService, "TUN_DNS", "libXray TUN flow admission callback снят")
            } finally {
                try {
                    apiClass.getMethod(
                        "registerProcessFinder",
                        Class.forName("libXray.ProcessFinder"),
                        Long::class.javaPrimitiveType
                    ).invoke(null, null, android.os.Build.VERSION.SDK_INT.toLong())
                    processFinder = null
                    DiagnosticLog.append(vpnService, "PROCESS_UID", "libXray ProcessFinder снят")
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
