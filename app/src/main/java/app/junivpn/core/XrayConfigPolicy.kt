package app.junivpn.core

import org.json.JSONObject

/**
 * Applies client-side transport policy without changing imported profile data on disk.
 * Vision's default flow intercepts UDP/443; the udp443 variant preserves QUIC.
 */
object XrayConfigPolicy {
    data class Result(val config: JSONObject, val changes: List<String>)

    fun forQuic(source: JSONObject): Result {
        val config = JSONObject(source.toString())
        val changes = mutableListOf<String>()
        val outbounds = config.optJSONArray("outbounds") ?: return Result(config, changes)

        for (index in 0 until outbounds.length()) {
            val outbound = outbounds.optJSONObject(index) ?: continue
            if (outbound.optString("protocol") != "vless") continue
            val settings = outbound.optJSONObject("settings") ?: continue

            when (settings.optString("flow")) {
                "xtls-rprx-vision" -> {
                    settings.put("flow", "xtls-rprx-vision-udp443")
                    changes += "${outbound.optString("tag", "vless")}: Vision UDP/443 interception disabled"
                }
            }

            val mux = settings.optJSONObject("multiplex")
            if (mux != null && mux.optString("xudpProxyUDP443", "reject") == "reject") {
                mux.put("xudpProxyUDP443", "skip")
                changes += "${outbound.optString("tag", "vless")}: QUIC bypasses Mux"
            }
        }
        return Result(config, changes)
    }
}
