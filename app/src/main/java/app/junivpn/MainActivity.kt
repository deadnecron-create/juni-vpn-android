package app.junivpn

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ContentValues
import android.net.VpnService
import android.os.Environment
import android.provider.MediaStore
import android.os.Bundle
import android.os.Build
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import android.widget.Toast
import android.widget.Switch
import app.junivpn.core.ProfileCodec
import app.junivpn.core.VpnSettingsStore

class MainActivity : Activity() {
    private val vpnPermissionRequest = 4107
    private val notificationPermissionRequest = 4108
    private var pendingProfileJson: String? = null
    private var pendingBackupProfile: VlessProfile? = null
    private var pendingArchiveJson: String? = null
    private val preferences by lazy { getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }
    private val settingsStore by lazy { VpnSettingsStore(this) }
    private val profileStore by lazy { EncryptedProfileStore(this) }
    private val profiles = mutableListOf<VlessProfile>()
    private var selectedProfileId: String? = null
    private lateinit var profileList: LinearLayout
    private var profileStorageAvailable = true

    private lateinit var status: TextView
    private lateinit var splitStatus: TextView
    private lateinit var configInput: EditText
    private lateinit var vlessPanel: LinearLayout
    private lateinit var connectButton: Button
    private lateinit var diagnosticInput: EditText
    private var vpnState: String = JuniVpnService.STATE_DISCONNECTED
    private var applicationPickerOpening = false

    private val vpnStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == DiagnosticLog.ACTION_UPDATED) {
                if (diagnosticLogsEnabled()) refreshDiagnosticLog()
                return
            }
            if (intent?.action != JuniVpnService.ACTION_STATUS) return
            val state = intent.getStringExtra(JuniVpnService.EXTRA_STATE)
                ?: JuniVpnService.STATE_DISCONNECTED
            val message = intent.getStringExtra(JuniVpnService.EXTRA_MESSAGE)
                ?: "VPN отключён"
            applyVpnState(state, message)
        }
    }

    private fun isLightTheme(): Boolean =
        (preferences.getString(KEY_APP_THEME, THEME_DARK) ?: THEME_DARK) == THEME_LIGHT

    private fun themedColor(light: Int, dark: Int): Int = if (isLightTheme()) light else dark

    private fun primaryTextColor(): Int = themedColor(Color.rgb(30, 39, 52), Color.WHITE)
    private fun secondaryTextColor(): Int = themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195))
    private fun surfaceColor(): Int = themedColor(Color.rgb(255, 255, 255), Color.rgb(25, 31, 42))
    private fun pageColor(): Int = themedColor(Color.rgb(244, 247, 251), Color.rgb(13, 16, 23))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Do not show a previous app session when the UI is opened again.
        if (diagnosticLogsEnabled()) DiagnosticLog.clear(this)
        else DiagnosticLog.clear(this)
        window.statusBarColor = pageColor()
        window.navigationBarColor = pageColor()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (isLightTheme()) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (isLightTheme()) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 28, 24, 20)
            setBackgroundColor(pageColor())
        }

        val header = android.widget.FrameLayout(this)
        header.addView(android.widget.ImageView(this).apply {
            setImageResource(if (isLightTheme()) R.drawable.ic_juni_vpn_wordmark_light else R.drawable.ic_juni_vpn_wordmark)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "Juni VPN"
        }, android.widget.FrameLayout.LayoutParams(dp(300), dp(90), Gravity.CENTER))
        page.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

        page.addView(TextView(this).apply {
            text = "ТВОЁ СОЕДИНЕНИЕ. ТВОИ ПРАВИЛА."
            textSize = 14f
            letterSpacing = 0.08f
            setTextColor(themedColor(Color.rgb(45, 56, 72), Color.rgb(133, 147, 168)))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }, matchWrap())
        addSectionDivider(page, double = true, topSpaceDp = 2)

        status = TextView(this).apply {
            text = "ВЫБЕРИ ПРОФИЛЬ ДЛЯ ПОДКЛЮЧЕНИЯ"
            textSize = 16f
            setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 4)
        }
        page.addView(status, matchWrap())
        splitStatus = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        page.addView(splitStatus, matchWrap())
        addSectionDivider(page, topSpaceDp = 2)
        updateSplitStatusIndicator()
        vlessPanel = createVlessPanel()
        page.addView(vlessPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(pageColor())
            addView(page, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        val settingsButton = ImageButton(this).apply {
            setImageResource(if (isLightTheme()) R.drawable.ic_settings else R.drawable.ic_settings_outline)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                if (isLightTheme()) {
                    setColor(Color.rgb(111, 171, 231))
                    setStroke(dp(2), Color.rgb(88, 145, 204))
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), Color.rgb(111, 171, 231))
                }
            }
            contentDescription = "Настройки"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (isSelected) return@setOnClickListener
                isSelected = true
                animate().rotationBy(360f).setDuration(520L).withEndAction {
                    rotation = 0f
                    isSelected = false
                    showSettingsDialog()
                }.start()
            }
        }
        val settingsParams = android.widget.FrameLayout.LayoutParams(dp(64), dp(64), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(20)
            bottomMargin = dp(20)
        }
        root.addView(settingsButton, settingsParams)
        setContentView(root)

        // Android 15+ enforces edge-to-edge. Keep content and the floating
        // settings control clear of system bars.
        page.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(
                24,
                28 + insets.systemWindowInsetTop,
                24,
                dp(104) + insets.systemWindowInsetBottom
            )
            settingsParams.bottomMargin = dp(20) + insets.systemWindowInsetBottom
            settingsButton.layoutParams = settingsParams
            insets
        }
        page.requestApplyInsets()

        loadProfiles()
    }

    private fun createVlessPanel(): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        vlessPanel = panel
        connectButton = makeButton("ПОДКЛЮЧИТЬСЯ").apply {
            setOnClickListener {
                if (!isEnabled) return@setOnClickListener
                isEnabled = false
                val shouldStop = vpnState == JuniVpnService.STATE_CONNECTING ||
                    vpnState == JuniVpnService.STATE_CONNECTED ||
                    vpnState == JuniVpnService.STATE_STOPPING
                playConnectPulse {
                    isEnabled = true
                    if (shouldStop) stopVpnService() else requestVpnPermissionAndStart()
                }
            }
        }
        updateConnectButtonStyle()
        renderProfiles()
        return panel
    }

    private fun createConfigInput(): EditText = EditText(this).apply {
        hint = "Вставь Xray JSON или Base64-конфигурацию"
        setHintTextColor(themedColor(Color.rgb(76, 91, 109), Color.rgb(105, 118, 137))); setTextColor(primaryTextColor())
        textSize = 12f; gravity = Gravity.TOP; minLines = 7
        setPadding(14, 14, 34, 30); setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = true; scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    private fun decodeProfilePayload(raw: String): Pair<String?, String> {
        val decoded = ProfileCodec().decode(raw)
        return decoded.name to decoded.configJson
    }

    private fun decodeConfigInput(raw: String): String = ProfileCodec().decode(raw).configJson

    private fun createEditorFrame(input: EditText): View {
        val frame = android.widget.FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surfaceColor())
                setStroke(dp(1), themedColor(Color.rgb(164, 177, 193), Color.rgb(74, 88, 108)))
                cornerRadius = dp(10).toFloat()
            }
            clipToOutline = true
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(input, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        frame.addView(scroll, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(TextView(this).apply {
            text = "↕ ЛИСТАЙ"; textSize = 9f; letterSpacing = 0.08f
            setTextColor(themedColor(Color.rgb(66, 82, 102), Color.rgb(133, 147, 168))); setBackgroundColor(surfaceColor())
            setPadding(6, 3, 6, 3)
        }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
        return frame
    }

    private fun renderProfiles() {
        vlessPanel.removeAllViews()
        if (profiles.isEmpty()) {
            configInput = createConfigInput()
            vlessPanel.addView(createEditorFrame(configInput), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            vlessPanel.addView(makeButton("ВСТАВИТЬ ИЗ БУФЕРА").apply { setOnClickListener { pasteClipboard(configInput) } }, buttonParams())
            vlessPanel.addView(makeButton("СОХРАНИТЬ ПРОФИЛЬ").apply { setOnClickListener { saveNewProfile(configInput.text.toString()) } }, buttonParams())
            vlessPanel.addView(makeButton("ИМПОРТ ПРОФИЛЯ").apply {
                setOnClickListener { dialogRestoreProfileBackup() }
            }, buttonParams())
        } else {
            vlessPanel.addView(TextView(this).apply {
                text = "СОХРАНЁННЫЕ ПРОФИЛИ"
                textSize = 14f
                setTextColor(themedColor(Color.rgb(103, 118, 138), Color.rgb(133, 147, 168)))
                setPadding(0, dp(10), 0, dp(5))
            }, matchWrap())
            profileList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            profiles.forEachIndexed { index, profile ->
                val isDefault = preferences.getString(KEY_DEFAULT_PROFILE, null) == profile.id
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 5, 0, 5)
                }
                val profileFrame = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * resources.displayMetrics.density).toInt(), 0,
                        (12 * resources.displayMetrics.density).toInt(), 0)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(if (isDefault) themedColor(Color.rgb(232, 240, 249), Color.rgb(34, 48, 65)) else themedColor(Color.rgb(255, 255, 255), Color.rgb(20, 26, 36)))
                        cornerRadius = 10 * resources.displayMetrics.density
                        if (isDefault) setStroke((1.5f * resources.displayMetrics.density).toInt(), Color.rgb(112, 165, 235))
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { selectProfile(profile.id) }
                    setOnLongClickListener { showProfileActions(profile); true }
                }
                val name = TextView(this).apply {
                    text = profile.name
                    textSize = 18f
                    setTextColor(primaryTextColor())
                    setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0,
                        (14 * resources.displayMetrics.density).toInt())
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    isClickable = false
                    isLongClickable = false
                }
                profileFrame.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (isDefault) {
                    profileFrame.addView(TextView(this).apply {
                        text = "✓"
                        textSize = 22f
                        setTextColor(Color.rgb(126, 181, 255))
                        gravity = Gravity.CENTER
                        contentDescription = "Профиль по умолчанию"
                    }, LinearLayout.LayoutParams((30 * resources.displayMetrics.density).toInt(),
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                row.addView(profileFrame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(ImageButton(this).apply {
                    setImageResource(android.R.drawable.ic_menu_more)
                    scaleType = android.widget.ImageView.ScaleType.CENTER
                    setBackgroundColor(Color.TRANSPARENT)
                    contentDescription = "Действия с профилем"
                    setPadding((8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(),
                        (8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
                    setOnClickListener { showProfileActions(profile) }
                }, LinearLayout.LayoutParams((48 * resources.displayMetrics.density).toInt(),
                    (48 * resources.displayMetrics.density).toInt()))
                row.setOnLongClickListener { showProfileActions(profile); true }
                profileList.addView(row, matchWrap())
                if (index < profiles.lastIndex) {
                    profileList.addView(View(this).apply { setBackgroundColor(themedColor(Color.rgb(207, 216, 227), Color.rgb(67, 78, 94))) },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            (1 * resources.displayMetrics.density).toInt()))
                }
            }
            val rowHeight = (56 * resources.displayMetrics.density).toInt()
            val profileScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = profiles.size > 3
                addView(profileList, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            vlessPanel.addView(profileScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight * minOf(profiles.size, 3)))
            vlessPanel.addView(Button(this).apply {
                text = "+ ДОБАВИТЬ ПРОФИЛЬ"
                textSize = 18f
                isAllCaps = false
                setTextColor(themedColor(Color.rgb(42, 76, 112), Color.rgb(143, 183, 226)))
                setBackgroundColor(Color.TRANSPARENT)
                minHeight = dp(48)
                setOnClickListener { showAddProfileDialog() }
            }, buttonParams())
            addSectionDivider(vlessPanel, topSpaceDp = 8)
        }
        if (profiles.isNotEmpty() || vpnState != JuniVpnService.STATE_DISCONNECTED) {
            val connectContainer = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(8))
            }
            connectButton.textSize = 18f
            connectButton.minHeight = dp(62)
            val connectWidth = (resources.displayMetrics.widthPixels * 0.60f).toInt()
            val connectFrame = android.widget.FrameLayout(this)
            (connectButton.parent as? ViewGroup)?.removeView(connectButton)
            connectFrame.addView(connectButton, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            connectPulseOverlay = ConnectPulseOverlay(this).apply {
                isClickable = false
                isFocusable = false
            }
            connectFrame.addView(connectPulseOverlay, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            connectContainer.addView(
                connectFrame,
                LinearLayout.LayoutParams(connectWidth, dp(62))
            )
            vlessPanel.addView(connectContainer, matchWrap())
            connectButton.isEnabled = true
            connectButton.alpha = 1f
        }
        if (diagnosticLogsEnabled()) addDiagnosticPanel()
    }


    private var diagnosticExpanded = false

    private fun addDiagnosticPanel() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setPadding(0, 8, 0, 0)
        }

        val logContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (diagnosticExpanded) View.VISIBLE else View.GONE
        }
        logContent.addView(TextView(this).apply {
            text = "ДИАГНОСТИКА"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(themedColor(Color.rgb(103, 118, 138), Color.rgb(133, 147, 168)))
        }, matchWrap())

        diagnosticInput = EditText(this).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            isCursorVisible = false
            keyListener = null
            setTextIsSelectable(true)
            textSize = 9f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.TOP
            setTextColor(Color.rgb(190, 201, 216))
            setHintTextColor(themedColor(Color.rgb(119, 133, 151), Color.rgb(105, 118, 137)))
            hint = "Здесь появится журнал работы VPN"
            setPadding(10, 8, 10, 8)
            setBackgroundColor(themedColor(Color.rgb(255, 255, 255), Color.rgb(20, 26, 36)))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(diagnosticInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        logContent.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        logContent.addView(makeButton("СКОПИРОВАТЬ ЛОГ").apply {
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Juni VPN diagnostic log", DiagnosticLog.read(this@MainActivity)))
                Toast.makeText(this@MainActivity, "Лог скопирован", Toast.LENGTH_SHORT).show()
            }
        }, buttonParams())
        logContent.addView(makeButton("СОХРАНИТЬ ЛОГ В ФАЙЛ").apply {
            setOnClickListener { createDiagnosticLogDocument() }
        }, buttonParams())

        panel.addView(logContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val logToggle = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(themedColor(Color.rgb(103, 118, 138), Color.rgb(133, 147, 168)))
            setPadding(12, 8, 12, 4)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                diagnosticExpanded = !diagnosticExpanded
                logContent.visibility = if (diagnosticExpanded) View.VISIBLE else View.GONE
                text = if (diagnosticExpanded) "⌃⌃\nСКРЫТЬ ЛОГ" else "⌄⌄\nПОКАЗАТЬ ЛОГ"
                if (diagnosticExpanded) refreshDiagnosticLog()
            }
            text = "⌄⌄\nПОКАЗАТЬ ЛОГ"
        }
        panel.addView(logToggle, matchWrap())

        vlessPanel.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = (8 * resources.displayMetrics.density).toInt()
        })
        refreshDiagnosticLog()
    }

    private fun refreshDiagnosticLog() {
        if (!::diagnosticInput.isInitialized) return
        diagnosticInput.setText(DiagnosticLog.read(this))
        diagnosticInput.post { diagnosticInput.setSelection(diagnosticInput.text.length) }
    }

    private fun createDiagnosticLogDocument() {
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "juni-vpn-diagnostic-$timestamp.txt")
        }
        startActivityForResult(intent, diagnosticSaveRequest)
    }

    private fun diagnosticLogsEnabled(): Boolean =
        preferences.getBoolean(KEY_DIAGNOSTIC_LOGS, false)

    private fun addSectionDivider(parent: LinearLayout, double: Boolean = false, topSpaceDp: Int = 0) {
        val density = resources.displayMetrics.density
        if (topSpaceDp > 0) parent.addView(View(this), LinearLayout.LayoutParams(1, (topSpaceDp * density).toInt()))
        repeat(if (double) 2 else 1) {
            parent.addView(View(this).apply { setBackgroundColor(themedColor(Color.rgb(207, 216, 227), Color.rgb(67, 78, 94))) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * density).toInt()).apply {
                    topMargin = if (double && it == 1) (3 * density).toInt() else 0
                })
        }
    }


    private fun showStyledDialog(dialog: android.app.AlertDialog) {
        dialog.show()
        val density = resources.displayMetrics.density
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(themedColor(Color.rgb(255, 255, 255), Color.rgb(37, 44, 56)))
                cornerRadius = 22 * density
            })
            setLayout(
                (resources.displayMetrics.widthPixels * 0.92f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        dialog.findViewById<TextView>(android.R.id.title)?.setTextColor(primaryTextColor())
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(secondaryTextColor())
        listOf(
            android.app.AlertDialog.BUTTON_POSITIVE,
            android.app.AlertDialog.BUTTON_NEGATIVE,
            android.app.AlertDialog.BUTTON_NEUTRAL
        ).forEach { which ->
            dialog.getButton(which)?.setTextColor(themedColor(Color.rgb(49, 91, 134), Color.rgb(126, 181, 255)))
        }
    }

    private fun showSettingsDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(8))
        }

        content.addView(TextView(this).apply {
            text = "Настройки"
            textSize = 27f
            setTextColor(primaryTextColor())
            setPadding(0, 0, 0, dp(10))
        }, matchWrap())
        addSectionDivider(content, double = true)

        val routingSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentSplitMode() == SPLIT_OFF) View.GONE else View.VISIBLE
        }

        val splitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(22), 0, dp(20))
            isClickable = true
            isFocusable = true
        }
        val splitLabel = TextView(this).apply {
            text = "Раздельный VPN"
            textSize = 18f
            setTextColor(primaryTextColor())
        }
        splitRow.addView(splitLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val splitStatus = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        fun updateSplitStatus(enabled: Boolean) {
            splitStatus.text = if (enabled) "Включён" else "Выключен"
            splitStatus.setTextColor(Color.WHITE)
            splitStatus.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(
                    if (enabled) Color.rgb(91, 170, 112)
                    else themedColor(Color.rgb(91, 106, 124), Color.rgb(76, 88, 105))
                )
                setStroke(
                    dp(1),
                    if (enabled) Color.rgb(127, 195, 141)
                    else themedColor(Color.rgb(137, 151, 168), Color.rgb(99, 112, 130))
                )
                cornerRadius = 24 * density
            }
            splitRow.contentDescription = "Раздельный VPN: ${if (enabled) "включён" else "выключен"}. Нажмите, чтобы изменить."
        }
        var splitEnabled = currentSplitMode() != SPLIT_OFF
        updateSplitStatus(splitEnabled)
        splitRow.addView(splitStatus)
        splitRow.setOnClickListener {
            splitEnabled = !splitEnabled
            setSplitEnabled(splitEnabled)
            updateSplitStatus(splitEnabled)
            routingSection.visibility = if (splitEnabled) View.VISIBLE else View.GONE
        }
        content.addView(splitRow, matchWrap())
        routingSection.addView(TextView(this).apply {
            text = "МЕТОД МАРШРУТИЗАЦИИ"
            textSize = 14f
            setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
            setPadding(0, dp(6), 0, dp(3))
        }, matchWrap())

        val radioGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        val selectedMode = currentSplitMode().takeIf {
            it == SPLIT_VPN_SELECTED || it == SPLIT_BYPASS_SELECTED
        } ?: lastSplitMode()
        val modes = listOf(
            SPLIT_VPN_SELECTED to "Только выбранные приложения через VPN",
            SPLIT_BYPASS_SELECTED to "Все через VPN, кроме выбранных"
        )
        modes.forEach { (mode, label) ->
            val radio = android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 16f
                setTextColor(primaryTextColor())
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(126, 204, 195))
                isChecked = mode == selectedMode
                tag = mode
                setPadding(dp(4), dp(2), 0, dp(2))
                minHeight = dp(42)
            }
            radioGroup.addView(radio, android.widget.RadioGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        radioGroup.setOnCheckedChangeListener { group, checkedId ->
            val selected = group.findViewById<android.widget.RadioButton>(checkedId)?.tag as? String
                ?: return@setOnCheckedChangeListener
            preferences.edit()
                .putString(KEY_SPLIT_MODE, selected)
                .putString(KEY_SPLIT_LAST_MODE, selected)
                .apply()
            updateSplitStatusIndicator()
            if (vpnState == JuniVpnService.STATE_CONNECTED) {
                Toast.makeText(this, "Метод сохранён. Переподключи VPN, чтобы применить его.", Toast.LENGTH_LONG).show()
            }
        }
        routingSection.addView(radioGroup, matchWrap())

        val appsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), 0, dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { showApplicationPicker() }
        }
        appsRow.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_tune)
            imageTintList = android.content.res.ColorStateList.valueOf(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
            contentDescription = "Настроить приложения"
        }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(16) })
        appsRow.addView(TextView(this).apply {
            text = "Настроить приложения"
            textSize = 16f
            setTextColor(primaryTextColor())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        appsRow.addView(TextView(this).apply {
            text = "›"
            textSize = 32f
            setTextColor(themedColor(Color.rgb(103, 118, 138), Color.rgb(133, 147, 168)))
        })
        routingSection.addView(appsRow, matchWrap())
        content.addView(routingSection, matchWrap())

        // A single divider separates the routing section from appearance settings.
        addSectionDivider(content, topSpaceDp = 8)
        content.addView(TextView(this).apply {
            text = "ТЕМА ОФОРМЛЕНИЯ"
            textSize = 14f
            setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
            setPadding(0, dp(8), 0, dp(4))
        }, matchWrap())

        val themeGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.HORIZONTAL
            setPadding(dp(10), 0, 0, dp(4))
        }
        val savedTheme = preferences.getString(KEY_APP_THEME, THEME_DARK) ?: THEME_DARK
        listOf(THEME_DARK to "Тёмная", THEME_LIGHT to "Светлая").forEach { (theme, label) ->
            val radio = android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 16f
                setTextColor(primaryTextColor())
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(126, 204, 195))
                isChecked = savedTheme == theme
                tag = theme
                setPadding(dp(4), dp(2), dp(14), dp(2))
                minHeight = dp(42)
            }
            themeGroup.addView(radio, android.widget.RadioGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        themeGroup.setOnCheckedChangeListener { group, checkedId ->
            val selected = group.findViewById<android.widget.RadioButton>(checkedId)?.tag as? String
                ?: return@setOnCheckedChangeListener
            preferences.edit().putString(KEY_APP_THEME, selected).apply()
            recreate()
        }
        content.addView(themeGroup, matchWrap())
        addSectionDivider(content, topSpaceDp = 8)

        content.addView(makeButton("ГЛОБАЛЬНЫЕ НАСТРОЙКИ").apply {
            setOnClickListener { showAdvancedSettingsDialog() }
            setPadding(dp(8), dp(18), dp(8), dp(18))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })

        showStyledDialog(android.app.AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("ЗАКРЫТЬ", null)
            .create())
    }

    private fun showAdvancedSettingsDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun styledInput(value: String, hintText: String, inputTypeValue: Int) = EditText(this).apply {
            setText(value)
            hint = hintText
            setSingleLine(true)
            inputType = inputTypeValue
            setTextColor(primaryTextColor())
            setHintTextColor(themedColor(Color.rgb(119, 133, 151), Color.rgb(105, 118, 137)))
            textSize = 16f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surfaceColor())
                setStroke(dp(1), Color.rgb(74, 88, 108))
                cornerRadius = 12 * density
            }
        }
        val urlInput = styledInput(
            settingsStore.read().connectivityUrl,
            "https://google.com/",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        ).apply { setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195))) }
        val dnsInput = styledInput(
            settingsStore.read().dnsOverride,
            "1.1.1.1",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        )
        fun styleSettingsSwitch(toggle: Switch) {
            val states = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            )
            toggle.thumbTintList = android.content.res.ColorStateList(
                states,
                intArrayOf(Color.rgb(48, 132, 101), Color.rgb(105, 119, 137))
            )
            toggle.trackTintList = android.content.res.ColorStateList(
                states,
                intArrayOf(Color.rgb(139, 194, 168), Color.rgb(190, 199, 210))
            )
        }
        val logsSwitch = Switch(this).apply {
            isChecked = settingsStore.read().diagnosticsEnabled
            contentDescription = "Диагностические логи"
            styleSettingsSwitch(this)
        }
        val ipv6Switch = Switch(this).apply {
            isChecked = settingsStore.read().ipv6Enabled
            contentDescription = "IPv6 через VPN"
            styleSettingsSwitch(this)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(8))
        }
        content.addView(TextView(this).apply {
            text = "Глобальные настройки"
            textSize = 27f
            setTextColor(primaryTextColor())
            setPadding(0, 0, 0, dp(10))
        }, matchWrap())
        addSectionDivider(content, double = true)

        fun addField(title: String, description: String, input: EditText) {
            content.addView(TextView(this).apply {
                text = title
                textSize = 17f
                setTextColor(primaryTextColor())
                setPadding(0, dp(16), 0, dp(5))
            }, matchWrap())
            content.addView(TextView(this).apply {
                text = description
                textSize = 14f
                setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
                setPadding(0, 0, 0, dp(10))
            }, matchWrap())
            content.addView(input, matchWrap())
        }
        addField(
            "Адрес проверки соединения",
            "Используется для предварительной проверки доступности сервера через выбранный Xray outbound.",
            urlInput
        )
        addSectionDivider(content, topSpaceDp = 16)
        addField(
            "Переопределить DNS по умолчанию",
            "Оставь поле пустым, чтобы использовать 1.1.1.1.",
            dnsInput
        )
        addSectionDivider(content, topSpaceDp = 16)

        fun addSwitchRow(label: String, description: String? = null, toggle: Switch) {
            if (!description.isNullOrBlank()) {
                content.addView(TextView(this).apply {
                    text = description
                    textSize = 14f
                    setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
                    setPadding(0, dp(10), 0, dp(8))
                }, matchWrap())
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, dp(14))
                isClickable = true
                isFocusable = true
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 17f
                setTextColor(primaryTextColor())
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(toggle)
            row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
            content.addView(row, matchWrap())
        }
        addSwitchRow(
            "IPv6 через VPN",
            "Отключение IPv6 убирает IPv6-адрес и маршрут из VPN TUN. Изменение применяется при следующем подключении.",
            ipv6Switch
        )
        addSectionDivider(content)
        addSwitchRow("Диагностические логи", toggle = logsSwitch)
        addSectionDivider(content, topSpaceDp = 4)
        content.addView(makeButton("РЕЗЕРВНАЯ КОПИЯ ВСЕХ ПРОФИЛЕЙ").apply {
            setOnClickListener { createProfilesArchiveBackup() }
        }, buttonParams())
        content.addView(makeButton("ИМПОРТ АРХИВА ПРОФИЛЕЙ").apply {
            setOnClickListener { importProfilesArchive() }
        }, buttonParams())

        val scrollContent = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(content, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(scrollContent)
            .setPositiveButton("СОХРАНИТЬ", null)
            .setNegativeButton("ОТМЕНА", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = urlInput.text.toString().trim()
                val uri = runCatching { java.net.URI(url) }.getOrNull()
                if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() || !uri.userInfo.isNullOrBlank()) {
                    urlInput.error = "Нужен корректный HTTPS-адрес"
                    return@setOnClickListener
                }
                val dns = dnsInput.text.toString().trim()
                if (dns.isNotEmpty()) {
                    val validIp = if (dns.contains(":")) {
                        runCatching {
                            java.net.InetAddress.getByName(dns) is java.net.Inet6Address
                        }.getOrDefault(false)
                    } else {
                        val octets = dns.split(".")
                        octets.size == 4 && octets.all { part ->
                            part.isNotEmpty() && part.all(Char::isDigit) &&
                                part.toIntOrNull()?.let { it in 0..255 } == true
                        }
                    }
                    if (!validIp) {
                        dnsInput.error = "Укажи корректный IPv4- или IPv6-адрес"
                        return@setOnClickListener
                    }
                }
                if (!ipv6Switch.isChecked && dns.contains(":")) {
                    dnsInput.error = "При отключённом IPv6 укажи IPv4 DNS"
                    return@setOnClickListener
                }
                val oldLogsEnabled = diagnosticLogsEnabled()
                settingsStore.write(
                    app.junivpn.core.VpnSettings(
                        connectivityUrl = url,
                        dnsOverride = dns,
                        diagnosticsEnabled = logsSwitch.isChecked,
                        ipv6Enabled = ipv6Switch.isChecked
                    )
                )
                if (oldLogsEnabled != logsSwitch.isChecked) {
                    DiagnosticLog.clear(this)
                    recreate()
                }
                Toast.makeText(this, "Глобальные настройки сохранены", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        showStyledDialog(dialog)
    }

    private fun currentSplitMode(): String =
        preferences.getString(KEY_SPLIT_MODE, SPLIT_VPN_SELECTED) ?: SPLIT_VPN_SELECTED

    private fun lastSplitMode(): String =
        preferences.getString(KEY_SPLIT_LAST_MODE, SPLIT_VPN_SELECTED)
            ?.takeIf { it == SPLIT_BYPASS_SELECTED || it == SPLIT_VPN_SELECTED }
            ?: SPLIT_VPN_SELECTED

    private fun updateSplitStatusIndicator() {
        if (!::splitStatus.isInitialized) return
        when (currentSplitMode()) {
            SPLIT_VPN_SELECTED -> {
                splitStatus.text = "Раздельный VPN вкл. для выбранных приложений"
                splitStatus.setTextColor(themedColor(Color.rgb(65, 139, 108), Color.rgb(116, 190, 151)))
            }
            SPLIT_BYPASS_SELECTED -> {
                splitStatus.text = "Раздельный VPN выкл. для выбранных приложений"
                splitStatus.setTextColor(themedColor(Color.rgb(55, 133, 99), Color.rgb(110, 210, 150)))
            }
            else -> {
                splitStatus.text = "Раздельный VPN выкл."
                splitStatus.setTextColor(themedColor(Color.rgb(100, 116, 136), Color.rgb(160, 174, 195)))
            }
        }
    }

    private fun setSplitEnabled(enabled: Boolean) {
        val editor = preferences.edit()
        if (enabled) {
            val lastMode = lastSplitMode()
            editor.putString(KEY_SPLIT_MODE, lastMode)
                .putString(KEY_SPLIT_LAST_MODE, lastMode)
        } else {
            val current = currentSplitMode()
            if (current == SPLIT_BYPASS_SELECTED || current == SPLIT_VPN_SELECTED) {
                editor.putString(KEY_SPLIT_LAST_MODE, current)
            }
            editor.putString(KEY_SPLIT_MODE, SPLIT_OFF)
        }
        editor.apply()
        updateSplitStatusIndicator()
        if (vpnState == JuniVpnService.STATE_CONNECTED) {
            Toast.makeText(
                this,
                "Настройка сохранена. Переподключи VPN, чтобы применить изменения.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showSplitTunnelingDialog() {
        val values = arrayOf(SPLIT_VPN_SELECTED, SPLIT_BYPASS_SELECTED)
        val labels = arrayOf(
            "Только выбранные приложения через VPN",
            "Все через VPN, кроме выбранных"
        )
        val activeMode = if (currentSplitMode() == SPLIT_VPN_SELECTED) SPLIT_VPN_SELECTED else SPLIT_BYPASS_SELECTED
        val density = resources.displayMetrics.density
        val options = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
            setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), (8 * density).toInt())
        }
        values.indices.forEach { index ->
            options.addView(android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = labels[index]
                textSize = 14f
                setTextColor(primaryTextColor())
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(126, 204, 195))
                isChecked = values[index] == activeMode
                setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                tag = values[index]
            }, android.widget.RadioGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        options.setOnCheckedChangeListener { group, checkedId ->
            val selected = group.findViewById<android.widget.RadioButton>(checkedId)?.tag as? String
                ?: return@setOnCheckedChangeListener
            preferences.edit()
                .putString(KEY_SPLIT_MODE, selected)
                .putString(KEY_SPLIT_LAST_MODE, selected)
                .apply()
            updateSplitStatusIndicator()
            if (vpnState == JuniVpnService.STATE_CONNECTED) {
                Toast.makeText(this, "Метод сохранён. Переподключи VPN, чтобы применить его.", Toast.LENGTH_LONG).show()
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "Выбери метод маршрутизации:"
                textSize = 12f
                setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
                setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), 0)
            }, matchWrap())
            addView(options, matchWrap())
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Раздельный VPN")
            .setView(content)
            .setNeutralButton("ПРИЛОЖЕНИЯ", null)
            .setNegativeButton("ЗАКРЫТЬ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                showApplicationPicker()
            }
        }
        showStyledDialog(dialog)
    }

    private fun showApplicationPicker() {
        if (applicationPickerOpening) return
        val requestedMode = currentSplitMode().takeIf {
            it == SPLIT_BYPASS_SELECTED || it == SPLIT_VPN_SELECTED
        } ?: (preferences.getString(KEY_SPLIT_LAST_MODE, SPLIT_BYPASS_SELECTED) ?: SPLIT_BYPASS_SELECTED)
        val additions = SplitTunnelApps.pendingDefaultAdditions(preferences, requestedMode)
        if (additions.isNotEmpty()) {
            val modeTitle = if (requestedMode == SPLIT_BYPASS_SELECTED) "обхода VPN" else "VPN"
            val prompt = android.app.AlertDialog.Builder(this)
                .setTitle("Обновление списка приложений")
                .setMessage("Во встроенный список $modeTitle добавлено новых приложений: ${additions.size}. Дополнить твой список?")
                .setPositiveButton("ДОПОЛНИТЬ") { _, _ ->
                    SplitTunnelApps.reviewDefaultAdditions(preferences, requestedMode, accept = true)
                    showApplicationPicker()
                }
                .setNegativeButton("ПРОПУСТИТЬ") { _, _ ->
                    SplitTunnelApps.reviewDefaultAdditions(preferences, requestedMode, accept = false)
                    showApplicationPicker()
                }
                .create()
            showStyledDialog(prompt)
            return
        }
        applicationPickerOpening = true

        val density = resources.displayMetrics.density
        val contentContainer = android.widget.FrameLayout(this)
        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((24 * density).toInt(), (28 * density).toInt(), (24 * density).toInt(), (28 * density).toInt())
            addView(android.widget.ProgressBar(this@MainActivity), LinearLayout.LayoutParams(
                (40 * density).toInt(), (40 * density).toInt()
            ))
            addView(TextView(this@MainActivity).apply {
                text = "Загружаем приложения…"
                textSize = 13f
                setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
                gravity = Gravity.CENTER
                setPadding(0, (16 * density).toInt(), 0, 0)
            }, matchWrap())
        }
        contentContainer.addView(loading, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (180 * density).toInt()
        ))
        val titleView = TextView(this).apply {
            text = "Выбор приложений"
            textSize = 22f
            setTextColor(primaryTextColor())
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setCustomTitle(titleView)
            .setView(contentContainer)
            .setPositiveButton("ЗАКРЫТЬ", null)
            .create()
        dialog.setOnDismissListener { applicationPickerOpening = false }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
        }
        showStyledDialog(dialog)

        Thread({
            val installed = runCatching {
                val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                packageManager.queryIntentActivities(launchIntent, 0)
                    .mapNotNull { resolve ->
                        val info = resolve.activityInfo?.applicationInfo ?: return@mapNotNull null
                        // Include preinstalled/system apps too (for example, YouTube on some devices).
                        if (info.packageName == packageName) return@mapNotNull null
                        val label = runCatching { resolve.loadLabel(packageManager)?.toString() }
                            .getOrNull()?.takeIf { it.isNotBlank() } ?: info.packageName
                        val icon = runCatching { resolve.loadIcon(packageManager) }.getOrNull()
                        Triple(info.packageName, label, icon)
                    }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase(java.util.Locale.getDefault()) }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !dialog.isShowing) {
                    if (dialog.isShowing) dialog.dismiss()
                    return@runOnUiThread
                }
                val apps = installed.getOrElse {
                    dialog.dismiss()
                    Toast.makeText(this, "Не удалось загрузить список приложений", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (apps.isEmpty()) {
                    dialog.dismiss()
                    Toast.makeText(this, "Не удалось найти пользовательские приложения", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val pickerMode = currentSplitMode().takeIf { it == SPLIT_BYPASS_SELECTED || it == SPLIT_VPN_SELECTED }
                    ?: preferences.getString(KEY_SPLIT_LAST_MODE, SPLIT_BYPASS_SELECTED)
                    ?: SPLIT_BYPASS_SELECTED
                val selectedPackages = SplitTunnelApps.getSelection(preferences, pickerMode).toMutableSet()
                val pickerContent = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), (4 * density).toInt())
                }
                val search = EditText(this).apply {
                    hint = "Поиск приложений"
                    textSize = 14f
                    setSingleLine(true)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                    setTextColor(primaryTextColor())
                    setHintTextColor(themedColor(Color.rgb(66, 82, 102), Color.rgb(133, 147, 168)))
                    setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(themedColor(Color.rgb(255, 255, 255), Color.rgb(30, 37, 49)))
                        cornerRadius = 10 * density
                        setStroke((1 * density).toInt(), Color.rgb(76, 89, 106))
                    }
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    isFocusable = true
                    isFocusableInTouchMode = true
                    showSoftInputOnFocus = true
                    setOnClickListener {
                        requestFocus()
                        post {
                            (getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                                as android.view.inputmethod.InputMethodManager)
                                .showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                }
                val selectionCounter = TextView(this).apply {
                    textSize = 12f
                    setTextColor(themedColor(Color.rgb(91, 105, 124), Color.rgb(160, 174, 195)))
                    setPadding((2 * density).toInt(), (8 * density).toInt(), 0, (2 * density).toInt())
                    text = "Выбрано: ${selectedPackages.size}"
                }
                pickerContent.addView(selectionCounter, matchWrap())
                pickerContent.addView(search, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                fun addHeaderDivider(bottomMarginDp: Int, topMarginDp: Int = 10) {
                    pickerContent.addView(View(this).apply {
                        setBackgroundColor(Color.rgb(76, 89, 106))
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (1 * density).toInt()
                    ).apply {
                        topMargin = (topMarginDp * density).toInt()
                        bottomMargin = (bottomMarginDp * density).toInt()
                    })
                }
                addHeaderDivider(2)
                addHeaderDivider(4, topMarginDp = 2)

                val list = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
                }
                val searchableRows = mutableListOf<Pair<String, View>>()
                apps.forEachIndexed { index, (packageId, label, icon) ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding((10 * density).toInt(), (8 * density).toInt(),
                            (10 * density).toInt(), (8 * density).toInt())
                    }
                    lateinit var selectedMark: TextView
                    fun updateSelectionVisual() {
                        row.background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(if (selectedPackages.contains(packageId)) themedColor(Color.rgb(232, 240, 249), Color.rgb(34, 48, 65)) else Color.TRANSPARENT)
                            cornerRadius = 10 * density
                            if (selectedPackages.contains(packageId)) {
                                setStroke((1.5f * density).toInt(), Color.rgb(112, 165, 235))
                            }
                        }
                    }
                    fun toggleSelection() {
                        if (!selectedPackages.add(packageId)) selectedPackages.remove(packageId)
                        SplitTunnelApps.saveSelection(preferences, pickerMode, selectedPackages.toSet())
                        updateSelectionVisual()
                        selectionCounter.text = "Выбрано: ${selectedPackages.size}"
                        selectedMark.text = if (selectedPackages.contains(packageId)) "✓" else ""
                        selectedMark.contentDescription = if (selectedPackages.contains(packageId)) "Выбрано" else "Не выбрано"
                        row.contentDescription = if (selectedPackages.contains(packageId)) "$label, выбрано" else "$label, не выбрано"
                    }
                    updateSelectionVisual()
                    row.isClickable = true
                    row.isFocusable = true
                    row.setOnClickListener { toggleSelection() }
                    row.addView(android.widget.ImageView(this).apply {
                        if (icon != null) setImageDrawable(icon)
                        else setImageResource(android.R.drawable.sym_def_app_icon)
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    }, LinearLayout.LayoutParams((36 * density).toInt(), (36 * density).toInt()))
                    val labels = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding((12 * density).toInt(), 0, (4 * density).toInt(), 0)
                    }
                    labels.addView(TextView(this).apply {
                        text = label
                        textSize = 13f
                        setTextColor(primaryTextColor())
                    }, matchWrap())
                    labels.addView(TextView(this).apply {
                        text = packageId
                        textSize = 9f
                        setTextColor(themedColor(Color.rgb(103, 118, 138), Color.rgb(133, 147, 168)))
                    }, matchWrap())
                    row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    selectedMark = TextView(this).apply {
                        text = if (selectedPackages.contains(packageId)) "✓" else ""
                        textSize = 23f
                        setTextColor(Color.rgb(126, 181, 255))
                        gravity = Gravity.CENTER
                        contentDescription = if (selectedPackages.contains(packageId)) "Выбрано" else "Не выбрано"
                    }
                    row.addView(selectedMark, LinearLayout.LayoutParams((34 * density).toInt(), (42 * density).toInt()))
                    row.contentDescription = if (selectedPackages.contains(packageId)) {
                        "$label, выбрано"
                    } else {
                        "$label, не выбрано"
                    }
                    val rowContainer = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(row, matchWrap())
                        if (index < apps.lastIndex) {
                            addView(View(this@MainActivity).apply {
                                setBackgroundColor(themedColor(Color.rgb(207, 216, 227), Color.rgb(67, 78, 94)))
                            }, LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, (1 * density).toInt()
                            ).apply {
                                leftMargin = (48 * density).toInt()
                                rightMargin = (8 * density).toInt()
                            })
                        }
                    }
                    list.addView(rowContainer, matchWrap())
                    searchableRows.add("$label $packageId" to rowContainer)
                }
                val scroll = ScrollView(this).apply {
                    isFillViewport = true
                    addView(list, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                pickerContent.addView(scroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                ))
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                        val query = text?.toString()?.trim()?.lowercase(java.util.Locale.getDefault()).orEmpty()
                        searchableRows.forEach { (searchText, view) ->
                            view.visibility = if (searchText.lowercase(java.util.Locale.getDefault()).contains(query)) View.VISIBLE else View.GONE
                        }
                    }
                    override fun afterTextChanged(editable: android.text.Editable?) = Unit
                })
                contentContainer.removeAllViews()
                val maxHeight = (resources.displayMetrics.heightPixels * 0.65f).toInt()
                contentContainer.addView(pickerContent, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, maxHeight
                ))
                contentContainer.requestLayout()
                dialog.window?.apply {
                    // The dialog was initially shown with a loading view, before the EditText existed.
                    // Clear this flag so the late-added editor is allowed to connect to the IME.
                    clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                    setSoftInputMode(
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    )
                }
                search.requestFocus()
                search.post {
                    search.requestFocus()
                    val inputMethodManager = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                        as android.view.inputmethod.InputMethodManager
                    inputMethodManager.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_FORCED)
                }
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (vpnState == JuniVpnService.STATE_CONNECTED) {
                        Toast.makeText(this, "Список сохранён. Переподключи VPN, чтобы применить изменения.", Toast.LENGTH_LONG).show()
                    }
                    dialog.dismiss()
                }
            }
        }, "AppPickerLoader").start()
    }

    private fun makeField(hintText: String, password: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(themedColor(Color.rgb(119, 133, 151), Color.rgb(105, 118, 137)))
            setTextColor(primaryTextColor())
            textSize = 13f
            setSingleLine(true)
            inputType = if (password) {
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                android.text.InputType.TYPE_CLASS_TEXT
            }
            setPadding(14, 8, 14, 8)
            setBackgroundColor(surfaceColor())
            layoutParams = buttonParams()
        }

    private fun requestVpnPermissionAndStart() {
        val profile = profiles.firstOrNull { it.id == selectedProfileId }
        if (profile == null) { Toast.makeText(this, "Сначала добавь профиль", Toast.LENGTH_SHORT).show(); return }
        try { XrayConfigValidator.validate(profile.json) }
        catch (error: Exception) { Toast.makeText(this, "Профиль некорректен: " + error.message, Toast.LENGTH_LONG).show(); return }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            pendingProfileJson = profile.json
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), notificationPermissionRequest)
            return
        }
        continueVpnPermissionAndStart(profile.json)
    }

    private fun continueVpnPermissionAndStart(raw: String) {
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            pendingProfileJson = raw
            startActivityForResult(permissionIntent, vpnPermissionRequest)
        } else {
            startVpnService(raw)
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != notificationPermissionRequest) return
        val raw = pendingProfileJson
        pendingProfileJson = null
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED && raw != null) {
            continueVpnPermissionAndStart(raw)
        } else {
            Toast.makeText(this, "Для уведомления о работе VPN разреши уведомления Juni VPN в настройках приложения", Toast.LENGTH_LONG).show()
            android.app.AlertDialog.Builder(this)
                .setTitle("Нужны уведомления")
                .setMessage("Без разрешения Android может не показывать уведомление VPN в шторке. Разреши уведомления Juni VPN в настройках приложения.")
                .setPositiveButton("ОТКРЫТЬ НАСТРОЙКИ") { _, _ ->
                    val settingsIntent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.parse("package:$packageName")
                    }
                    startActivity(settingsIntent)
                }
                .setNegativeButton("ПОЗЖЕ", null)
                .create().also { showStyledDialog(it) }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == vpnPermissionRequest) {
            val raw = pendingProfileJson
            pendingProfileJson = null
            if (resultCode == RESULT_OK && raw != null) startVpnService(raw)
            else status.text = "РАЗРЕШЕНИЕ VPN НЕ ПОЛУЧЕНО"
        } else if (requestCode == profileBackupRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val profile = pendingBackupProfile
            pendingBackupProfile = null
            if (profile != null) {
                runCatching {
                    val backup = ProfileCodec().encodeJuniProfile(profile.name, profile.json)
                    contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(backup) }
                        ?: error("Не удалось открыть файл для записи")
                }.onSuccess {
                    Toast.makeText(this, "Резервная копия профиля сохранена", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    Toast.makeText(this, "Ошибка создания копии: " + (error.message ?: "ошибка записи"), Toast.LENGTH_LONG).show()
                }
            }
        } else if (requestCode == profileRestoreRequest && resultCode == RESULT_OK) {
            data?.data?.let(::restoreProfileBackup)
        } else if (requestCode == profileArchiveSaveRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val archive = pendingArchiveJson
            pendingArchiveJson = null
            if (archive != null) {
                runCatching {
                    contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(archive)
                    } ?: error("Не удалось открыть архив для записи")
                }.onSuccess {
                    Toast.makeText(this, "Архив профилей сохранён", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    Toast.makeText(this, "Ошибка сохранения архива: " + (error.message ?: "ошибка записи"), Toast.LENGTH_LONG).show()
                }
            }
        } else if (requestCode == profileArchiveRestoreRequest && resultCode == RESULT_OK) {
            data?.data?.let(::restoreProfilesArchive)
        } else if (requestCode == diagnosticSaveRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openOutputStream(uri, "w")?.use { it.write(DiagnosticLog.read(this).toByteArray(Charsets.UTF_8)) }
                    ?: error("Не удалось открыть файл для записи")
            }.onSuccess {
                Toast.makeText(this, "Диагностический лог сохранён", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this, "Ошибка сохранения: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startVpnService(raw: String) {
        applyVpnState(JuniVpnService.STATE_CONNECTING, "Подготовка подключения…")
        val server = extractServerAddress(raw)
        val serviceIntent = Intent(this, JuniVpnService::class.java).apply {
            action = JuniVpnService.ACTION_START
            putExtra(JuniVpnService.EXTRA_CONFIG, raw)
            putExtra(JuniVpnService.EXTRA_SERVER, server)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
        else startService(serviceIntent)
    }

    private fun extractServerAddress(raw: String): String {
        return runCatching {
            val root = org.json.JSONObject(raw)
            val outbounds = root.optJSONArray("outbounds") ?: return@runCatching "Сервер не определён"
            val outbound = (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }
                .firstOrNull { it.optString("tag") == "proxy" }
                ?: (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }
                    .firstOrNull { it.optString("protocol") == "vless" }
            val settings = outbound?.optJSONObject("settings") ?: return@runCatching "Сервер не определён"
            val vnext = settings.optJSONArray("vnext")?.optJSONObject(0)
            val servers = settings.optJSONArray("servers")?.optJSONObject(0)
            vnext?.optString("address")?.takeIf { it.isNotBlank() }
                ?: servers?.optString("address")?.takeIf { it.isNotBlank() }
                ?: "Сервер не определён"
        }.getOrDefault("Сервер не определён")
    }

    private fun stopVpnService() {
        applyVpnState(JuniVpnService.STATE_STOPPING, "Останавливаем…")
        startService(Intent(this, JuniVpnService::class.java).setAction(JuniVpnService.ACTION_STOP))
    }

    private fun applyVpnState(state: String, message: String) {
        vpnState = state
        updateSplitStatusIndicator()
        status.text = message
        status.setTextColor(
            if (state == JuniVpnService.STATE_ERROR) themedColor(Color.rgb(177, 65, 75), Color.rgb(255, 110, 110))
            else if (state == JuniVpnService.STATE_CONNECTED) themedColor(Color.rgb(65, 139, 108), Color.rgb(110, 210, 150))
            else themedColor(Color.rgb(157, 104, 35), Color.rgb(255, 190, 90))
        )
        connectButton.text = when (state) {
            JuniVpnService.STATE_CONNECTING, JuniVpnService.STATE_STOPPING -> "ОСТАНОВИТЬ"
            JuniVpnService.STATE_CONNECTED -> "ОТКЛЮЧИТЬ"
            else -> "ПОДКЛЮЧИТЬСЯ"
        }
        updateConnectButtonStyle()
    }

    private var connectPulseOverlay: ConnectPulseOverlay? = null

    private fun playConnectPulse(onFinished: () -> Unit) {
        connectPulseOverlay?.play(
            if (vpnState == JuniVpnService.STATE_CONNECTING ||
                vpnState == JuniVpnService.STATE_CONNECTED ||
                vpnState == JuniVpnService.STATE_STOPPING
            ) Color.rgb(243, 160, 160) else Color.rgb(164, 223, 175),
            onFinished
        ) ?: onFinished()
    }

    private inner class ConnectPulseOverlay(context: android.content.Context) : View(context) {
        private val pulsePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var progress = 0f
        private var pulseColor = Color.WHITE
        private var animator: android.animation.ValueAnimator? = null

        fun setPulseColor(color: Int) {
            if (animator?.isRunning != true) pulseColor = color
        }

        fun play(color: Int, onFinished: () -> Unit) {
            if (animator?.isRunning == true) return
            pulseColor = color
            progress = 0f
            animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 720L
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        progress = 0f
                        invalidate()
                        onFinished()
                    }
                })
                start()
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            if (progress <= 0f || progress >= 1f) return
            val save = canvas.save()
            val radius = dp(12).toFloat() + width.coerceAtLeast(height) * 0.82f * progress
            val bounds = android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat())
            val clip = android.graphics.Path().apply {
                addRoundRect(bounds, dp(10).toFloat(), dp(10).toFloat(), android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(clip)
            pulsePaint.shader = android.graphics.RadialGradient(
                width / 2f, height / 2f, radius,
                intArrayOf(
                    Color.argb((105 * (1f - progress * 0.55f)).toInt(), Color.red(pulseColor), Color.green(pulseColor), Color.blue(pulseColor)),
                    Color.argb((58 * (1f - progress)).toInt(), Color.red(pulseColor), Color.green(pulseColor), Color.blue(pulseColor)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.58f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(bounds, dp(10).toFloat(), dp(10).toFloat(), pulsePaint)
            pulsePaint.shader = null
            canvas.restoreToCount(save)
        }
    }

    private fun updateConnectButtonStyle() {
        val disconnecting = vpnState == JuniVpnService.STATE_CONNECTING ||
            vpnState == JuniVpnService.STATE_CONNECTED ||
            vpnState == JuniVpnService.STATE_STOPPING
        val fill = if (disconnecting) {
            themedColor(Color.rgb(217, 111, 112), Color.rgb(112, 62, 72))
        } else {
            themedColor(Color.rgb(91, 170, 112), Color.rgb(54, 105, 83))
        }
        val stroke = if (disconnecting) {
            themedColor(Color.rgb(232, 149, 149), Color.rgb(161, 103, 113))
        } else {
            themedColor(Color.rgb(127, 195, 141), Color.rgb(91, 145, 116))
        }
        connectPulseOverlay?.setPulseColor(
            if (disconnecting) {
                themedColor(Color.rgb(243, 160, 160), Color.rgb(224, 112, 128))
            } else {
                themedColor(Color.rgb(164, 223, 175), Color.rgb(125, 238, 184))
            }
        )
        connectButton.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }
        connectButton.setTextColor(Color.rgb(239, 244, 247))
        connectButton.elevation = 0f
    }

    override fun onResume() {
        super.onResume()
        val savedState = preferences.getString("vpn_last_state", JuniVpnService.STATE_DISCONNECTED)
            ?: JuniVpnService.STATE_DISCONNECTED
        val savedMessage = preferences.getString("vpn_last_message", "VPN отключён") ?: "VPN отключён"
        val savedAt = preferences.getLong("vpn_last_state_at", 0L)
        val restoredState = if (
            savedState == JuniVpnService.STATE_CONNECTING &&
            System.currentTimeMillis() - savedAt > 120_000L
        ) JuniVpnService.STATE_DISCONNECTED else savedState
        applyVpnState(restoredState, if (restoredState == JuniVpnService.STATE_DISCONNECTED && savedState != restoredState) {
            "Состояние подключения устарело"
        } else savedMessage)
        val filter = IntentFilter(JuniVpnService.ACTION_STATUS).apply {
            if (diagnosticLogsEnabled()) addAction(DiagnosticLog.ACTION_UPDATED)
        }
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

    override fun onDestroy() {
        if (isFinishing && diagnosticLogsEnabled()) DiagnosticLog.clear(this)
        super.onDestroy()
    }


    private fun loadProfiles() {
        try {
            profiles.clear(); profiles.addAll(profileStore.load())
            val preferred = preferences.getString(KEY_DEFAULT_PROFILE, null)
            selectedProfileId = profiles.firstOrNull { it.id == preferred }?.id ?: profiles.firstOrNull()?.id
            if (preferred == null && selectedProfileId != null) preferences.edit().putString(KEY_DEFAULT_PROFILE, selectedProfileId).apply()
            renderProfiles()
        } catch (error: Exception) {
            profileStorageAvailable = false
            Toast.makeText(this, error.message ?: "Ошибка чтения профилей", Toast.LENGTH_LONG).show()
        }
    }

    private fun selectProfile(id: String) {
        if (profiles.none { it.id == id }) return
        selectedProfileId = id
        preferences.edit().putString(KEY_DEFAULT_PROFILE, id).apply()
        renderProfiles()
    }

    private fun showAddProfileDialog() {
        if (!profileStorageAvailable) { Toast.makeText(this, "Хранилище профилей недоступно", Toast.LENGTH_LONG).show(); return }
        lateinit var dialog: android.app.AlertDialog
        val input = createConfigInput()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply {
                text = "Новый профиль"
                textSize = 23f
                typeface = android.graphics.Typeface.DEFAULT
                setTextColor(primaryTextColor())
                setPadding(0, dp(4), 0, dp(16))
            }, matchWrap())
            addView(createEditorFrame(input), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)))
            addView(makeButton("ВСТАВИТЬ ИЗ БУФЕРА").apply { setOnClickListener { pasteClipboard(input) } }, buttonParams())
            addView(makeButton("ИМПОРТ ПРОФИЛЯ...").apply {
                setOnClickListener {
                    // Close the editor before launching the system picker. Keeping the
                    // editor dialog attached while another activity is opened can leave
                    // its views in a stale window hierarchy when the import dialog appears.
                    dialog.dismiss()
                    dialogRestoreProfileBackup()
                }
            }, buttonParams())
        }
        dialog = android.app.AlertDialog.Builder(this).setView(content)
            .setNegativeButton("ОТМЕНА", null).setPositiveButton("СОХРАНИТЬ", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                saveNewProfile(input.text.toString()) { dialog.dismiss() }
            }
        }
        showStyledDialog(dialog)
    }

    private fun saveNewProfile(raw: String, afterSave: (() -> Unit)? = null) {
        val config = try { decodeConfigInput(raw) } catch (error: Exception) {
            Toast.makeText(this, error.message ?: "Не удалось декодировать конфигурацию", Toast.LENGTH_LONG).show()
            return
        }
        if (!profileStorageAvailable) { Toast.makeText(this, "Хранилище профилей недоступно. Данные не будут перезаписаны.", Toast.LENGTH_LONG).show(); return }
        try {
            XrayConfigValidator.validate(config)
            val duplicate = findDuplicateProfile(config)
            if (duplicate != null) {
                confirmProfileUpdate(duplicate, config, afterSave)
                return
            }
            val suggestedName = decodeProfilePayload(raw).first ?: runCatching { suggestedProfileName(config) }.getOrDefault("Новый профиль")
            val input = EditText(this).apply {
                setText(suggestedName)
                setSingleLine(true)
                setSelection(text.length)
                setTextColor(primaryTextColor())
                setHintTextColor(secondaryTextColor())
                textSize = 16f
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surfaceColor())
                    setStroke(dp(1), themedColor(Color.rgb(111, 145, 181), Color.rgb(74, 88, 108)))
                    cornerRadius = dp(10).toFloat()
                }
            }
            val titleView = TextView(this).apply {
                text = "Имя профиля"
                textSize = 22f
                setTextColor(primaryTextColor())
                setPadding(dp(24), dp(18), dp(24), dp(4))
            }
            val inputContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(8))
                addView(input, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
            android.app.AlertDialog.Builder(this).setCustomTitle(titleView)
                .setMessage("Предложенное имя можно изменить.")
                .setView(inputContainer)
                .setPositiveButton("СОХРАНИТЬ") { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isBlank()) { Toast.makeText(this, "Имя профиля не может быть пустым", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                    val previousProfiles = profiles.toList()
                    val profile = VlessProfile(java.util.UUID.randomUUID().toString(), name, config)
                    profiles.add(profile)
                    try {
                        profileStore.save(profiles)
                        selectedProfileId = profile.id
                        val savedDefaultId = preferences.getString(KEY_DEFAULT_PROFILE, null)
                        if (profiles.none { it.id == savedDefaultId }) {
                            preferences.edit().putString(KEY_DEFAULT_PROFILE, profile.id).apply()
                        }
                        renderProfiles()
                        Toast.makeText(this, "Профиль сохранён", Toast.LENGTH_SHORT).show()
                        afterSave?.invoke()
                    } catch (error: Exception) {
                        profiles.clear(); profiles.addAll(previousProfiles); profileStorageAvailable = false; renderProfiles()
                        Toast.makeText(this, error.message ?: "Не удалось сохранить профиль. Хранилище отключено до перезапуска.", Toast.LENGTH_LONG).show()
                    }
                }.setNegativeButton("ОТМЕНА", null).create().also { showStyledDialog(it) }
        } catch (error: Exception) {
            Toast.makeText(this, "Некорректный профиль: " + (error.message ?: "неизвестная ошибка"), Toast.LENGTH_LONG).show()
        }
    }

    private fun showProfileActions(profile: VlessProfile) {
        val density = resources.displayMetrics.density
        val isDefault = preferences.getString(KEY_DEFAULT_PROFILE, null) == profile.id
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (10 * density).toInt(),
                (20 * density).toInt(), (10 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themedColor(Color.rgb(255, 255, 255), Color.rgb(37, 44, 56)))
                cornerRadius = 22 * density
            }
        }

        fun divider(topMarginDp: Int = 0, bottomMarginDp: Int = 0) {
            content.addView(View(this).apply { setBackgroundColor(Color.rgb(76, 89, 106)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    (1 * density).toInt()).apply {
                    topMargin = (topMarginDp * density).toInt()
                    bottomMargin = (bottomMarginDp * density).toInt()
                })
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (20 * density).toInt(),
                (16 * density).toInt(), (4 * density).toInt())
        }
        val headerTitle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle.addView(TextView(this).apply {
            text = "Профиль"
            textSize = 17f
            setTextColor(primaryTextColor())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (isDefault) {
            headerTitle.addView(android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_profile_default)
                setColorFilter(Color.rgb(126, 181, 255))
                contentDescription = "Профиль по умолчанию"
            }, LinearLayout.LayoutParams((30 * density).toInt(), (30 * density).toInt()))
        }
        header.addView(headerTitle, matchWrap())
        header.addView(TextView(this).apply {
            text = profile.name
            textSize = 28f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(primaryTextColor())
            setPadding(0, (2 * density).toInt(), 0, 0)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, matchWrap())
        content.addView(header, matchWrap())

        // The agreed header separator is a pair of parallel rules.
        divider(bottomMarginDp = 2)
        divider(bottomMarginDp = 4)

        lateinit var dialog: android.app.AlertDialog

        fun action(
            label: String,
            icon: Int,
            destructive: Boolean = false,
            disabled: Boolean = false,
            onClick: () -> Unit
        ) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = !disabled
                isFocusable = !disabled
                alpha = if (disabled) 0.48f else 1f
                setPadding((18 * density).toInt(), (18 * density).toInt(),
                    (12 * density).toInt(), (18 * density).toInt())
                if (!disabled) {
                    setOnClickListener {
                        dialog.dismiss()
                        onClick()
                    }
                }
            }
            item.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(
                    when {
                        disabled -> themedColor(Color.rgb(132, 141, 153), Color.rgb(132, 141, 153))
                        destructive -> themedColor(Color.rgb(198, 72, 79), Color.rgb(226, 126, 126))
                        else -> themedColor(Color.rgb(91, 125, 160), Color.rgb(174, 194, 216))
                    }
                )
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams((30 * density).toInt(), (30 * density).toInt()))
            item.addView(TextView(this).apply {
                text = label
                textSize = 18f
                setTextColor(
                    when {
                        disabled -> themedColor(Color.rgb(132, 141, 153), Color.rgb(132, 141, 153))
                        destructive -> themedColor(Color.rgb(184, 55, 64), Color.rgb(226, 126, 126))
                        else -> primaryTextColor()
                    }
                )
                setPadding((18 * density).toInt(), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            content.addView(item, matchWrap())
        }

        action("Экспорт", android.R.drawable.ic_menu_share) { exportProfileBase64(profile) }
        divider()
        action("Резервная копия", android.R.drawable.ic_menu_save) { createProfileBackup(profile) }
        divider()
        action("Переименовать", android.R.drawable.ic_menu_edit) { renameProfile(profile) { updated -> showProfileActions(updated) } }
        divider()
        val profileInUse = isProfileInUse(profile)
        action(
            if (profileInUse) "Редактировать конфигурацию (подключен)" else "Редактировать конфигурацию",
            android.R.drawable.ic_menu_manage,
            disabled = profileInUse
        ) { editProfileConfig(profile) }
        divider()
        action(
            if (profileInUse) "Удалить (подключен)" else "Удалить",
            android.R.drawable.ic_menu_delete,
            destructive = !profileInUse,
            disabled = profileInUse
        ) { deleteProfile(profile) }

        dialog = android.app.AlertDialog.Builder(this).setView(content).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        showStyledDialog(dialog)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun exportProfileBase64(profile: VlessProfile) {
        val encoded = ProfileCodec().encodeBase64(profile.name, profile.json)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("${profile.name} · Base64", encoded))
        Toast.makeText(this, "Конфигурация ${profile.name} скопирована в Base64", Toast.LENGTH_LONG).show()
    }
    private fun createProfileBackup(profile: VlessProfile) {
        val fileName = "JuniVPN-" + profile.name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_") + ".jvpn"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var backupUri: android.net.Uri? = null
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/JuniVPN"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Не удалось создать файл резервной копии")
                backupUri = uri
                val backup = ProfileCodec().encodeJuniProfile(profile.name, profile.json)
                contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(backup)
                } ?: error("Не удалось открыть файл для записи")
                val completed = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(uri, completed, null, null)
            }.onSuccess {
                Toast.makeText(
                    this,
                    "Резервная копия сохранена в Загрузки/JuniVPN",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                backupUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                Toast.makeText(
                    this,
                    "Ошибка создания копии: " + (error.message ?: "ошибка записи"),
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        // Android 9 and earlier: let the system document picker choose a destination.
        pendingBackupProfile = profile
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        startActivityForResult(intent, profileBackupRequest)
    }

    private fun createProfilesArchiveBackup() {
        if (profiles.isEmpty()) {
            Toast.makeText(this, "Нет профилей для резервного копирования", Toast.LENGTH_SHORT).show()
            return
        }
        val archive = org.json.JSONObject().apply {
            put("format", "junivpn-profile-archive")
            put("version", 1)
            put("profiles", org.json.JSONArray().apply {
                profiles.forEach { profile ->
                    put(org.json.JSONObject().apply {
                        put("name", profile.name)
                        put("config", profile.json)
                    })
                }
            })
        }.toString(2)
        val fileName = "JuniVPN-profiles-" +
            java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) +
            ".jvpa"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var archiveUri: android.net.Uri? = null
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/JuniVPN")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Не удалось создать архив")
                archiveUri = uri
                contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(archive)
                } ?: error("Не удалось открыть архив для записи")
                contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
            }.onSuccess {
                Toast.makeText(this, "Архив сохранён в Загрузки/JuniVPN", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                archiveUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                Toast.makeText(this, "Ошибка создания архива: " + (error.message ?: "ошибка записи"), Toast.LENGTH_LONG).show()
            }
        } else {
            pendingArchiveJson = archive
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, fileName)
            }
            startActivityForResult(intent, profileArchiveSaveRequest)
        }
    }

    private fun importProfilesArchive() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
            putExtra(
                android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:Download/JuniVPN"
                )
            )
        }
        startActivityForResult(intent, profileArchiveRestoreRequest)
    }

    private fun restoreProfilesArchive(uri: android.net.Uri) {
        if (!profileStorageAvailable) {
            Toast.makeText(this, "Хранилище профилей недоступно", Toast.LENGTH_LONG).show()
            return
        }
        runCatching {
            val payload = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("Не удалось прочитать архив")
            val archive = org.json.JSONObject(payload)
            require(archive.optString("format") == "junivpn-profile-archive") { "Неизвестный формат архива" }
            require(archive.optInt("version", -1) == 1) { "Неподдерживаемая версия архива" }
            val items = archive.optJSONArray("profiles") ?: error("В архиве нет списка профилей")
            val existing = profiles.map { canonicalJson(it.json) }.toMutableSet()
            val imported = mutableListOf<VlessProfile>()
            var duplicates = 0
            var invalid = 0
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index)
                val config = item?.optString("config")?.takeIf { it.isNotBlank() }
                if (config == null) {
                    invalid++
                    continue
                }
                val validConfig = runCatching {
                    val decoded = decodeConfigInput(config)
                    XrayConfigValidator.validate(decoded)
                    decoded
                }.getOrNull()
                if (validConfig == null) {
                    invalid++
                    continue
                }
                val canonical = runCatching { canonicalJson(validConfig) }.getOrNull()
                if (canonical == null) {
                    invalid++
                    continue
                }
                if (!existing.add(canonical)) {
                    duplicates++
                    continue
                }
                val name = item?.optString("name").orEmpty().trim().ifBlank {
                    runCatching { suggestedProfileName(validConfig) }.getOrDefault("Импортированный профиль")
                }
                imported.add(VlessProfile(java.util.UUID.randomUUID().toString(), name, validConfig))
            }
            if (imported.isNotEmpty()) {
                val previousProfiles = profiles.toList()
                profiles.addAll(imported)
                if (!persistProfiles(previousProfiles)) return
                if (preferences.getString(KEY_DEFAULT_PROFILE, null) == null) {
                    preferences.edit().putString(KEY_DEFAULT_PROFILE, imported.first().id).apply()
                    selectedProfileId = imported.first().id
                    renderProfiles()
                }
            }
            Toast.makeText(
                this,
                "Импорт завершён. Добавлено: ${imported.size}, дубликатов: $duplicates, некорректных: $invalid",
                Toast.LENGTH_LONG
            ).show()
        }.onFailure { error ->
            Toast.makeText(this, "Не удалось импортировать архив: " + (error.message ?: "ошибка чтения"), Toast.LENGTH_LONG).show()
        }
    }

    private fun dialogRestoreProfileBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
            // Open the app's conventional backup folder first. If it is missing or empty,
            // the system picker still lets the user browse to another location.
            putExtra(
                android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:Download/JuniVPN"
                )
            )
        }
        startActivityForResult(intent, profileRestoreRequest)
    }

    private fun restoreProfileBackup(uri: android.net.Uri) {
        runCatching {
            val payload = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("Не удалось прочитать резервную копию")
            saveNewProfile(payload)
        }.onFailure { error ->
            Toast.makeText(this, "Не удалось восстановить профиль: " + (error.message ?: "ошибка чтения"), Toast.LENGTH_LONG).show()
        }
    }

    private fun renameProfile(profile: VlessProfile, afterRename: ((VlessProfile) -> Unit)? = null) {
        val input = EditText(this).apply {
            setText(profile.name)
            setSingleLine(true)
            setSelection(text.length)
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            textSize = 16f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surfaceColor())
                setStroke(dp(1), themedColor(Color.rgb(111, 145, 181), Color.rgb(74, 88, 108)))
                cornerRadius = dp(10).toFloat()
            }
        }
        val titleView = TextView(this).apply {
            text = "Переименовать профиль"
            textSize = 22f
            setTextColor(primaryTextColor())
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        val inputContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
            addView(input, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = android.app.AlertDialog.Builder(this).setCustomTitle(titleView).setView(inputContainer)
            .setPositiveButton("СОХРАНИТЬ", null)
            .setNegativeButton("ОТМЕНА", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    input.error = "Имя профиля не может быть пустым"
                    return@setOnClickListener
                }
                val index = profiles.indexOfFirst { it.id == profile.id }
                if (index < 0) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val previousProfiles = profiles.toList()
                val updated = profile.copy(name = name)
                profiles[index] = updated
                if (persistProfiles(previousProfiles)) {
                    dialog.dismiss()
                    afterRename?.invoke(updated)
                }
            }
        }
        showStyledDialog(dialog)
    }

    private fun isProfileInUse(profile: VlessProfile): Boolean =
        profile.id == selectedProfileId &&
            vpnState in setOf(
                JuniVpnService.STATE_CONNECTING,
                JuniVpnService.STATE_CONNECTED,
                JuniVpnService.STATE_STOPPING
            )

    private fun editProfileConfig(profile: VlessProfile) {
        if (isProfileInUse(profile)) {
            Toast.makeText(this, "Нельзя редактировать профиль, пока он используется VPN", Toast.LENGTH_SHORT).show()
            return
        }
        if (!profileStorageAvailable) { Toast.makeText(this, "Хранилище профилей недоступно", Toast.LENGTH_LONG).show(); return }
        val input = createConfigInput()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(createEditorFrame(input), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)
            ))
            addView(makeButton("ВСТАВИТЬ ИЗ БУФЕРА").apply {
                setOnClickListener { pasteClipboard(input) }
            }, buttonParams())
        }
        val titleView = TextView(this).apply {
            text = "Новая конфигурация: " + profile.name
            textSize = 22f
            setTextColor(primaryTextColor())
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        val dialog = android.app.AlertDialog.Builder(this).setCustomTitle(titleView).setView(content)
            .setNegativeButton("ОТМЕНА", null).setPositiveButton("СОХРАНИТЬ", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                updateProfileConfig(profile, input.text.toString()) { dialog.dismiss() }
            }
        }
        showStyledDialog(dialog)
    }

    private fun updateProfileConfig(profile: VlessProfile, raw: String, afterSave: (() -> Unit)? = null) {
        if (isProfileInUse(profile)) {
            Toast.makeText(this, "Нельзя редактировать профиль, пока он используется VPN", Toast.LENGTH_SHORT).show()
            return
        }
        val config = try { decodeConfigInput(raw) } catch (error: Exception) {
            Toast.makeText(this, error.message ?: "Не удалось декодировать конфигурацию", Toast.LENGTH_LONG).show()
            return
        }
        if (!profileStorageAvailable) { Toast.makeText(this, "Хранилище профилей недоступно", Toast.LENGTH_LONG).show(); return }
        try {
            XrayConfigValidator.validate(config)
            if (canonicalJson(profile.json) == canonicalJson(config)) {
                Toast.makeText(this, "Конфигурация не изменилась", Toast.LENGTH_SHORT).show()
                return
            }
            val duplicate = findDuplicateProfile(config, excludeId = profile.id)
            if (duplicate != null) {
                confirmProfileUpdate(duplicate, raw, afterSave)
                return
            }
            val previousProfiles = profiles.toList()
            val index = profiles.indexOfFirst { it.id == profile.id }
            if (index < 0) return
            profiles[index] = profile.copy(json = config)
            if (persistProfiles(previousProfiles)) {
                Toast.makeText(this, "Конфигурация профиля обновлена", Toast.LENGTH_SHORT).show()
                afterSave?.invoke()
            }
        } catch (error: Exception) {
            Toast.makeText(this, "Некорректная конфигурация: " + (error.message ?: "неизвестная ошибка"), Toast.LENGTH_LONG).show()
        }
    }

    private fun findDuplicateProfile(raw: String, excludeId: String? = null): VlessProfile? {
        val candidate = canonicalJson(raw)
        return profiles.firstOrNull { it.id != excludeId && canonicalJson(it.json) == candidate }
    }

    private fun confirmProfileUpdate(profile: VlessProfile, raw: String, afterSave: (() -> Unit)? = null) {
        val titleView = TextView(this).apply {
            text = "Конфигурация уже существует"
            textSize = 22f
            setTextColor(primaryTextColor())
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        android.app.AlertDialog.Builder(this)
            .setCustomTitle(titleView)
            .setMessage("Такая конфигурация уже сохранена в профиле «" + profile.name + "». Обновить этот профиль?")
            .setPositiveButton("ОБНОВИТЬ") { _, _ ->
                if (isProfileInUse(profile)) {
                    Toast.makeText(this, "Нельзя редактировать профиль, пока он используется VPN", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val previousProfiles = profiles.toList()
                val index = profiles.indexOfFirst { it.id == profile.id }
                if (index >= 0) {
                    profiles[index] = profile.copy(json = raw)
                    if (persistProfiles(previousProfiles)) {
                        selectedProfileId = profile.id
                        renderProfiles()
                        Toast.makeText(this, "Профиль «" + profile.name + "» обновлён", Toast.LENGTH_SHORT).show()
                        afterSave?.invoke()
                    }
                }
            }
            .setNegativeButton("ОТМЕНА", null)
            .create().also { showStyledDialog(it) }
    }

    private fun canonicalJson(raw: String): String {
        val value = org.json.JSONTokener(raw).nextValue()
        fun normalize(item: Any?): Any? = when (item) {
            is org.json.JSONObject -> org.json.JSONObject().apply {
                item.keys().asSequence().toList().sorted().forEach { key -> put(key, normalize(item.get(key))) }
            }
            is org.json.JSONArray -> org.json.JSONArray().apply {
                for (i in 0 until item.length()) put(normalize(item.get(i)))
            }
            else -> item
        }
        return normalize(value).toString()
    }

    private fun deleteProfile(profile: VlessProfile) {
        val profileInUse = isProfileInUse(profile)
        if (profileInUse) {
            Toast.makeText(this, "Нельзя удалить профиль, пока он используется VPN", Toast.LENGTH_SHORT).show()
            return
        }

        val titleView = TextView(this).apply {
            text = "Удалить профиль?"
            textSize = 22f
            setTextColor(primaryTextColor())
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        android.app.AlertDialog.Builder(this)
            .setCustomTitle(titleView)
            .setMessage("Профиль «" + profile.name + "» будет удалён с устройства. Это действие нельзя отменить.")
            .setPositiveButton("УДАЛИТЬ") { _, _ ->
                val previousProfiles = profiles.toList()
                val wasDefault = preferences.getString(KEY_DEFAULT_PROFILE, null) == profile.id
                profiles.removeAll { it.id == profile.id }
                if (selectedProfileId == profile.id) selectedProfileId = profiles.firstOrNull()?.id
                if (persistProfiles(previousProfiles) && wasDefault) {
                    preferences.edit().remove(KEY_DEFAULT_PROFILE).apply()
                    selectedProfileId?.let { preferences.edit().putString(KEY_DEFAULT_PROFILE, it).apply() }
                }
            }
            .setNegativeButton("ОТМЕНА", null)
            .create()
            .also { showStyledDialog(it) }
    }

    private fun persistProfiles(previousProfiles: List<VlessProfile>): Boolean {
        if (!profileStorageAvailable) return false
        return try { profileStore.save(profiles); renderProfiles(); true }
        catch (error: Exception) {
            profiles.clear(); profiles.addAll(previousProfiles); profileStorageAvailable = false; renderProfiles()
            Toast.makeText(this, error.message ?: "Ошибка сохранения. Хранилище отключено до перезапуска.", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun pasteClipboard(target: EditText) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrBlank()) Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
        else target.setText(text)
    }

    private fun makeButton(label: String) = Button(this).apply {
        text = label
        textSize = 12f
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(themedColor(Color.rgb(111, 171, 231), Color.rgb(42, 76, 112)))
            cornerRadius = dp(10).toFloat()
        }
        isAllCaps = false
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun buttonParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = 8 }

    companion object {
        private const val diagnosticSaveRequest = 4109
        private const val profileBackupRequest = 4110
        private const val profileRestoreRequest = 4111
        private const val profileArchiveSaveRequest = 4112
        private const val profileArchiveRestoreRequest = 4113
        private const val PREFERENCES = "juni_preferences"
        private const val KEY_DEFAULT_TAB = "default_protocol_tab"
        private const val KEY_DEFAULT_PROFILE = "default_vless_profile"
        private const val KEY_CONNECTIVITY_URL = "connectivity_url"
        private const val KEY_DNS_OVERRIDE = "dns_override"
        private const val KEY_DIAGNOSTIC_LOGS = "diagnostic_logs_enabled"
        private const val KEY_APP_THEME = "app_theme"
        private const val THEME_DARK = "dark"
        private const val THEME_LIGHT = "light"
        private const val KEY_SPLIT_MODE = "split_tunnel_mode"
        private const val KEY_SPLIT_LAST_MODE = "split_tunnel_last_mode"
        private const val SPLIT_OFF = "off"
        private const val SPLIT_BYPASS_SELECTED = "bypass_selected"
        private const val SPLIT_VPN_SELECTED = "vpn_selected"
        private const val DEFAULT_CONNECTIVITY_URL = "https://google.com/"
        private const val TAB_VLESS = "vless"
        private const val TAB_IKEV2 = "ikev2"
    }
}
