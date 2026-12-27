package com.viswesh.relayai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.widget.Toast

data class AiAppTarget(
    val id: String,
    val label: String,
    val actionTitle: String,
    val subtitle: String,
    val packageName: String,
    val accentHex: String
)

data class ScrubResult(
    val cleanText: String,
    val maskedCount: Int
)

data class PendingHandoff(
    val targetPackage: String,
    val targetLabel: String,
    val promptText: String,
    val expiresAtMs: Long
)

object RelayPrefs {
    private const val PREFS_NAME = "relayai_prefs"
    private const val KEY_SCRUB_SECRETS = "scrub_secrets_enabled"
    private const val KEY_AUTO_PASTE = "auto_paste_enabled"

    fun isScrubSecretsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCRUB_SECRETS, true)
    }

    fun setScrubSecretsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SCRUB_SECRETS, enabled)
            .apply()
    }

    fun isAutoPasteEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_PASTE, true)
    }

    fun setAutoPasteEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_PASTE, enabled)
            .apply()
    }
}

object RelayApps {
    const val GEMINI_PKG = "com.google.android.apps.bard"
    const val CHATGPT_PKG = "com.openai.chatgpt"
    const val CLAUDE_PKG = "com.anthropic.claude"

    val ALLOWED_PACKAGES = setOf(GEMINI_PKG, CHATGPT_PKG, CLAUDE_PKG)

    val targets = listOf(
        AiAppTarget(
            id = "gemini",
            label = "Gemini",
            actionTitle = "Theory → Gemini",
            subtitle = "Theory & Docs",
            packageName = GEMINI_PKG,
            accentHex = "#38BDF8"
        ),
        AiAppTarget(
            id = "claude",
            label = "Claude",
            actionTitle = "Code → Claude",
            subtitle = "Code & Debug",
            packageName = CLAUDE_PKG,
            accentHex = "#FB923C"
        ),
        AiAppTarget(
            id = "chatgpt",
            label = "ChatGPT",
            actionTitle = "Image → ChatGPT",
            subtitle = "Images & Review",
            packageName = CHATGPT_PKG,
            accentHex = "#34D399"
        )
    )

    fun findByPackage(packageName: String?): AiAppTarget? {
        if (packageName.isNullOrBlank()) return null
        return targets.firstOrNull { it.packageName == packageName }
    }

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

object SecretScrubber {
    private val googleKeyRegex = Regex("""AIza[0-9A-Za-z\-_]{20,}""")
    private val anthropicKeyRegex = Regex("""sk-ant-[A-Za-z0-9\-_]{16,}""")
    private val genericSkKeyRegex = Regex("""sk-[A-Za-z0-9\-_]{20,}""")
    private val groqKeyRegex = Regex("""gsk_[A-Za-z0-9]{20,}""")
    private val githubClassicRegex = Regex("""gh[pousr]_[A-Za-z0-9]{20,}""")
    private val githubPatRegex = Regex("""github_pat_[A-Za-z0-9_]{20,}""")
    private val bearerRegex = Regex("""(?i)\bbearer\s+[A-Za-z0-9\-._~+/]+=*""")
    private val assignmentRegex = Regex(
        "(?i)\\b(password|passwd|pwd|secret|api[_\\-]?key|access[_\\-]?token|auth[_\\-]?token)(\\s*[:=]\\s*)(\"[^\"]+\"|'[^']+'|[^\\s,;]+)"
    )
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val indianPhoneRegex = Regex("""(?<!\d)(?:\+91[\s\-]?)?[6-9]\d{9}(?!\d)""")
    private val formattedPhoneRegex = Regex(
        """(?<!\w)(?:\+\d{1,3}[\s\-]?)?(?:\(\d{2,4}\)[\s\-]?|\d{3,5}[\s\-])\d{3,4}[\s\-]?\d{3,4}(?!\w)"""
    )

    fun scrub(input: String): ScrubResult {
        var result = input
        var count = 0

        fun maskAll(regex: Regex, placeholder: String) {
            result = regex.replace(result) { match ->
                if (match.value.contains("REDACTED_")) {
                    match.value
                } else {
                    count++
                    placeholder
                }
            }
        }

        maskAll(googleKeyRegex, "[REDACTED_GOOGLE_KEY]")
        maskAll(anthropicKeyRegex, "[REDACTED_ANTHROPIC_KEY]")
        maskAll(genericSkKeyRegex, "[REDACTED_API_KEY]")
        maskAll(groqKeyRegex, "[REDACTED_GROQ_KEY]")
        maskAll(githubClassicRegex, "[REDACTED_GITHUB_TOKEN]")
        maskAll(githubPatRegex, "[REDACTED_GITHUB_TOKEN]")

        result = bearerRegex.replace(result) { match ->
            if (match.value.contains("REDACTED_")) {
                match.value
            } else {
                count++
                "Bearer [REDACTED_TOKEN]"
            }
        }

        result = assignmentRegex.replace(result) { match ->
            val value = match.groupValues[3]
            if (value.contains("REDACTED_")) {
                match.value
            } else {
                count++
                "${match.groupValues[1]}${match.groupValues[2]}[REDACTED_SECRET]"
            }
        }

        maskAll(emailRegex, "[REDACTED_EMAIL]")
        maskAll(indianPhoneRegex, "[REDACTED_PHONE]")
        maskAll(formattedPhoneRegex, "[REDACTED_PHONE]")

        return ScrubResult(cleanText = result, maskedCount = count)
    }
}

object RelayState {
    private const val MAX_CACHE_CHARS = 12_000

    @Volatile var activeAiPackage: String? = null
    @Volatile var lastSourcePackage: String? = null
    @Volatile var lastRawScrubbedText: String = ""
    @Volatile var lastFormattedPrompt: String = ""
    @Volatile var lastMaskedCount: Int = 0
    @Volatile var lastCapturedAtMs: Long = 0L
    @Volatile var lastPasteStatus: String = "No handoff sent yet"
    @Volatile var pendingHandoff: PendingHandoff? = null
    @Volatile var stateListener: (() -> Unit)? = null

    fun notifyChanged() {
        stateListener?.invoke()
    }

    fun recordCapture(
        sourcePkg: String?,
        rawText: String,
        scrubEnabled: Boolean
    ): ScrubResult {
        val trimmed = rawText.trim()
        val bounded = if (trimmed.length > MAX_CACHE_CHARS) {
            trimmed.takeLast(MAX_CACHE_CHARS)
        } else {
            trimmed
        }

        val scrubResult = if (scrubEnabled) {
            SecretScrubber.scrub(bounded)
        } else {
            ScrubResult(cleanText = bounded, maskedCount = 0)
        }

        lastSourcePackage = sourcePkg
        lastRawScrubbedText = scrubResult.cleanText
        lastMaskedCount = scrubResult.maskedCount
        lastCapturedAtMs = System.currentTimeMillis()
        notifyChanged()
        return scrubResult
    }

    fun clearCaptured() {
        lastSourcePackage = null
        lastRawScrubbedText = ""
        lastFormattedPrompt = ""
        lastMaskedCount = 0
        lastCapturedAtMs = 0L
        pendingHandoff = null
        lastPasteStatus = "Cleared"
        notifyChanged()
    }
}

object RelayHandoff {
    private const val MAX_PASTE_CONTEXT_CHARS = 6_000
    private const val PENDING_TTL_MS = 12_000L

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val expected = ComponentName(context, RelayAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentName = ComponentName.unflattenFromString(splitter.next())
            if (componentName == expected) return true
        }
        return false
    }

    fun copyToClipboard(context: Context, text: String): Boolean {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("RelayAI Handoff", text))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun wordCount(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.split(Regex("""\s+""")).count { it.isNotEmpty() }
    }

    fun buildPrompt(target: AiAppTarget, scrubbedContext: String): String {
        val trimmed = scrubbedContext.trim()
        val bounded = if (trimmed.length > MAX_PASTE_CONTEXT_CHARS) {
            "[...earlier text trimmed...]\n" + trimmed.takeLast(MAX_PASTE_CONTEXT_CHARS)
        } else {
            trimmed
        }

        val instruction = when (target.id) {
            "claude" -> "Continue from the context below and give the required code directly (complete, clean, and ready to run). Keep explanations brief unless essential."
            "chatgpt" -> "Based on the context below, create a clear visual concept or image matching all key details, layout, and labels."
            else -> "Based on the context below, explain the theory and key concepts clearly step by step in simple language."
        }

        return "$instruction\n\n--- Context ---\n$bounded"
    }

    fun execute(
        context: Context,
        target: AiAppTarget,
        rawContext: String?,
        sourcePackage: String?,
        alreadyScrubbed: Boolean = false
    ): Boolean {
        if (!RelayApps.isInstalled(context, target.packageName)) {
            Toast.makeText(context, "${target.label} is not installed", Toast.LENGTH_SHORT).show()
            return false
        }

        if (rawContext.isNullOrBlank()) {
            RelayState.pendingHandoff = null
            RelayState.lastPasteStatus = "Opened ${target.label} (no context captured yet)"
            RelayState.notifyChanged()
            Toast.makeText(context, "Opened ${target.label} — no captured text yet", Toast.LENGTH_SHORT).show()
            return RelayApps.launch(context, target)
        }

        val scrubbedContext = if (alreadyScrubbed) {
            rawContext.trim()
        } else {
            val scrubEnabled = RelayPrefs.isScrubSecretsEnabled(context)
            RelayState.recordCapture(sourcePackage, rawContext, scrubEnabled).cleanText
        }

        val prompt = buildPrompt(target, scrubbedContext)
        RelayState.lastFormattedPrompt = prompt

        val copied = copyToClipboard(context, prompt)
        val shouldAutoPaste = RelayPrefs.isAutoPasteEnabled(context) && isAccessibilityEnabled(context)

        if (shouldAutoPaste) {
            RelayState.pendingHandoff = PendingHandoff(
                targetPackage = target.packageName,
                targetLabel = target.label,
                promptText = prompt,
                expiresAtMs = System.currentTimeMillis() + PENDING_TTL_MS
            )
            RelayState.lastPasteStatus = "Opening ${target.label} to auto-paste..."
        } else {
            RelayState.pendingHandoff = null
            RelayState.lastPasteStatus = if (copied) {
                "Copied for ${target.label} — tap Paste"
            } else {
                "Opened ${target.label} (enable Accessibility for auto-paste)"
            }
        }

        RelayState.notifyChanged()
        val launched = RelayApps.launch(context, target)
        if (!launched) {
            RelayState.pendingHandoff = null
            RelayState.lastPasteStatus = "Failed to open ${target.label}"
            RelayState.notifyChanged()
            return false
        }

        val toastMsg = if (shouldAutoPaste) {
            "Sending context to ${target.label}..."
        } else if (copied) {
            "Copied for ${target.label} — tap Paste"
        } else {
            "Opened ${target.label}"
        }
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
        return true
    }
}
