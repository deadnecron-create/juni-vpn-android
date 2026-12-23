package app.junivpn

import org.json.JSONObject

/**
 * Accept only the VLESS + REALITY profile currently supported by Juni.
 * Imported inbounds are replaced by the private Android TUN inbound at startup.
 */
object XrayConfigValidator {
    fun validate(json: String): JSONObject {
        val root = JSONObject(json)
        val outbounds = root.optJSONArray("outbounds")
            ?: error("В конфигурации отсутствует outbounds")
        require(outbounds.length() > 0) { "Список outbounds пуст" }

        var validVlessRealityFound = false
        for (index in 0 until outbounds.length()) {
            val outbound = outbounds.optJSONObject(index) ?: continue
            if (outbound.optString("protocol") != "vless") continue

            val settings = outbound.optJSONObject("settings") ?: continue
            val vnext = settings.optJSONArray("vnext") ?: continue
            if (vnext.length() == 0) continue
            val server = vnext.optJSONObject(0) ?: continue
            val address = server.optString("address")
            val port = server.optInt("port", 0)
            val users = server.optJSONArray("users") ?: continue
            if (address.isBlank() || port !in 1..65535 || users.length() == 0) continue

            val user = users.optJSONObject(0) ?: continue
            if (user.optString("id").isBlank()) continue
            if (user.optString("encryption") != "none") continue

            val stream = outbound.optJSONObject("streamSettings") ?: continue
            if (stream.optString("security") != "reality") continue
            val reality = stream.optJSONObject("realitySettings") ?: continue
            if (reality.optString("publicKey").isBlank()) continue
            if (reality.optString("serverName").isBlank()) continue
            if (reality.optString("shortId").isBlank()) continue
            if (reality.optString("fingerprint").isBlank()) continue

            validVlessRealityFound = true
            break
        }

        require(validVlessRealityFound) {
            "Не найден поддерживаемый VLESS + REALITY outbound (проверь address, port, id, publicKey, serverName, shortId и fingerprint)"
        }
        return root
    }
}
