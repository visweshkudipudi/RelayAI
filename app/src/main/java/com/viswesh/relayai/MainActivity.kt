package com.viswesh.relayai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var overlayBadge: TextView
    private lateinit var a11yBadge: TextView
    private lateinit var notifBadge: TextView
    private lateinit var captureMetaText: TextView
    private lateinit var capturePreviewText: TextView
    private lateinit var pasteStatusText: TextView
    private lateinit var appsContainer: LinearLayout
    private lateinit var geminiKeyInput: EditText
    private lateinit var geminiModelInput: EditText
    private lateinit var groqKeyInput: EditText
    private lateinit var groqModelInput: EditText
    private lateinit var keyStatusText: TextView
    private lateinit var testResultText: TextView
    private lateinit var engineInfoText: TextView
    private val modeChips = mutableMapOf<EngineMode, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !RelayTheme.isDark(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(RelayTheme.bg(this@MainActivity))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                bars.left + dp(18),
                bars.top + dp(16),
                bars.right + dp(18),
                bars.bottom + dp(16)
            )
            insets
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        headerRow.addView(
            TextView(this).apply {
                text = "RelayAI"
                textSize = 34f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(RelayTheme.text(this@MainActivity))
            }
        )
        headerRow.addView(
            TextView(this).apply {
                text = "M3 DUAL AI"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(RelayTheme.accent(this@MainActivity))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    setColor(RelayTheme.row(this@MainActivity))
                    cornerRadius = 999f
                    setStroke(dp(1), RelayTheme.accent(this@MainActivity))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(10), 0, 0, 0) }
            }
        )
        content.addView(headerRow)

        content.addView(
            TextView(this).apply {
                text = "Reads visible chat strictly inside Gemini, Claude, and ChatGPT, scrubs secrets locally, and auto-pastes into the target app with clipboard backup."
                textSize = 13f
                setTextColor(RelayTheme.subtext(this@MainActivity))
                setPadding(0, 0, 0, dp(16))
            }
        )

        // Status Card
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@MainActivity))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), RelayTheme.stroke(this@MainActivity))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(14)) }
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                setMargins(0, 0, dp(10), 0)
            }
        }
        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(RelayTheme.text(this@MainActivity))
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusText)
        content.addView(statusRow)

        // Bubble Action Row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(16)) }
        }
        val btnStart = createActionButton("▶  Start Bubble", true) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Enable Display Over Other Apps first", Toast.LENGTH_SHORT).show()
                openOverlayPermission()
                return@createActionButton
            }
            ContextCompat.startForegroundService(this, Intent(this, RelayOverlayService::class.java))
            refreshUI()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f)
                .apply { setMargins(0, 0, dp(6), 0) }
        }
        val btnStop = createActionButton("■  Stop", false) {
            stopService(Intent(this, RelayOverlayService::class.java))
            refreshUI()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f)
                .apply { setMargins(dp(6), 0, 0, 0) }
        }
        actionRow.addView(btnStart)
        actionRow.addView(btnStop)
        content.addView(actionRow)

        // Permissions Card
        val permCard = createCard("Permissions & Setup")
        val overlayRow = createStatusRow("Display Over Other Apps", "Required for floating bubble") {
            openOverlayPermission()
        }
        overlayBadge = overlayRow.second
        permCard.addView(overlayRow.first)

        val a11yRow = createStatusRow(
            "Accessibility Context Bridge",
            "Whitelisted to Gemini, Claude & ChatGPT only"
        ) {
            openAccessibilitySettings()
        }
        a11yBadge = a11yRow.second
        permCard.addView(a11yRow.first)

        val notifRow = createStatusRow("Foreground Service Notification", "Keeps bubble visible in shade") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    102
                )
            } else {
                Toast.makeText(this, "Automatically allowed on this Android version", Toast.LENGTH_SHORT).show()
            }
        }
        notifBadge = notifRow.second
        permCard.addView(notifRow.first)

        permCard.addView(
            createActionButton("ColorOS / Restricted Settings Guide", false) {
                showColorOsGuide()
            }.apply {
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
            }
        )
        content.addView(permCard)

        content.addView(createEngineCard())

        // Behavior Card
        val settingsCard = createCard("Smart Router & Safety Controls")
        settingsCard.addView(
            createSwitchRow("Offer “Generate best prompt”", RelayPrefs.isAiOptimizeEnabled(this)) { checked ->
                RelayPrefs.setAiOptimizeEnabled(this, checked)
            }
        )
        settingsCard.addView(
            createSwitchRow("Smart Router pill (needs bubble)", RelayPrefs.isRouterEnabled(this)) { checked ->
                RelayPrefs.setRouterEnabled(this, checked)
            }
        )
        settingsCard.addView(
            createSwitchRow(
                "Scrub secrets before handoff",
                RelayPrefs.isScrubSecretsEnabled(this)
            ) { checked ->
                RelayPrefs.setScrubSecretsEnabled(this, checked)
            }
        )
        settingsCard.addView(
            createSwitchRow(
                "Auto-paste into target app (ACTION_SET_TEXT)",
                RelayPrefs.isAutoPasteEnabled(this)
            ) { checked ->
                RelayPrefs.setAutoPasteEnabled(this, checked)
            }
        )
        settingsCard.addView(
            TextView(this).apply {
                text = "Masks common API keys, passwords, emails, and phone numbers locally. Text sent to Gemini or Groq is always scrubbed, even with the switch off."
                textSize = 11.5f
                setTextColor(RelayTheme.subtext(this@MainActivity))
                setPadding(0, dp(2), 0, dp(4))
            }
        )
        content.addView(settingsCard)

        // Captured Context & Test Handoff Card
        val captureCard = createCard("Last Captured Context & Test Handoff")
        captureMetaText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(RelayTheme.accent(this@MainActivity))
            setPadding(0, 0, 0, dp(4))
        }
        pasteStatusText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(RelayTheme.warn(this@MainActivity))
            setPadding(0, 0, 0, dp(8))
        }
        capturePreviewText = TextView(this).apply {
            textSize = 12f
            setTextColor(RelayTheme.text(this@MainActivity))
            maxLines = 5
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(RelayTheme.row(this@MainActivity))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), RelayTheme.stroke(this@MainActivity))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }
        engineInfoText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(RelayTheme.accent(this@MainActivity))
            setPadding(0, 0, 0, dp(4))
        }
        captureCard.addView(engineInfoText)
        captureCard.addView(captureMetaText)
        captureCard.addView(pasteStatusText)
        captureCard.addView(capturePreviewText)

        val testBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(4)) }
        }
        testBtnRow.addView(
            createActionButton("Test Handoff →", false) {
                showTestHandoffPicker()
            }.apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f)
                    .apply { setMargins(0, 0, dp(6), 0) }
            }
        )
        testBtnRow.addView(
            createActionButton("Clear", false) {
                RelayState.clearCaptured()
                Toast.makeText(this, "Captured context cleared", Toast.LENGTH_SHORT).show()
            }.apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.75f)
                    .apply { setMargins(dp(6), 0, 0, 0) }
            }
        )
        captureCard.addView(testBtnRow)
        content.addView(captureCard)

        // Connected AI Apps Card
        val appsCard = createCard("Target AI Apps")
        appsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appsCard.addView(appsContainer)
        content.addView(appsCard)

        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)

        RelayOverlayService.statusListener = {
            runOnUiThread { refreshUI() }
        }
        refreshUI()
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    override fun onStart() {
        super.onStart()
        RelayState.stateListener = { refreshUI() }
        refreshUI()
    }

    override fun onStop() {
        RelayState.stateListener = null
        super.onStop()
    }

    override fun onDestroy() {
        RelayOverlayService.statusListener = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshUI()
    }

    private fun openOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } else {
            Toast.makeText(this, "Overlay permission already enabled", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                this,
                "Find RelayAI under Downloaded / Installed apps. If blocked on Android 13+, allow restricted settings in App info first.",
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Open Settings → Accessibility → RelayAI", Toast.LENGTH_LONG).show()
        }
    }

    private fun showColorOsGuide() {
        val message = """
            1. Tap 'Accessibility Context Bridge' above, select RelayAI, try toggling ON once, and dismiss the 'Restricted setting' popup.
            
            2. Open App info (long-press RelayAI icon → App info), tap '⋮' (top-right) → Allow restricted settings, then confirm with PIN/fingerprint.
            
            3. Return to Accessibility → Installed apps → RelayAI and turn it ON.
            
            4. Under App info → Battery usage, allow background activity and auto-launch so ColorOS keeps the bubble running while switching AI apps.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("ColorOS / Android 13+ Unlock")
            .setMessage(message)
            .setPositiveButton("Open App Info") { _, _ ->
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showTestHandoffPicker() {
        val labels = RelayApps.targets.map { target ->
            val installed = RelayApps.isInstalled(this, target.packageName)
            if (installed) target.actionTitle else "${target.label} (not installed)"
        }.toTypedArray()

        val sampleText = """
            Project: RelayAI Android handoff test.
            Goal: Verify secret scrubbing and auto-paste into the prompt box.
            Sample key: AIzaSyFakeTestKey123456789012345678
            Contact: test.user@example.com | +91 9876543210
            Next step: Confirm this arrives with personal fields redacted.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Send Test Handoff")
            .setItems(labels) { _, index ->
                val target = RelayApps.targets[index]
                fun go(useAi: Boolean) = RelayHandoff.send(
                    context = this,
                    target = target,
                    rawText = sampleText,
                    useAi = useAi,
                    onWorking = { toast("Finding best output for ${target.label}...") }
                )
                if (!RelayPrefs.isAiOptimizeEnabled(this)) {
                    go(false)
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("How should this be sent?")
                        .setPositiveButton("Generate best prompt") { _, _ -> go(true) }
                        .setNegativeButton("Send my text") { _, _ -> go(false) }
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshUI() {
        val running = RelayOverlayService.isRunning
        val a11yEnabled = RelayHandoff.isAccessibilityEnabled(this)

        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when {
                    running && a11yEnabled -> RelayTheme.success(this@MainActivity)
                    running -> RelayTheme.warn(this@MainActivity)
                    else -> RelayTheme.subtext(this@MainActivity)
                }
            )
        }
        statusText.text = when {
            running && a11yEnabled -> "Active — Bubble + Reader + Auto-Paste ready"
            running -> "Bubble Active — Enable Accessibility for auto-read/paste"
            else -> "Standby — tap Start Bubble to launch the overlay"
        }

        updateBadge(overlayBadge, Settings.canDrawOverlays(this), "Allowed", "Enable")
        updateBadge(a11yBadge, a11yEnabled, "Enabled", "Enable")

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        updateBadge(notifBadge, notifGranted, "Allowed", "Allow")

        engineInfoText.text = RelayState.lastEngineInfo.ifEmpty { "Engine: not used yet" }

        val captured = RelayState.lastRawScrubbedText
        if (captured.isBlank()) {
            captureMetaText.text = "No chat captured yet"
            capturePreviewText.text = "Open Gemini, Claude, or ChatGPT with the bubble running, then tap 'R' → Grab or choose another AI app. You can also run Test Handoff below."
        } else {
            val src = RelayApps.findByPackage(RelayState.lastSourcePackage)?.label ?: "Test Sample"
            val words = RelayHandoff.wordCount(captured)
            val masked = RelayState.lastMaskedCount
            captureMetaText.text = "Source: $src  •  $words words  •  $masked secret(s) masked"
            capturePreviewText.text = if (captured.length > 360) {
                captured.take(360) + "..."
            } else {
                captured
            }
        }
        pasteStatusText.text = "Status: ${RelayState.lastPasteStatus}"

        appsContainer.removeAllViews()
        RelayApps.targets.forEach { target ->
            val installed = RelayApps.isInstalled(this, target.packageName)
            val pair = createStatusRow(target.label, target.subtitle) {
                RelayApps.launch(this, target)
            }
            updateBadge(pair.second, installed, "Open →", "Missing")
            appsContainer.addView(pair.first)
        }
    }

    private fun updateBadge(badge: TextView, active: Boolean, yesLabel: String, noLabel: String) {
        badge.text = if (active) yesLabel else noLabel
        badge.setTextColor(if (active) RelayTheme.success(this@MainActivity) else RelayTheme.warn(this@MainActivity))
        badge.background = GradientDrawable().apply {
            setColor(if (active) RelayTheme.successBg(this@MainActivity) else RelayTheme.warnBg(this@MainActivity))
            cornerRadius = 999f
        }
    }

    private fun createCard(title: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@MainActivity))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), RelayTheme.stroke(this@MainActivity))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(14)) }

            addView(
                TextView(this@MainActivity).apply {
                    text = title
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(RelayTheme.accent(this@MainActivity))
                    setPadding(0, 0, 0, dp(10))
                }
            )
        }
    }

    private fun createSwitchRow(
        label: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ): Switch {
        return Switch(this).apply {
            text = label
            isChecked = initial
            setTextColor(RelayTheme.text(this@MainActivity))
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
    }

    // ---------- Dual-AI engine ----------

    private fun createEngineCard(): LinearLayout {
        val card = createCard("Dual-AI Engine")

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        EngineMode.values().forEach { mode ->
            val chip = createChip(mode.label) {
                RelayPrefs.setEngineMode(this, mode)
                updateModeChips()
            }
            modeChips[mode] = chip
            chips.addView(chip)
        }
        card.addView(scrollRow(chips))
        updateModeChips()

        geminiKeyInput = createInput("Gemini API key (leave blank to keep)", secret = true)
        geminiModelInput = createInput("Gemini model ID", secret = false).apply {
            setText(RelayPrefs.geminiModel(this@MainActivity))
        }
        groqKeyInput = createInput("Groq API key (leave blank to keep)", secret = true)
        groqModelInput = createInput("Groq model ID", secret = false).apply {
            setText(RelayPrefs.groqModel(this@MainActivity))
        }
        card.addView(geminiKeyInput)
        card.addView(geminiModelInput)
        card.addView(groqKeyInput)
        card.addView(groqModelInput)

        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(RelayPrefs.DEFAULT_GROQ_MODEL, "qwen/qwen3.8-27b", "openai/gpt-oss-20b").forEach { model ->
            presets.addView(createChip(model) { groqModelInput.setText(model) })
        }
        card.addView(scrollRow(presets))

        keyStatusText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(RelayTheme.accent(this@MainActivity))
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(keyStatusText)
        updateKeyStatus()

        card.addView(fullWidthButton("Save Keys", true) { saveKeys() })
        card.addView(fullWidthButton("Test Best Output", false) { testBestOutput() })
        card.addView(fullWidthButton("Remove Saved Keys", false) {
            KeyVault.clearAll(this)
            updateKeyStatus()
            toast("Saved keys removed")
        })

        testResultText = TextView(this).apply {
            text = "The winning test prompt appears here."
            textSize = 12f
            setTextColor(RelayTheme.text(this@MainActivity))
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@MainActivity))
                cornerRadius = dp(10).toFloat()
            }
        }
        card.addView(testResultText)
        card.addView(
            TextView(this).apply {
                text = "Privacy: secrets are scrubbed before sending. Gemini Free Tier prompts are used to " +
                    "improve Google's products, so don't send anything private."
                textSize = 11.5f
                setTextColor(RelayTheme.warn(this@MainActivity))
                setPadding(0, dp(8), 0, 0)
            }
        )
        return card
    }

    private fun saveKeys(): Boolean {
        val geminiModel = geminiModelInput.text.toString().trim().removePrefix("models/")
            .ifEmpty { RelayPrefs.DEFAULT_GEMINI_MODEL }
        val groqModel = groqModelInput.text.toString().trim().ifEmpty { RelayPrefs.DEFAULT_GROQ_MODEL }
        if (!RelayBrain.isValidModelId(geminiModel) || !RelayBrain.isValidModelId(groqModel)) {
            toast("Model ID has invalid characters")
            return false
        }
        RelayPrefs.setModels(this, geminiModel, groqModel)

        var ok = true
        listOf(Provider.GEMINI to geminiKeyInput, Provider.GROQ to groqKeyInput).forEach { (provider, input) ->
            val key = input.text.toString().trim()
            if (key.isNotEmpty()) {
                if (KeyVault.save(this, provider, key)) input.setText("") else ok = false
            }
        }
        updateKeyStatus()
        toast(if (ok) "Saved" else "Keystore failed. Key was not saved")
        return ok
    }

    private fun testBestOutput() {
        if (!saveKeys()) return
        val sample = "Bro naa Kotlin app lo MainActivity.kt line 42 daggara NullPointerException vastundi, " +
            "button click chesthe crash avtundi. minSdk 28. api_key=abc123secretvalue. Fix cheppu please."
        val target = RelayApps.targets.first { it.id == "claude" }
        val started = RelayBrain.optimizeAsync(this, target, sample) { result ->
            if (isFinishing || isDestroyed) return@optimizeAsync
            val note = if (result.note.isEmpty()) "" else "\n\n${result.note}"
            testResultText.text = "${result.info}\n\n${result.prompt}$note"
        }
        testResultText.text = if (started) "Finding best output..." else "A request is already running."
    }

    private fun updateModeChips() {
        val selected = RelayPrefs.engineMode(this)
        modeChips.forEach { (mode, chip) ->
            val active = mode == selected
            chip.setTextColor(if (active) RelayTheme.onAccent(this@MainActivity) else RelayTheme.subtext(this@MainActivity))
            chip.background = GradientDrawable().apply {
                setColor(if (active) RelayTheme.accent(this@MainActivity) else RelayTheme.row(this@MainActivity))
                cornerRadius = 999f
            }
        }
    }

    private fun updateKeyStatus() {
        fun state(provider: Provider) = if (KeyVault.load(this, provider) != null) "saved ✓" else "not set"
        keyStatusText.text = "Gemini key: ${state(Provider.GEMINI)}  •  Groq key: ${state(Provider.GROQ)}"
    }

    private fun createChip(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(RelayTheme.text(this@MainActivity))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(RelayTheme.row(this@MainActivity))
                cornerRadius = 999f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(6), 0) }
            setOnClickListener { onClick() }
        }
    }

    private fun scrollRow(row: LinearLayout): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(8))
            addView(row)
        }
    }

    private fun createInput(hintText: String, secret: Boolean): EditText {
        return EditText(this).apply {
            hint = hintText
            textSize = 13f
            isSingleLine = true
            setTextColor(RelayTheme.text(this@MainActivity))
            setHintTextColor(RelayTheme.subtext(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
    }

    private fun fullWidthButton(label: String, primary: Boolean, onClick: () -> Unit): Button {
        return createActionButton(label, primary, onClick).apply {
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun createStatusRow(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(RelayTheme.row(this@MainActivity))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
            setOnClickListener { onClick() }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(
            TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(RelayTheme.text(this@MainActivity))
            }
        )
        textCol.addView(
            TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(RelayTheme.subtext(this@MainActivity))
            }
        )

        val badge = TextView(this).apply {
            text = "Check"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }

        row.addView(textCol)
        row.addView(badge)
        return row to badge
    }

    private fun createActionButton(label: String, primary: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            stateListAnimator = null
            setTextColor(if (primary) RelayTheme.onAccent(context) else RelayTheme.accent(context))
            background = GradientDrawable().apply {
                setColor(if (primary) RelayTheme.accent(context) else RelayTheme.row(context))
                cornerRadius = 999f
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }
}
