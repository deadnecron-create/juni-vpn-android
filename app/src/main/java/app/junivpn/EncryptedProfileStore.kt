package app.junivpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class VlessProfile(
    val id: String,
    val name: String,
    val json: String
)

internal class EncryptedProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences("juni_encrypted_profiles", Context.MODE_PRIVATE)

    fun load(): List<VlessProfile> {
        val encoded = preferences.getString(KEY_DATA, null) ?: return emptyList()
        return try {
            val envelope = JSONObject(String(Base64.decode(encoded, Base64.NO_WRAP), Charsets.UTF_8))
            val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
            val ciphertext = Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            val clear = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            val array = JSONArray(clear)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    add(VlessProfile(item.getString("id"), item.getString("name"), item.getString("json")))
                }
            }
        } catch (_: Exception) {
            // Fail closed: never fall back to plaintext or silently overwrite unreadable data.
            throw IllegalStateException("Не удалось расшифровать сохранённые профили")
        }
    }

    fun save(profiles: List<VlessProfile>) {
        val array = JSONArray()
        profiles.forEach { profile ->
            array.put(JSONObject()
                .put("id", profile.id)
                .put("name", profile.name)
                .put("json", profile.json))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        val envelope = JSONObject()
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        check(preferences.edit().putString(KEY_DATA,
            Base64.encodeToString(envelope.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        ).commit()) { "Не удалось сохранить профили" }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    companion object {
        private const val KEY_DATA = "encrypted_payload"
        private const val KEY_ALIAS = "juni_vless_profiles_aes"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
    }
}

internal fun suggestedProfileName(json: String): String {
    val root = JSONObject(json)
    val outbounds = root.optJSONArray("outbounds") ?: return "Новый профиль"
    for (i in 0 until outbounds.length()) {
        val outbound = outbounds.optJSONObject(i) ?: continue
        if (outbound.optString("protocol") != "vless") continue
        val settings = outbound.optJSONObject("settings") ?: continue
        val legacyServer = settings.optJSONArray("vnext")?.optJSONObject(0)
        val address = settings.optString("address").ifBlank { legacyServer?.optString("address").orEmpty() }
        return address.takeIf { it.isNotBlank() } ?: "Новый профиль"
    }
    return "Новый профиль"
}
