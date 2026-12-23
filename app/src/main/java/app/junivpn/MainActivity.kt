package app.junivpn

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Toast
import org.json.JSONObject

class MainActivity : Activity() {
    private val vpnPermissionRequest = 4107

    private lateinit var status: TextView
    private lateinit var configInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(13, 16, 23)
        window.navigationBarColor = Color.rgb(13, 16, 23)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 42, 24, 24)
            setBackgroundColor(Color.rgb(13, 16, 23))
        }

        val title = TextView(this).apply {
            text = "JUNI VPN"
            textSize = 27f
            letterSpacing = 0.18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        page.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "ТВОЁ СОЕДИНЕНИЕ. ТВОИ ПРАВИЛА."
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(133, 147, 168))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 28)
        }
        page.addView(subtitle, matchWrap())

        status = TextView(this).apply {
            text = "ДВИЖОК НЕ ПОДКЛЮЧЁН"
            textSize = 13f
            setTextColor(Color.rgb(255, 190, 90))
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        page.addView(status, matchWrap())

        configInput = EditText(this).apply {
            hint = "Вставь сюда Xray JSON-конфигурацию"
            setHintTextColor(Color.rgb(105, 118, 137))
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.TOP
            minLines = 7
            setPadding(14, 14, 14, 14)
            setBackgroundColor(Color.rgb(25, 31, 42))
        }
        page.addView(configInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val paste = makeButton("ВСТАВИТЬ ИЗ БУФЕРА")
        paste.setOnClickListener { pasteClipboard() }
        page.addView(paste, buttonParams())

        val validate = makeButton("ПРОВЕРИТЬ КОНФИГУРАЦИЮ")
        validate.setOnClickListener { validateConfig() }
        page.addView(validate, buttonParams())

        val connect = makeButton("ПОДКЛЮЧИТЬСЯ")
        connect.setOnClickListener { requestVpnPermissionAndStart() }
        page.addView(connect, buttonParams())

        val note = TextView(this).apply {
            text = "Версия 0.3.0 • тестовая сборка интерфейса"
            textSize = 10f
            setTextColor(Color.rgb(91, 103, 121))
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 0)
        }
        page.addView(note, matchWrap())
        setContentView(page)
    }

    private fun requestVpnPermissionAndStart() {
        val raw = configInput.text.toString()
        try { XrayConfigValidator.validate(raw) } catch (error: Exception) {
            Toast.makeText(this, "Сначала проверь конфигурацию: " + error.message, Toast.LENGTH_LONG).show()
            return
        }
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) startActivityForResult(permissionIntent, vpnPermissionRequest)
        else startVpnService(raw)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == vpnPermissionRequest) {
            if (resultCode == RESULT_OK) startVpnService(configInput.text.toString())
            else status.text = "РАЗРЕШЕНИЕ VPN НЕ ПОЛУЧЕНО"
        }
    }

    private fun startVpnService(raw: String) {
        startForegroundService(Intent(this, JuniVpnService::class.java).apply {
            action = JuniVpnService.ACTION_START
            putExtra(JuniVpnService.EXTRA_CONFIG, raw)
        })
        status.text = "ЗАПУСК ТУННЕЛЯ..."
        status.setTextColor(Color.rgb(255, 190, 90))
    }

    private fun pasteClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
        } else {
            configInput.setText(text)
        }
    }

    private fun validateConfig() {
        try {
            val root = JSONObject(configInput.text.toString())
            require(root.has("outbounds")) { "В JSON отсутствует outbounds" }
            require(root.getJSONArray("outbounds").length() > 0) { "Список outbounds пуст" }
            status.text = "JSON ПРОВЕРЕН • ДВИЖОК НЕ ПОДКЛЮЧЁН"
            status.setTextColor(Color.rgb(255, 190, 90))
            Toast.makeText(this, "Структура JSON выглядит корректно", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка JSON: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun makeButton(label: String) = Button(this).apply {
        text = label
        textSize = 12f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(42, 76, 112))
        isAllCaps = false
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun buttonParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = 10 }
}
