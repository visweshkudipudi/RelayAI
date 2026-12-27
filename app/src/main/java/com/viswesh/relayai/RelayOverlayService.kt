package com.viswesh.relayai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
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

data class AiAppTarget(
    val id: String,
    val label: String,
    val subtitle: String,
    val packageName: String,
    val accentHex: String
)

object RelayApps {
    const val GEMINI_PKG = "com.google.android.apps.bard"
    const val CHATGPT_PKG = "com.openai.chatgpt"
    const val CLAUDE_PKG = "com.anthropic.claude"

    val targets = listOf(
        AiAppTarget("gemini", "Gemini", "Theory & Docs", GEMINI_PKG, "#38BDF8"),
        AiAppTarget("claude", "Claude", "Code & Debug", CLAUDE_PKG, "#FB923C"),
        AiAppTarget("chatgpt", "ChatGPT", "Images & Review", CHATGPT_PKG, "#34D399")
    )

    fun isInstalled(context: Context, packageName: String): Boolean {
        return context.packageManager.getLaunchIntentForPackage(packageName) != null
    }

    fun launch(context: Context, target: AiAppTarget): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(target.packageName)
        if (intent == null) {
            Toast.makeText(context, "${target.label} is not installed", Toast.LENGTH_SHORT).show()
            return false
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "Could not open ${target.label}. Check background pop-up permission.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }
}

class RelayOverlayService : Service() {

    companion object {
        const val ACTION_STOP = "com.viswesh.relayai.ACTION_STOP"
        private const val CHANNEL_ID = "relayai_bubble_channel"
        private const val NOTIFICATION_ID = 201

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var statusListener: (() -> Unit)? = null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var menuView: LinearLayout? = null
    private var isBubbleAttached = false
    private var lastOutsideDismissMs = 0L

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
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
        hideMenu()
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
            .setContentText("Tap the floating bubble to switch between Gemini, Claude, and ChatGPT")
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
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            elevation = dp(8).toFloat()
            contentDescription = "RelayAI quick launcher bubble"
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#7C3AED"),
                    Color.parseColor("#0EA5E9")
                )
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.parseColor("#00F5D4"))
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

        val menuWidth = dp(216)
        val bubbleSize = dp(56)
        val (screenW, screenH) = getScreenBounds()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            elevation = dp(12).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F00E1420"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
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
            setPadding(dp(4), 0, dp(2), dp(8))
        }
        headerRow.addView(
            TextView(this).apply {
                text = "RelayAI  •  M1"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#00F5D4"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            TextView(this).apply {
                text = "✕"
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(10), dp(2), dp(6), dp(2))
                setOnClickListener { hideMenu() }
            }
        )
        card.addView(headerRow)

        // Official AI App Launch Rows
        RelayApps.targets.forEach { target ->
            val installed = RelayApps.isInstalled(this, target.packageName)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#162032"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor(if (installed) target.accentHex else "#334155"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
                setOnClickListener {
                    hideMenu()
                    RelayApps.launch(this@RelayOverlayService, target)
                }
            }

            row.addView(
                View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(if (installed) target.accentHex else "#475569"))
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
                    text = target.label
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (installed) Color.WHITE else Color.parseColor("#94A3B8"))
                }
            )
            textCol.addView(
                TextView(this).apply {
                    text = if (installed) target.subtitle else "Not installed"
                    textSize = 10.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                }
            )
            row.addView(textCol)
            row.addView(
                TextView(this).apply {
                    text = "→"
                    textSize = 14f
                    setTextColor(Color.parseColor(if (installed) target.accentHex else "#475569"))
                }
            )
            card.addView(row)
        }

        // Utility Footer Row (Dashboard + Hide)
        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, 0)
        }
        footerRow.addView(
            createMenuFooterButton("App", "#1E293B", "#E2E8F0") {
                hideMenu()
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, dp(6), 0) }
            }
        )
        footerRow.addView(
            createMenuFooterButton("Hide", "#2A1520", "#FDA4AF") {
                hideMenu()
                stopSelf()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(6), 0, 0, 0) }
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

    private fun hideMenu() {
        val current = menuView ?: return
        menuView = null
        try {
            windowManager.removeView(current)
        } catch (_: Exception) {
        }
    }

    private fun createMenuFooterButton(
        label: String,
        bgHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(textHex))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(10).toFloat()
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
