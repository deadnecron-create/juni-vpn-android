package app.junivpn.core

import android.util.Base64
import org.json.JSONObject

data class DecodedProfile(val name: String?, val configJson: String)

/** Each decoder owns one input representation; new formats can be registered without changing UI code. */
fun interface ProfilePayloadDecoder {
    fun decode(input: String): DecodedProfile?
}

class JsonProfileDecoder : ProfilePayloadDecoder {
    override fun decode(input: String): DecodedProfile? {
        val value = input.trim()
        if (!value.startsWith("{")) return null
        val root = JSONObject(value)
        if (root.optBoolean("juniProfile", false)) {
            val config = root.opt("config")
            val json = when (config) {
                is JSONObject -> config.toString()
                is String -> config
                else -> error("В экспортированном профиле отсутствует конфигурация")
            }
            return DecodedProfile(root.optString("profileName").takeIf(String::isNotBlank), json)
        }
        return DecodedProfile(null, root.toString())
    }
}

class Base64ProfileDecoder : ProfilePayloadDecoder {
    override fun decode(input: String): DecodedProfile? {
        val value = input.trim()
        if (value.startsWith("{")) return null
        val compact = value.filterNot(Char::isWhitespace)
        val bytes = runCatching { Base64.decode(compact, Base64.DEFAULT) }
            .recoverCatching { Base64.decode(compact, Base64.URL_SAFE or Base64.NO_WRAP) }
            .getOrThrow()
        val decoded = bytes.toString(Charsets.UTF_8).trim()
        require(decoded.startsWith("{")) { "Base64 не содержит JSON-конфигурацию" }
        return JsonProfileDecoder().decode(decoded)
            ?: error("Не удалось разобрать JSON-профиль")
    }
}

class ProfileCodec(
    private val decoders: List<ProfilePayloadDecoder> = listOf(
        JsonProfileDecoder(),
        Base64ProfileDecoder()
    )
) {
    fun decode(input: String): DecodedProfile {
        require(input.isNotBlank()) { "Конфигурация пуста" }
        return decoders.firstNotNullOfOrNull { it.decode(input) }
            ?: error("Формат профиля не поддерживается")
    }

    fun encodeJuniProfile(name: String, configJson: String): String =
        JSONObject()
            .put("juniProfile", true)
            .put("profileName", name)
            .put("config", JSONObject(configJson))
            .toString()

    fun encodeBase64(name: String, configJson: String): String =
        Base64.encodeToString(
            encodeJuniProfile(name, configJson).toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
}
