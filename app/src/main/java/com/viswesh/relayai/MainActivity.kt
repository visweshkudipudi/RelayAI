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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
    private lateinit var notifBadge: TextView
    private lateinit var appsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070A10"))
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
                textSize = 28f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            }
        )
        headerRow.addView(
            TextView(this).apply {
                text = "M1 BUBBLE"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#00F5D4"))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#11262E"))
                    cornerRadius = 999f
                    setStroke(dp(1), Color.parseColor("#00F5D4"))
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
                text = "Floating bridge over Gemini, Claude, and ChatGPT. Milestone 1 verifies the bubble overlay and app launcher."
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, 0, 0, dp(16))
            }
        )

        // Status Card
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0E131F"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#1E293B"))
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
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusText)
        content.addView(statusRow)

        // Primary Bubble Controls
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(18)) }
        }

        val btnStart = createActionButton("▶  Start Bubble", "#7C3AED", "#A78BFA") {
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

        val btnStop = createActionButton("■  Stop", "#161E2E", "#334155") {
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
        val permCard = createCard("Milestone 1 Permissions")
        val overlayRow = createStatusRow("Display Over Other Apps", "Required for floating bubble") {
            openOverlayPermission()
        }
        overlayBadge = overlayRow.second
        permCard.addView(overlayRow.first)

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
        content.addView(permCard)

        // Connected AI Apps Card
        val appsCard = createCard("Target AI Apps (Quick Launch Test)")
        appsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appsCard.addView(appsContainer)
        content.addView(appsCard)

        // Next Milestone Info Card
        val roadmapCard = createCard("Up Next — Milestone 2")
        roadmapCard.addView(
            TextView(this).apply {
                text = "Once the floating bubble launches all three apps smoothly on your phone, Milestone 2 adds opt-in Accessibility reading, secret scrubbing, and one-click auto-paste (with clipboard fallback)."
                textSize = 12.5f
                setTextColor(Color.parseColor("#94A3B8"))
                setLineSpacing(dp(3).toFloat(), 1f)
            }
        )
        content.addView(roadmapCard)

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

    private fun refreshUI() {
        val running = RelayOverlayService.isRunning
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (running) Color.parseColor("#00E676") else Color.parseColor("#64748B"))
        }
        statusText.text = if (running) {
            "Bubble Active — drag or tap 'R' over any AI app"
        } else {
            "Standby — tap Start Bubble to launch the overlay"
        }

        updateBadge(overlayBadge, Settings.canDrawOverlays(this), "Allowed", "Enable")
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        updateBadge(notifBadge, notifGranted, "Allowed", "Allow")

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
        badge.setTextColor(Color.parseColor(if (active) "#00E676" else "#FBBF24"))
        badge.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (active) "#0B291E" else "#2B210B"))
            cornerRadius = 999f
        }
    }

    private fun createCard(title: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111724"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#1E293B"))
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
                    setTextColor(Color.parseColor("#A78BFA"))
                    setPadding(0, 0, 0, dp(10))
                }
            )
        }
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
                setColor(Color.parseColor("#182132"))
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
                setTextColor(Color.WHITE)
            }
        )
        textCol.addView(
            TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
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

    private fun createActionButton(
        label: String,
        bgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }
}
