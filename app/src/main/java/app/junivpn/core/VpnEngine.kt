package app.junivpn.core

import org.json.JSONObject

/** Engine boundary: Android service owns lifecycle; an implementation owns the proxy core. */
interface VpnEngine {
    fun prepare(dnsEndpoint: String)
    fun start(config: JSONObject, tunFd: Int)
    fun stop()
    fun probe(config: JSONObject, timeoutSeconds: Int, url: String): JSONObject
    fun isRunning(): Boolean
}

fun interface VpnEngineFactory {
    fun create(): VpnEngine
}
