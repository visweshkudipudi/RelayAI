package com.viswesh.relayai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs

class RelayOverlayService : Service() {

    companion object {
        const val ACTION_STOP = "com.viswesh.relayai.ACTION_STOP"
        private const val CHANNEL_ID = "relayai_bubble_channel"
        private const val NOTIFICATION_ID = 201

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var statusListener: (() -> Unit)? = null

        @Volatile
        var instance: RelayOverlayService? = null

        private const val CAPTURE_DELAY_MS = 150L
        private const val PILL_TIMEOUT_MS = 10_000L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var menuView: LinearLayout? = null
    private var isBubbleAttached = false
    private var lastOutsideDismissMs = 0L
    private var pillView: LinearLayout? = null
    private var choiceOpen = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hidePillRunnable = Runnable { hidePill() }
    private val captureRunnable = Runnable { grabNow() }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant Display Over Other Apps first", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        startOverlayForeground()
        if (!isBubbleAttached) {
            attachBubble()
        }

        isRunning = true
        statusListener?.invoke()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideMenu()
        if (isBubbleAttached) {
            clampAndSnapBubble()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        hidePill()
        hideMenu()
        if (instance === this) instance = null
        if (isBubbleAttached) {
            try {
                windowManager.removeView(bubbleView)
            } catch (_: Exception) {
            }
            isBubbleAttached = false
        }
        isRunning = false
        statusListener?.invoke()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startOverlayForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "RelayAI Floating Bubble",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the RelayAI floating handoff bubble active over AI apps."
        }
        nm.createNotificationChannel(channel)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, RelayOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RelayAI Bubble Active")
            .setContentText("Tap 'R', then Grab, to hand off a visible AI chat")
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun attachBubble() {
        val bubbleSize = dp(56)
        val (screenW, screenH) = getScreenBounds()

        bubbleView = TextView(this).apply {
            text = "R"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(RelayTheme.onAccent(this@RelayOverlayService))
            gravity = Gravity.CENTER
            elevation = dp(8).toFloat()
            contentDescription = "RelayAI handoff bubble"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(RelayTheme.accent(this@RelayOverlayService))
            }
        }

        bubbleParams = WindowManager.LayoutParams(
            bubbleSize,
            bubbleSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - bubbleSize
            y = (screenH * 0.42f).toInt()
        }

        setupBubbleTouch(bubbleSize)

        try {
            windowManager.addView(bubbleView, bubbleParams)
            isBubbleAttached = true
        } catch (_: Exception) {
            Toast.makeText(this, "Failed to show floating bubble", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun setupBubbleTouch(bubbleSize: Int) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var startParamX = 0
        var startParamY = 0
        var dragging = false

        bubbleView.setOnTouchListener { view, event ->
            val (screenW, screenH) = getScreenBounds()
            val safeTop = dp(36)
            val safeBottom = dp(36)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startParamX = bubbleParams.x
                    startParamY = bubbleParams.y
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).toInt()
                    val dy = (event.rawY - startRawY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        hideMenu()
                    }
                    if (dragging) {
                        bubbleParams.x = (startParamX + dx).coerceIn(0, (screenW - bubbleSize).coerceAtLeast(0))
                        bubbleParams.y = (startParamY + dy).coerceIn(safeTop, (screenH - bubbleSize - safeBottom).coerceAtLeast(safeTop))
                        try {
                            windowManager.updateViewLayout(view, bubbleParams)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        view.performClick()
                        if (System.currentTimeMillis() - lastOutsideDismissMs > 220L) {
                            toggleMenu()
                        }
                    } else {
                        clampAndSnapBubble()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        clampAndSnapBubble()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun clampAndSnapBubble() {
        val bubbleSize = dp(56)
        val (screenW, screenH) = getScreenBounds()
        val safeTop = dp(36)
        val safeBottom = dp(36)

        val midX = bubbleParams.x + bubbleSize / 2
        bubbleParams.x = if (midX >= screenW / 2) {
            (screenW - bubbleSize).coerceAtLeast(0)
        } else {
            0
        }
        bubbleParams.y = bubbleParams.y.coerceIn(safeTop, (screenH - bubbleSize - safeBottom).coerceAtLeast(safeTop))
        try {
            windowManager.updateViewLayout(bubbleView, bubbleParams)
        } catch (_: Exception) {
        }
    }

    private fun toggleMenu() {
        if (menuView != null) {
            hideMenu()
        } else {
            showMenu()
        }
    }

    private fun showMenu() {
        if (!isBubbleAttached) return

        val a11yEnabled = RelayHandoff.isAccessibilityEnabled(this)
        val autoPaste = RelayPrefs.isAutoPasteEnabled(this)
        val currentPkg = if (a11yEnabled) RelayAccessibilityService.instance?.currentPackage() else null

        val contextText = RelayState.lastRawScrubbedText
        val hasContext = contextText.isNotBlank()
        val words = RelayHandoff.wordCount(contextText)
        val sourceLabel = RelayApps.findByPackage(RelayState.lastSourcePackage)?.label ?: "Saved"

        val menuWidth = dp(236)
        val bubbleSize = dp(56)
        val (screenW, screenH) = getScreenBounds()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            elevation = dp(12).toFloat()
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@RelayOverlayService))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), RelayTheme.stroke(this@RelayOverlayService))
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    lastOutsideDismissMs = System.currentTimeMillis()
                    hideMenu()
                    true
                } else {
                    false
                }
            }
        }

        // Header Row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), dp(6))
        }
        headerRow.addView(
            TextView(this).apply {
                text = "RelayAI  •  M3"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(RelayTheme.accent(this@RelayOverlayService))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            TextView(this).apply {
                text = "✕"
                textSize = 14f
                setTextColor(RelayTheme.subtext(this@RelayOverlayService))
                setPadding(dp(10), dp(2), dp(6), dp(2))
                setOnClickListener { hideMenu() }
            }
        )
        card.addView(headerRow)

        // Capture Status Pill
        val statusSummary = when {
            !a11yEnabled && hasContext -> "Saved: ${words}w (A11y OFF)"
            !a11yEnabled -> "Accessibility OFF — Open only"
            hasContext -> "Saved: $sourceLabel • ${words}w" +
                if (RelayState.lastMaskedCount > 0) " • ${RelayState.lastMaskedCount} masked" else ""
            else -> "Tap Grab inside an AI app"
        }

        card.addView(
            TextView(this).apply {
                text = statusSummary
                textSize = 10.5f
                setTextColor(
                    if (hasContext && a11yEnabled) RelayTheme.success(this@RelayOverlayService)
                    else if (!a11yEnabled) RelayTheme.warn(this@RelayOverlayService)
                    else RelayTheme.subtext(this@RelayOverlayService)
                )
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = GradientDrawable().apply {
                    setColor(RelayTheme.row(this@RelayOverlayService))
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(9)) }
            }
        )

        // AI App Handoff Rows
        RelayApps.targets.forEach { target ->
            val installed = RelayApps.isInstalled(this, target.packageName)
            val isCurrentScreen = target.packageName == currentPkg

            val rowSubtitle = when {
                !installed -> "Not installed"
                isCurrentScreen -> "You are here"
                currentPkg != null -> "Grab this chat, then choose"
                hasContext && autoPaste -> "Send saved text"
                hasContext -> "Copy saved text & open"
                else -> target.subtitle
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    setColor(RelayTheme.row(this@RelayOverlayService))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), RelayTheme.stroke(this@RelayOverlayService))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
                setOnClickListener {
                    hideMenu()
                    if (!installed) {
                        Toast.makeText(this@RelayOverlayService, "${target.label} is not installed", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (isCurrentScreen) {
                        Toast.makeText(this@RelayOverlayService, "You are already in ${target.label}", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }

                    handoffFromMenu(target, currentPkg != null, contextText)
                }
            }

            row.addView(
                View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (installed) Color.parseColor(target.accentHex) else RelayTheme.stroke(this@RelayOverlayService))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                        setMargins(0, 0, dp(10), 0)
                    }
                }
            )

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(
                TextView(this).apply {
                    text = if (hasContext && !isCurrentScreen) target.actionTitle else target.label
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (installed) RelayTheme.text(this@RelayOverlayService) else RelayTheme.subtext(this@RelayOverlayService))
                }
            )
            textCol.addView(
                TextView(this).apply {
                    text = rowSubtitle
                    textSize = 10.5f
                    setTextColor(RelayTheme.subtext(this@RelayOverlayService))
                }
            )
            row.addView(textCol)
            row.addView(
                TextView(this).apply {
                    text = if (isCurrentScreen) "●" else "→"
                    textSize = 13.5f
                    setTextColor(if (installed) Color.parseColor(target.accentHex) else RelayTheme.stroke(this@RelayOverlayService))
                }
            )
            card.addView(row)
        }

        // Footer Actions: Grab | App | Hide
        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, 0)
        }
        footerRow.addView(
            createMenuFooterButton("Grab") {
                hideMenu()
                // Let the menu window close before reading the screen.
                mainHandler.removeCallbacks(captureRunnable)
                mainHandler.postDelayed(captureRunnable, CAPTURE_DELAY_MS)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, dp(4), 0) }
            }
        )
        footerRow.addView(
            createMenuFooterButton("App") {
                hideMenu()
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), 0, dp(4), 0) }
            }
        )
        footerRow.addView(
            createMenuFooterButton("Hide") {
                hideMenu()
                stopSelf()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), 0, 0, 0) }
            }
        )
        card.addView(footerRow)

        card.measure(
            View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val menuHeight = card.measuredHeight
        val safeMargin = dp(10)
        val safeTop = dp(36)
        val safeBottom = dp(36)

        val placeOnLeft = (bubbleParams.x + bubbleSize / 2) > (screenW / 2)
        val targetX = if (placeOnLeft) {
            (bubbleParams.x - menuWidth - safeMargin).coerceAtLeast(safeMargin)
        } else {
            (bubbleParams.x + bubbleSize + safeMargin).coerceAtMost((screenW - menuWidth - safeMargin).coerceAtLeast(safeMargin))
        }
        val targetY = (bubbleParams.y + bubbleSize / 2 - menuHeight / 2)
            .coerceIn(safeTop, (screenH - menuHeight - safeBottom).coerceAtLeast(safeTop))

        val menuParams = WindowManager.LayoutParams(
            menuWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
        }

        try {
            windowManager.addView(card, menuParams)
            menuView = card
        } catch (_: Exception) {
        }
    }

    private fun grabNow() {
        if (!RelayHandoff.isAccessibilityEnabled(this)) {
            toast("Enable Accessibility in RelayAI first")
            return
        }
        val reader = RelayAccessibilityService.instance
        if (reader == null) {
            toast("Reader not running. Toggle RelayAI OFF then ON in Accessibility")
            return
        }
        when (val result = reader.captureCurrentScreenText()) {
            is CaptureResult.Ok -> {
                val saved = RelayState.recordCapture(
                    result.packageName,
                    result.text,
                    RelayPrefs.isScrubSecretsEnabled(this)
                )
                val masked = if (saved.maskedCount > 0) " (${saved.maskedCount} masked)" else ""
                toast("Grabbed ${RelayHandoff.wordCount(saved.cleanText)} words$masked")
            }
            else -> toast(result.failureMessage())
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** Inside an AI app, always grab fresh text so an old chat is never sent by mistake. */
    private fun handoffFromMenu(target: AiAppTarget, inAiApp: Boolean, savedText: String) {
        if (!inAiApp) {
            if (savedText.isBlank()) RelayApps.launch(this, target) else showChoice(target, savedText)
            return
        }
        mainHandler.postDelayed({
            val result = RelayAccessibilityService.instance?.captureCurrentScreenText()
            if (result is CaptureResult.Ok) {
                val saved = RelayState.recordCapture(
                    result.packageName,
                    result.text,
                    RelayPrefs.isScrubSecretsEnabled(this)
                )
                showChoice(target, saved.cleanText)
            } else {
                toast(result?.failureMessage() ?: "Reader not running. Toggle Accessibility OFF then ON")
            }
        }, CAPTURE_DELAY_MS)
    }

    private fun showChoice(target: AiAppTarget, text: String) {
        if (!RelayPrefs.isAiOptimizeEnabled(this)) {
            send(target, text, false)
            return
        }
        hidePill()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@RelayOverlayService))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), RelayTheme.stroke(this@RelayOverlayService))
            }
        }
        card.addView(TextView(this).apply {
            this.text = "Send to ${target.label}"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(RelayTheme.text(this@RelayOverlayService))
        })
        card.addView(TextView(this).apply {
            this.text = text.takeLast(160)
            textSize = 11.5f
            maxLines = 3
            setTextColor(RelayTheme.subtext(this@RelayOverlayService))
            setPadding(0, dp(4), 0, dp(8))
        })
        fun option(label: String, onClick: () -> Unit) {
            card.addView(createMenuFooterButton(label, onClick).apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
            })
        }
        option("✨ Generate best prompt") { hidePill(); send(target, text, true) }
        option("Send my text") { hidePill(); send(target, text, false) }
        option("Cancel") { hidePill() }

        val params = WindowManager.LayoutParams(
            dp(280),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(56)
        }
        try {
            windowManager.addView(card, params)
            pillView = card
            choiceOpen = true
        } catch (_: Exception) {
        }
    }

    private fun send(target: AiAppTarget, text: String, useAi: Boolean) {
        RelayHandoff.send(
            context = this,
            target = target,
            rawText = text,
            useAi = useAi,
            onWorking = { showPill("Finding best output for ${target.label}...", target.accentHex, null, null) },
            onDone = { if (instance === this) hidePill() }
        )
    }

    fun showRouterPill(suggestion: RouteSuggestion, draft: String) {
        if (!isBubbleAttached || menuView != null || choiceOpen || RelayBrain.isBusy) return
        showPill(
            "Better in ${suggestion.target.label} →  ${suggestion.reason}",
            suggestion.target.accentHex,
            onTap = { showChoice(suggestion.target, draft) },
            autoHideMs = PILL_TIMEOUT_MS
        )
    }

    private fun showPill(message: String, accentHex: String, onTap: (() -> Unit)?, autoHideMs: Long?) {
        hidePill()
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(8), dp(8))
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                setColor(RelayTheme.card(this@RelayOverlayService))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor(accentHex))
            }
        }
        pill.addView(
            TextView(this).apply {
                text = message
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(RelayTheme.text(this@RelayOverlayService))
                maxWidth = dp(270)
                if (onTap != null) setOnClickListener { onTap() }
            }
        )
        pill.addView(
            TextView(this).apply {
                text = "✕"
                textSize = 14f
                setTextColor(RelayTheme.subtext(this@RelayOverlayService))
                setPadding(dp(12), dp(4), dp(8), dp(4))
                setOnClickListener { hidePill() }
            }
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(56)
        }
        try {
            windowManager.addView(pill, params)
            pillView = pill
        } catch (_: Exception) {
            return
        }
        if (autoHideMs != null) mainHandler.postDelayed(hidePillRunnable, autoHideMs)
    }

    private fun hidePill() {
        mainHandler.removeCallbacks(hidePillRunnable)
        val current = pillView ?: return
        pillView = null
        choiceOpen = false
        try {
            windowManager.removeView(current)
        } catch (_: Exception) {
        }
    }

    private fun hideMenu() {
        val current = menuView ?: return
        menuView = null
        try {
            windowManager.removeView(current)
        } catch (_: Exception) {
        }
    }

    private fun createMenuFooterButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(RelayTheme.accent(this@RelayOverlayService))
            setPadding(dp(6), dp(8), dp(6), dp(8))
            background = GradientDrawable().apply {
                setColor(RelayTheme.row(this@RelayOverlayService))
                cornerRadius = 999f
            }
            setOnClickListener { onClick() }
        }
    }

    private fun getScreenBounds(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }
}
