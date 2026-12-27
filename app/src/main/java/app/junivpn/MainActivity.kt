            setSplitEnabled(splitEnabled)
            updateSplitStatus(splitEnabled)
            routingSection.visibility = if (splitEnabled) View.VISIBLE else View.GONE
        }
        content.addView(splitRow, matchWrap())
        // Keep the separator visible even when split tunneling is disabled.
        addSectionDivider(content)

        routingSection.addView(TextView(this).apply {
            text = "МЕТОД МАРШРУТИЗАЦИИ"
            textSize = 14f
            setTextColor(Color.rgb(160, 174, 195))
            setPadding(0, dp(22), 0, dp(12))
        }, matchWrap())

        val radioGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        val selectedMode = if (currentSplitMode() == SPLIT_VPN_SELECTED) SPLIT_VPN_SELECTED else SPLIT_BYPASS_SELECTED
        val modes = listOf(
            SPLIT_VPN_SELECTED to "Только выбранные приложения через VPN",
            SPLIT_BYPASS_SELECTED to "Все через VPN, кроме выбранных"
        )
        modes.forEach { (mode, label) ->
            val radio = android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 16f
                setTextColor(Color.WHITE)
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(126, 204, 195))
                isChecked = mode == selectedMode
                tag = mode
                setPadding(0, dp(10), 0, dp(10))
                minHeight = dp(52)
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
            if (vpnState == JuniVpnService.STATE_CONNECTED) {
                Toast.makeText(this, "Метод сохранён. Переподключи VPN, чтобы применить его.", Toast.LENGTH_LONG).show()
            }
        }
        routingSection.addView(radioGroup, matchWrap())
        addSectionDivider(routingSection, topSpaceDp = 12)

        val appsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18), 0, dp(18))
            isClickable = true
            isFocusable = true
            setOnClickListener { showApplicationPicker() }
        }