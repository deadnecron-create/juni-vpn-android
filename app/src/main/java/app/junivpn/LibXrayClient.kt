package app.junivpn

import android.net.VpnService
import app.junivpn.core.VpnEngine
import app.junivpn.core.XrayConfigPolicy
import org.json.JSONObject
import java.lang.reflect.Proxy

/**
 * libXray adapter. Callback proxies are kept strongly reachable for the entire
 * Xray lifetime; diagnostics contain flow metadata only, never profile secrets.
 */
internal class LibXrayClient(private val vpnService: VpnService) : VpnEngine {
    private val apiClass by lazy { Class.forName("libXray.LibXray") }
    private var tunFlowAdmission: Any? = null
    private var processFinder: Any? = null
    private val flowCounters = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()

    private fun invoke(method: String, payload: JSONObject = JSONObject()): JSONObject {
        DiagnosticLog.append(vpnService, "LIBXRAY", "Вызов метода $method")
        val started = System.nanoTime()
        val request = JSONObject().put("apiVersion", 3).put("method", method).put("payload", payload)
        val raw = apiClass.getMethod("invoke", String::class.java).invoke(null, request.toString()) as? String
            ?: error("libXray вернул пустой ответ")
        val response = JSONObject(raw)
        DiagnosticLog.append(vpnService, "LIBXRAY", "Ответ метода $method: success=${response.optBoolean("success", false)}; elapsed=${(System.nanoTime()-started)/1_000_000}ms")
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
                    val started = System.nanoTime()
                    val protected = vpnService.protect(fd)
                    DiagnosticLog.append(vpnService, "SOCKET_PROTECT",
                        "VpnService.protect(fd=$fd) result=$protected; elapsed=${(System.nanoTime()-started)/1_000_000}ms")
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
        val type = Class.forName("libXray.TunFlowAdmission")
        val callback = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "admit" -> {
                    val network = args?.getOrNull(0)?.toString() ?: "unknown"
                    val sourceIp = args?.getOrNull(1)?.toString() ?: "?"
                    val sourcePort = (args?.getOrNull(2) as? Number)?.toInt() ?: -1
                    val destinationIp = args?.getOrNull(3)?.toString() ?: "?"
                    val destinationPort = (args?.getOrNull(4) as? Number)?.toInt() ?: -1
                    val family = if (destinationIp.contains(":")) "IPV6" else "IPV4"
                    val kind = when {
                        destinationPort == 53 -> "DNS"
                        destinationPort == 853 -> "DOT"
                        destinationPort == 443 && network.equals("udp", true) -> "UDP443"
                        destinationPort == 443 && network.equals("tcp", true) -> "TCP443"
                        else -> "OTHER"
                    }
                    val counter = flowCounters.computeIfAbsent("$family/$kind/$network") {
                        java.util.concurrent.atomic.AtomicLong(0)
                    }
                    val flowNumber = counter.incrementAndGet()
                    // Keep 443 flows visible; aggregate repetitive DNS/other traffic per address family.
                    val shouldLog = kind == "UDP443" || kind == "TCP443" || flowNumber <= 20 || flowNumber % 50L == 0L
                    if (shouldLog) {
                        DiagnosticLog.append(vpnService, "TUN_FLOW_$family",
                            "family=$family; class=$kind; flowNo=$flowNumber; network=$network; $sourceIp:$sourcePort -> $destinationIp:$destinationPort; admitted=true; note=flow-admitted-not-delivery")
                    }
                    if (kind == "UDP443" || kind == "TCP443") {
                        val transport = if (kind == "UDP443") "UDP/443 (QUIC candidate)" else "TCP/443 (TLS/HTTPS candidate)"
                        DiagnosticLog.append(vpnService, "TRANSPORT_FLOW_$family",
                            "family=$family; transport=$transport; flowNo=$flowNumber; destination=$destinationIp:$destinationPort")
                    }
                    true
                }
                "toString" -> "JuniVpnTunFlowAdmission"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> false
            }
        }
        apiClass.getMethod("setTunFlowAdmission", type).invoke(null, callback)
        tunFlowAdmission = callback
        DiagnosticLog.append(vpnService, "TUN_FLOW", "TunFlowAdmission callback зарегистрирован; это фиксирует допуск потока в pipeline, не успешную доставку")
    }

    private fun registerProcessDiagnostics() {
        val type = Class.forName("libXray.ProcessFinder")
        val callback = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "findProcessByConnection" -> {
                    val network = args?.getOrNull(0)?.toString()?.lowercase() ?: "unknown"
                    val srcIp = args?.getOrNull(1)?.toString() ?: ""
                    val srcPort = (args?.getOrNull(2) as? Number)?.toInt() ?: -1
                    val dstIp = args?.getOrNull(3)?.toString() ?: ""
                    val dstPort = (args?.getOrNull(4) as? Number)?.toInt() ?: -1
                    val uid = runCatching {
                        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) -1L else {
                            val protocol = when (network) { "tcp" -> 6; "udp" -> 17; else -> return@runCatching -1L }
                            val local = java.net.InetSocketAddress(java.net.InetAddress.getByName(srcIp), srcPort)
                            val remote = java.net.InetSocketAddress(java.net.InetAddress.getByName(dstIp), dstPort)
                            vpnService.getSystemService(android.net.ConnectivityManager::class.java)
                                .getConnectionOwnerUid(protocol, local, remote).toLong()
                        }
                    }.getOrElse { error ->
                        DiagnosticLog.append(vpnService, "PROCESS_UID",
                            "lookup_failed; network=$network; $srcIp:$srcPort -> $dstIp:$dstPort; error=${error.javaClass.simpleName}")
                        -1L
                    }
                    DiagnosticLog.append(vpnService, "PROCESS_UID",
                        "network=$network; $srcIp:$srcPort -> $dstIp:$dstPort; uid=$uid")
                    uid
                }
                "toString" -> "JuniVpnProcessFinder"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> -1L
            }
        }
        apiClass.getMethod("registerProcessFinder", type, Long::class.javaPrimitiveType)
            .invoke(null, callback, android.os.Build.VERSION.SDK_INT.toLong())
        processFinder = callback
        DiagnosticLog.append(vpnService, "PROCESS_UID", "ProcessFinder зарегистрирован; API=${android.os.Build.VERSION.SDK_INT}")
    }

    override fun prepare(dnsEndpoint: String) {
        val controller = dialerController()
        val controllerType = Class.forName("libXray.DialerController")
        DiagnosticLog.append(vpnService, "SOCKET_PROTECT", "Регистрация dialer/listener callbacks")
        apiClass.getMethod("registerDialerController", controllerType).invoke(null, controller)
        apiClass.getMethod("registerListenerController", controllerType).invoke(null, controller)
        registerTunFlowDiagnostics()
        registerProcessDiagnostics()
        DiagnosticLog.append(vpnService, "DNS_POLICY", "Вызов libXray setDNS($dnsEndpoint)")
        try {
            apiClass.getMethod("setDNS", controllerType, String::class.java).invoke(null, controller, dnsEndpoint)
            DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray setDNS завершился без исключения")
        } catch (error: Throwable) {
            DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray setDNS завершился ошибкой", error)
            throw error
        }
    }

    override fun start(sourceConfig: JSONObject, tunFd: Int) {
        val policy = XrayConfigPolicy.forQuic(sourceConfig)
        val config = policy.config
        policy.changes.forEach { DiagnosticLog.append(vpnService, "QUIC_POLICY", it) }
        if (policy.changes.isEmpty()) DiagnosticLog.append(vpnService, "QUIC_POLICY", "Изменения не требуются; исходные transport settings сохранены")
        val env = config.optJSONObject("env") ?: JSONObject().also { config.put("env", it) }
        env.put("xray.tun.fd", tunFd.toString())
        logConfigSummary(config, tunFd)
        config.put("inbounds", org.json.JSONArray().put(
            JSONObject().put("tag", "juni-tun").put("protocol", "tun").put("port", 0)
                .put("settings", JSONObject().put("name", "juni-tun").put("mtu", 1500))
        ))
        DiagnosticLog.append(vpnService, "XRAY", "Запуск runXray; tunFd=$tunFd; mtu=1500")
        invoke("runXray", JSONObject().put("xrayJson", config.toString()))
        DiagnosticLog.append(vpnService, "XRAY", "runXray завершился без ошибки API; это ещё не подтверждает прохождение трафика")
    }

    private fun logConfigSummary(config: JSONObject, tunFd: Int) {
        val outbounds = config.optJSONArray("outbounds")
        val summary = (0 until (outbounds?.length() ?: 0)).mapNotNull { i ->
            outbounds?.optJSONObject(i)?.let { "${it.optString("tag", "<no-tag>")}:${it.optString("protocol", "<no-protocol>")}" }
        }
        val rules = config.optJSONObject("routing")?.optJSONArray("rules")
        val dns = config.optJSONObject("dns")?.optJSONArray("servers")
        val dnsSummary = (0 until (dns?.length() ?: 0)).mapNotNull { i ->
            when (val item = dns?.opt(i)) {
                is String -> item.substringBefore("/")
                is JSONObject -> item.optString("address").ifBlank { "<object>" }
                else -> null
            }
        }
        val sniffingConfigured = config.toString().contains("sniffing")
        val vlessSummary = (0 until (outbounds?.length() ?: 0)).mapNotNull { i ->
            outbounds?.optJSONObject(i)?.takeIf { it.optString("protocol") == "vless" }?.let { outbound ->
                val settings = outbound.optJSONObject("settings")
                val stream = outbound.optJSONObject("streamSettings")
                val mux = settings?.optJSONObject("multiplex")
                "${outbound.optString("tag", "vless")}:flow=${settings?.optString("flow")?.ifBlank { "<none>" } ?: "<none>"};" +
                    "network=${stream?.optString("network")?.ifBlank { "<default>" } ?: "<default>"};" +
                    "security=${stream?.optString("security")?.ifBlank { "<none>" } ?: "<none>"};" +
                    "muxEnabled=${mux?.optBoolean("enabled", false) ?: false};" +
                    "xudpProxyUDP443=${mux?.optString("xudpProxyUDP443") ?: "<unset>"}"
            }
        }
        DiagnosticLog.append(vpnService, "XRAY_CONFIG",
            "TUN fd=$tunFd; outbounds=${summary.joinToString(",")}; vless=${vlessSummary.joinToString(" | ")}; " +
                "routingRules=${rules?.length() ?: 0}; dnsServers=${dnsSummary.joinToString(",")}; sniffingConfigured=$sniffingConfigured")
    }

    override fun stop() {
        try {
            invoke("stopXray")
        } finally {
            try {
                apiClass.getMethod("setTunFlowAdmission", Class.forName("libXray.TunFlowAdmission")).invoke(null, null)
                tunFlowAdmission = null
                DiagnosticLog.append(vpnService, "TUN_FLOW", "TunFlowAdmission callback снят")
            } finally {
                try {
                    apiClass.getMethod("registerProcessFinder", Class.forName("libXray.ProcessFinder"),
                        Long::class.javaPrimitiveType).invoke(null, null, android.os.Build.VERSION.SDK_INT.toLong())
                    processFinder = null
                    DiagnosticLog.append(vpnService, "PROCESS_UID", "ProcessFinder снят")
                } finally {
                    apiClass.getMethod("resetDNS").invoke(null)
                    DiagnosticLog.append(vpnService, "DNS_POLICY", "libXray resetDNS выполнен")
                }
            }
        }
    }

    override fun probe(config: JSONObject, timeoutSeconds: Int, url: String): JSONObject {
        val outbounds = config.optJSONArray("outbounds")
        val selected = (0 until (outbounds?.length() ?: 0)).mapNotNull { outbounds?.optJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" } ?: outbounds?.optJSONObject(0)
        DiagnosticLog.append(vpnService, "PING",
            "Выбран outbound: tag=${selected?.optString("tag")?.ifBlank { "<без тега>" } ?: "<не найден>"}; protocol=${selected?.optString("protocol") ?: "<неизвестен>"}")
        val result = invoke("pingBatch", JSONObject()
            .put("configs", org.json.JSONArray().put(JSONObject().put("xrayJson", config.toString())))
            .put("timeout", timeoutSeconds).put("url", url))
            .optJSONObject("data")?.optJSONArray("results")?.optJSONObject(0)
            ?: error("Проверка соединения не вернула результат")
        DiagnosticLog.append(vpnService, "PING",
            "pingBatch result: success=${result.optBoolean("success")}; delay=${result.optLong("delay")}; error=${result.optString("error").ifBlank { "<нет>" }}")
        check(result.optBoolean("success", false)) { result.optString("error").ifBlank { "Сервер не ответил на проверочный запрос" } }
        return result
    }

    override fun isRunning(): Boolean {
        val response = invoke("getXrayState")
        val running = response.optJSONObject("data")?.optBoolean("running", false) == true
        DiagnosticLog.append(vpnService, "XRAY_STATE", "running=$running")
        return running
    }
}
