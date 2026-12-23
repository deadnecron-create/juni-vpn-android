package app.junivpn

import org.json.JSONObject

/**
 * Boundary around the upstream libXray gomobile API.
 *
 * The native AAR is pinned and fetched by CI. Reflection isolates generated
 * gomobile class names from the rest of the app until the runtime adapter is
 * verified against a device build.
 */
internal class LibXrayClient {
    private val apiClass by lazy {
        Class.forName("libXray.LibXray")
    }

    fun invoke(method: String, payload: JSONObject = JSONObject()): JSONObject {
        val request = JSONObject()
            .put("apiVersion", API_VERSION)
            .put("method", method)
            .put("payload", payload)

        val responseText = try {
            val invokeMethod = apiClass.getMethod("invoke", String::class.java)
            invokeMethod.invoke(null, request.toString()) as? String
        } catch (error: ReflectiveOperationException) {
            throw IllegalStateException(
                "Не удалось вызвать libXray. Проверь состав Android AAR.",
                error
            )
        } ?: throw IllegalStateException("libXray вернул пустой ответ")

        val response = try {
            JSONObject(responseText)
        } catch (error: Exception) {
            throw IllegalStateException("libXray вернул некорректный JSON", error)
        }

        if (!response.optBoolean("success", false)) {
            val message = response.optString("error").ifBlank {
                "Неизвестная ошибка libXray"
            }
            throw IllegalStateException(message)
        }
        return response
    }

    fun start(xrayJson: String): JSONObject = invoke(
        "runXray",
        JSONObject().put("xrayJson", xrayJson)
    )

    fun stop(): JSONObject = invoke("stopXray")

    fun state(): JSONObject = invoke("getXrayState")

    fun version(): JSONObject = invoke("xrayVersion")

    companion object {
        private const val API_VERSION = 3
    }
}
