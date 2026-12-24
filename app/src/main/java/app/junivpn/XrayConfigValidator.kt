package app.junivpn

import org.json.JSONObject

/**
 * Accept only the VLESS + REALITY profile currently supported by Juni.
 * Imported inbounds are replaced by the private Android TUN inbound at startup.
 *
 * Xray 26.12.22 removed the legacy VLESS settings.vnext format. Normalize
 * existing profiles to the flat outbound format before validation and startup.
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
            normalizeLegacyVlessSettings(settings)

            val address = settings.optString("address")
            val port = settings.optInt("port", 0)
            if (address.isBlank() || port !in 1..65535) continue
            if (settings.optString("id").isBlank()) continue
            if (settings.optString("encryption") != "none") continue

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

    /**
     * Converts the legacy settings.vnext[0].users[0] structure to the flat
     * VLESS outbound settings accepted by current Xray releases.
     *
     * Xray's flat VLESS outbound represents one server and one user. Refuse
     * ambiguous multi-server/multi-user legacy configs rather than silently
     * discarding credentials or routing data.
     */
    private fun normalizeLegacyVlessSettings(settings: JSONObject) {
        val vnext = settings.optJSONArray("vnext") ?: return
        require(vnext.length() == 1) {
            "Устаревший VLESS settings.vnext поддерживает только один сервер"
        }

        val server = vnext.optJSONObject(0)
            ?: error("Некорректная структура VLESS settings.vnext")
        val users = server.optJSONArray("users")
            ?: error("В VLESS settings.vnext отсутствует users")
        require(users.length() == 1) {
            "Устаревший VLESS settings.vnext поддерживает только одного пользователя"
        }
        val user = users.optJSONObject(0)
            ?: error("Некорректная структура VLESS users")

        val flat = JSONObject()

        // Keep settings-level options, then overlay the selected server and user.
        val settingsKeys = settings.keys()
        while (settingsKeys.hasNext()) {
            val key = settingsKeys.next()
            if (key != "vnext") flat.put(key, settings.get(key))
        }

        val serverKeys = server.keys()
        while (serverKeys.hasNext()) {
            val key = serverKeys.next()
            if (key != "users") flat.put(key, server.get(key))
        }

        val userKeys = user.keys()
        while (userKeys.hasNext()) {
            val key = userKeys.next()
            flat.put(key, user.get(key))
        }

        settings.keys().asSequence().toList().forEach(settings::remove)
        val flatKeys = flat.keys()
        while (flatKeys.hasNext()) {
            val key = flatKeys.next()
            settings.put(key, flat.get(key))
        }
    }
}
