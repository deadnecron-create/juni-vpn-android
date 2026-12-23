package app.junivpn

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Bundle
import android.os.Build
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val vpnPermissionRequest = 4107
    private val preferences by lazy { getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }

    private lateinit var status: TextView
    private lateinit var configInput: EditText
    private lateinit var vlessPanel: LinearLayout
    private lateinit var ikev2Panel: LinearLayout
    private lateinit var defaultTabCheck: CheckBox
    private lateinit var vlessTab: Button
    private lateinit var ikev2Tab: Button
    private lateinit var connectButton: Button
    private var vpnState: String = JuniVpnService.STATE_DISCONNECTED

    private val vpnStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != JuniVpnService.ACTION_STATUS) return
            val state = intent.getStringExtra(JuniVpnService.EXTRA_STATE)
                ?: JuniVpnService.STATE_DISCONNECTED
            val message = intent.getStringExtra(JuniVpnService.EXTRA_MESSAGE)
                ?: "VPN отключён"
            applyVpnState(state, message)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(13, 16, 23)
        window.navigationBarColor = Color.rgb(13, 16, 23)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 28, 24, 20)
            setBackgroundColor(Color.rgb(13, 16, 23))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "JUNI VPN"
            textSize = 27f
            letterSpacing = 0.18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeButton("⚙").apply {
            textSize = 22f
            minWidth = 48
            setPadding(0, 0, 0, 0)
            contentDescription = "Настройки"
            setOnClickListener { showSettingsDialog() }
        }, LinearLayout.LayoutParams(48, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(header, matchWrap())

        page.addView(TextView(this).apply {
            text = "ТВОЁ СОЕДИНЕНИЕ. ТВОИ ПРАВИЛА."
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(133, 147, 168))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }, matchWrap())

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        vlessTab = makeButton("VLESS + REALITY")
        ikev2Tab = makeButton("IKEv2 / IPsec")
        tabs.addView(vlessTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tabs.addView(ikev2Tab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        page.addView(tabs, matchWrap())

        defaultTabCheck = CheckBox(this).apply {
            text = "Показывать эту вкладку при запуске"
            textSize = 12f
            setTextColor(Color.rgb(190, 201, 216))
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(76, 151, 218))
            setPadding(0, 4, 0, 8)
        }
        page.addView(defaultTabCheck, matchWrap())

        status = TextView(this).apply {
            text = "VPN НЕ ПОДКЛЮЧЁН"
            textSize = 13f
            setTextColor(Color.rgb(255, 190, 90))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 12)
        }
        page.addView(status, matchWrap())

        val panels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        vlessPanel = createVlessPanel()
        ikev2Panel = createIkev2Panel()
        panels.addView(vlessPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        panels.addView(ikev2Panel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        page.addView(panels, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(page)

        // Android 15+ enforces edge-to-edge for targetSdk 35. Keep app content
        // inside the visible area instead of drawing under the status/navigation bars.
        page.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(
                24,
                28 + insets.systemWindowInsetTop,
                24,
                20 + insets.systemWindowInsetBottom
            )
            insets
        }
        page.requestApplyInsets()

        vlessTab.setOnClickListener { selectTab(TAB_VLESS, true) }
        ikev2Tab.setOnClickListener { selectTab(TAB_IKEV2, true) }
        defaultTabCheck.setOnCheckedChangeListener { _, checked ->
            if (checked) preferences.edit().putString(KEY_DEFAULT_TAB, selectedTab()).apply()
            else preferences.edit().remove(KEY_DEFAULT_TAB).apply()
        }

        val initialTab = preferences.getString(KEY_DEFAULT_TAB, TAB_VLESS) ?: TAB_VLESS
        selectTab(initialTab, false)
    }

    private fun createVlessPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val editorFrame = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(25, 31, 42))
        }
        val editorScroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        configInput = EditText(this).apply {
            hint = "Вставь сюда Xray JSON-конфигурацию"
            setHintTextColor(Color.rgb(105, 118, 137))
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.TOP
            minLines = 7
            setPadding(14, 14, 34, 30)
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        editorScroll.addView(configInput, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        editorFrame.addView(editorScroll, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        editorFrame.addView(TextView(this).apply {
            text = "↕ ЛИСТАЙ"
            textSize = 9f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(133, 147, 168))
            setBackgroundColor(Color.rgb(25, 31, 42))
            setPadding(6, 3, 6, 3)
        }, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ))
        panel.addView(editorFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        panel.addView(makeButton("ВСТАВИТЬ ИЗ БУФЕРА").apply {
            setOnClickListener { pasteClipboard() }
        }, buttonParams())
        panel.addView(makeButton("ПРОВЕРИТЬ КОНФИГУРАЦИЮ").apply {
            setOnClickListener { validateConfig() }
        }, buttonParams())
        connectButton = makeButton("ПОДКЛЮЧИТЬСЯ").apply {
            setOnClickListener {
                if (vpnState == JuniVpnService.STATE_CONNECTING ||
                    vpnState == JuniVpnService.STATE_CONNECTED ||
                    vpnState == JuniVpnService.STATE_STOPPING
                ) {
                    stopVpnService()
                } else {
                    requestVpnPermissionAndStart()
                }
            }
        }
        panel.addView(connectButton, buttonParams())
        return panel
    }

    private fun createIkev2Panel(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE

            addView(TextView(this@MainActivity).apply {
                text = "IKEv2 / IPsec"
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 8)
            }, matchWrap())

            addView(TextView(this@MainActivity).apply {
                text = "Подключение будет работать через системный VPN-механизм Android. Поддержка профиля и аутентификации сейчас в разработке."
                textSize = 12f
                setTextColor(Color.rgb(160, 174, 195))
                setPadding(0, 0, 0, 14)
            }, matchWrap())

            addView(makeField("Адрес сервера"))
            addView(makeField("Идентификатор сервера / Remote ID"))
            addView(makeField("Имя пользователя"))
            addView(makeField("Пароль", password = true))

            addView(TextView(this@MainActivity).apply {
                text = "Пока нельзя подключаться: сначала добавим безопасное хранение профиля, проверку сертификата сервера и системное подтверждение Android."
                textSize = 11f
                setTextColor(Color.rgb(255, 190, 90))
                setPadding(0, 12, 0, 0)
            }, matchWrap())
        }
    }

    private fun showSettingsDialog() {
        val input = EditText(this).apply {
            setText(preferences.getString(KEY_CONNECTIVITY_URL, DEFAULT_CONNECTIVITY_URL))
            hint = "https://ya.ru/"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(105, 118, 137))
            setPadding(18, 12, 18, 12)
            setSelection(text.length)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
            addView(TextView(this@MainActivity).apply {
                text = "Адрес используется для предварительной проверки доступности сервера через выбранный Xray outbound. Укажи HTTPS-адрес, который доступен из твоей сети."
                textSize = 12f
                setTextColor(Color.rgb(160, 174, 195))
                setPadding(0, 0, 0, 12)
            }, matchWrap())
            addView(input, matchWrap())
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setView(content)
            .setPositiveButton("СОХРАНИТЬ", null)
            .setNegativeButton("ОТМЕНА", null)
            .setNeutralButton("ПО УМОЛЧАНИЮ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                val uri = runCatching { java.net.URI(value) }.getOrNull()
                if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() ||
                    !uri.userInfo.isNullOrBlank()
                ) {
                    input.error = "Нужен корректный HTTPS-адрес"
                    return@setOnClickListener
                }
                preferences.edit().putString(KEY_CONNECTIVITY_URL, value).apply()
                Toast.makeText(this, "Адрес проверки сохранён", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                input.setText(DEFAULT_CONNECTIVITY_URL)
            }
        }
        dialog.show()
    }

    private fun makeField(hintText: String, password: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.rgb(105, 118, 137))
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            inputType = if (password) {
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                android.text.InputType.TYPE_CLASS_TEXT
            }
            setPadding(14, 8, 14, 8)
            setBackgroundColor(Color.rgb(25, 31, 42))
            layoutParams = buttonParams()
        }

    private fun selectTab(tab: String, userInitiated: Boolean) {
        val isVless = tab == TAB_VLESS
        vlessPanel.visibility = if (isVless) View.VISIBLE else View.GONE
        ikev2Panel.visibility = if (isVless) View.GONE else View.VISIBLE
        vlessTab.alpha = if (isVless) 1f else 0.55f
        ikev2Tab.alpha = if (isVless) 0.55f else 1f
        defaultTabCheck.setOnCheckedChangeListener(null)
        defaultTabCheck.isChecked = preferences.getString(KEY_DEFAULT_TAB, TAB_VLESS) == tab
        defaultTabCheck.setOnCheckedChangeListener { _, checked ->
            if (checked) preferences.edit().putString(KEY_DEFAULT_TAB, selectedTab()).apply()
            else preferences.edit().remove(KEY_DEFAULT_TAB).apply()
        }
        if (userInitiated && defaultTabCheck.isChecked) {
            preferences.edit().putString(KEY_DEFAULT_TAB, tab).apply()
        }
    }

    private fun selectedTab(): String =
        if (ikev2Panel.visibility == View.VISIBLE) TAB_IKEV2 else TAB_VLESS

    private fun requestVpnPermissionAndStart() {
        val raw = configInput.text.toString()
        try {
            XrayConfigValidator.validate(raw)
        } catch (error: Exception) {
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
        applyVpnState(JuniVpnService.STATE_CONNECTING, "Подготовка подключения…")
        startForegroundService(Intent(this, JuniVpnService::class.java).apply {
            action = JuniVpnService.ACTION_START
            putExtra(JuniVpnService.EXTRA_CONFIG, raw)
        })
    }

    private fun stopVpnService() {
        applyVpnState(JuniVpnService.STATE_STOPPING, "Останавливаем…")
        startService(Intent(this, JuniVpnService::class.java).setAction(JuniVpnService.ACTION_STOP))
    }

    private fun applyVpnState(state: String, message: String) {
        vpnState = state
        status.text = message
        status.setTextColor(
            if (state == JuniVpnService.STATE_ERROR) Color.rgb(255, 110, 110)
            else if (state == JuniVpnService.STATE_CONNECTED) Color.rgb(110, 210, 150)
            else Color.rgb(255, 190, 90)
        )
        connectButton.text = when (state) {
            JuniVpnService.STATE_CONNECTING, JuniVpnService.STATE_STOPPING -> "ОСТАНОВИТЬ"
            JuniVpnService.STATE_CONNECTED -> "ОТКЛЮЧИТЬ"
            else -> "ПОДКЛЮЧИТЬСЯ"
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(JuniVpnService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(vpnStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(vpnStatusReceiver, filter)
        }
    }

    override fun onPause() {
        runCatching { unregisterReceiver(vpnStatusReceiver) }
        super.onPause()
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
            XrayConfigValidator.validate(configInput.text.toString())
            status.text = "VLESS + REALITY ПРОВЕРЕН • НЕ ПОДКЛЮЧЕНО"
            status.setTextColor(Color.rgb(255, 190, 90))
            Toast.makeText(this, "Профиль VLESS + REALITY прошёл проверку", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка конфигурации: ${e.message}", Toast.LENGTH_LONG).show()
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
    ).apply { topMargin = 8 }

    companion object {
        private const val PREFERENCES = "juni_preferences"
        private const val KEY_DEFAULT_TAB = "default_protocol_tab"
        private const val KEY_CONNECTIVITY_URL = "connectivity_url"
        private const val DEFAULT_CONNECTIVITY_URL = "https://ya.ru/"
        private const val TAB_VLESS = "vless"
        private const val TAB_IKEV2 = "ikev2"
    }
}
