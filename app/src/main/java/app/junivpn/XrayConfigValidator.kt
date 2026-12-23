package app.junivpn

import org.json.JSONObject

object XrayConfigValidator {
    fun validate(json: String): JSONObject {
        val root = JSONObject(json)
        require(root.has("outbounds")) { "Missing outbounds" }
        require(root.getJSONArray("outbounds").length() > 0) { "No outbounds configured" }
        return root
    }
}
