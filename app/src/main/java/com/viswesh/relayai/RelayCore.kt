package com.viswesh.relayai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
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

data class ScrubResult(val cleanText: String, val maskedCount: Int)

data class PendingHandoff(
    val targetPackage: String,
    val targetLabel: String,
    val promptText: String,
    val expiresAtMs: Long
)

sealed class CaptureResult {
    data class Ok(val packageName: String, val text: String) : CaptureResult()
    data class WrongWindow(val seenPackages: List<String>) : CaptureResult()
    data class NoText(val packageName: String, val nodesVisited: Int) : CaptureResult()
    object NoWindow : CaptureResult()

    fun failureMessage(): String = when (this) {
        is Ok -> ""
        is WrongWindow -> "No AI app window. Saw: ${seenPackages.joinToString().ifEmpty { "nothing" }}"
        is NoText -> "No readable text in ${RelayApps.findByPackage(packageName)?.label ?: packageName} " +
            "($nodesVisited nodes checked)"
        NoWindow -> "Android returned no window. Toggle RelayAI OFF then ON in Accessibility"
    }
}

object RelayPrefs {
    private const val PREFS_NAME = "relayai_prefs"
    private const val KEY_SCRUB_SECRETS = "scrub_secrets_enabled"
    private const val KEY_AUTO_PASTE = "auto_paste_enabled"
    private const val KEY_AI_OPTIMIZE = "ai_optimize_enabled"
    private const val KEY_ROUTER = "router_pill_enabled"
    private const val KEY_ENGINE_MODE = "engine_mode"
    private const val KEY_GEMINI_MODEL = "gemini_model"
    private const val KEY_GROQ_MODEL = "groq_model"

    const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
    const val DEFAULT_GROQ_MODEL = "openai/gpt-oss-120b"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getFlag(context: Context, key: String) = prefs(context).getBoolean(key, true)

    private fun setFlag(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
    }

    fun isScrubSecretsEnabled(context: Context) = getFlag(context, KEY_SCRUB_SECRETS)
    fun setScrubSecretsEnabled(context: Context, value: Boolean) = setFlag(context, KEY_SCRUB_SECRETS, value)
    fun isAutoPasteEnabled(context: Context) = getFlag(context, KEY_AUTO_PASTE)
    fun setAutoPasteEnabled(context: Context, value: Boolean) = setFlag(context, KEY_AUTO_PASTE, value)
    fun isAiOptimizeEnabled(context: Context) = getFlag(context, KEY_AI_OPTIMIZE)
    fun setAiOptimizeEnabled(context: Context, value: Boolean) = setFlag(context, KEY_AI_OPTIMIZE, value)
    fun isRouterEnabled(context: Context) = getFlag(context, KEY_ROUTER)
    fun setRouterEnabled(context: Context, value: Boolean) = setFlag(context, KEY_ROUTER, value)

    fun engineMode(context: Context): EngineMode {
        val saved = prefs(context).getString(KEY_ENGINE_MODE, null)
        return EngineMode.values().firstOrNull { it.name == saved } ?: EngineMode.BEST_BOTH
    }

    fun setEngineMode(context: Context, mode: EngineMode) {
        prefs(context).edit().putString(KEY_ENGINE_MODE, mode.name).apply()
    }

    fun geminiModel(context: Context): String =
        prefs(context).getString(KEY_GEMINI_MODEL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_GEMINI_MODEL

    fun groqModel(context: Context): String =
        prefs(context).getString(KEY_GROQ_MODEL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_GROQ_MODEL

    fun setModels(context: Context, gemini: String, groq: String) {
        prefs(context).edit()
            .putString(KEY_GEMINI_MODEL, gemini)
            .putString(KEY_GROQ_MODEL, groq)
            .apply()
    }
}

object RelayApps {
    const val GEMINI_PKG = "com.google.android.apps.bard"
    const val CHATGPT_PKG = "com.openai.chatgpt"
    const val CLAUDE_PKG = "com.anthropic.claude"

    /** The Gemini app draws its screens inside the Google app. */
    const val GOOGLE_APP_PKG = "com.google.android.googlequicksearchbox"

    val ALLOWED_PACKAGES = setOf(GEMINI_PKG, GOOGLE_APP_PKG, CHATGPT_PKG, CLAUDE_PKG)

    fun normalize(packageName: String): String =
        if (packageName == GOOGLE_APP_PKG) GEMINI_PKG else packageName

    val targets = listOf(
        AiAppTarget("gemini", "Gemini", "Theory → Gemini", "Theory & Docs", GEMINI_PKG, "#38BDF8"),
        AiAppTarget("claude", "Claude", "Code → Claude", "Code & Debug", CLAUDE_PKG, "#FB923C"),
        AiAppTarget("chatgpt", "ChatGPT", "Image → ChatGPT", "Images & Review", CHATGPT_PKG, "#34D399")
    )

    fun findByPackage(packageName: String?): AiAppTarget? =
        targets.firstOrNull { it.packageName == packageName }

    fun isInstalled(context: Context, packageName: String): Boolean =
        context.packageManager.getLaunchIntentForPackage(packageName) != null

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
    private val keyRules = listOf(
        Regex("""AIza[0-9A-Za-z\-_]{20,}""") to "[REDACTED_GOOGLE_KEY]",
        Regex("""AQ\.[0-9A-Za-z\-_]{20,}""") to "[REDACTED_GOOGLE_KEY]",
        Regex("""sk-ant-[A-Za-z0-9\-_]{16,}""") to "[REDACTED_ANTHROPIC_KEY]",
        Regex("""sk-[A-Za-z0-9\-_]{20,}""") to "[REDACTED_API_KEY]",
        Regex("""gsk_[A-Za-z0-9]{20,}""") to "[REDACTED_GROQ_KEY]",
        Regex("""gh[pousr]_[A-Za-z0-9]{20,}""") to "[REDACTED_GITHUB_TOKEN]",
        Regex("""github_pat_[A-Za-z0-9_]{20,}""") to "[REDACTED_GITHUB_TOKEN]"
    )
    private val bearerRegex = Regex("""(?i)\bbearer\s+[A-Za-z0-9\-._~+/]{8,}=*""")
    private val assignmentRegex = Regex(
        "(?i)(?<![A-Za-z0-9])((?:[A-Za-z0-9]+[_\\-])*" +
            "(?:password|passwd|pwd|secret|api[_\\-]?key|access[_\\-]?token|auth[_\\-]?token))" +
            "([\"']?\\s*[:=]\\s*)(\"[^\"]+\"|'[^']+'|[^\\s,;]+)"
    )
    /** Unquoted function calls and property references are code, not secrets. */
    private val codeValueRegex = Regex(
        """(?!eyJ)(?:[A-Za-z_][A-Za-z0-9_.]*\(.*|[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)+)"""
    )
    private val laterRules = listOf(
        Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""") to "[REDACTED_EMAIL]",
        Regex("""(?<!\d)(?:\+91[\s\-]?)?[6-9]\d{4}[\s\-]?\d{5}(?![A-Za-z0-9_])""") to "[REDACTED_PHONE]",
        Regex("""(?<!\w)(?:\+\d{1,3}[\s\-]?)?(?:\(\d{2,4}\)[\s\-]?|\d{3}[\s\-])\d{3}[\s\-]\d{4}(?!\w)""") to
            "[REDACTED_PHONE]"
    )

    fun scrub(input: String): ScrubResult {
        var result = input
        var count = 0

        fun replaceAll(regex: Regex, replacement: (MatchResult) -> String) {
            result = regex.replace(result) { match ->
                val isCode = regex === assignmentRegex && codeValueRegex.matches(match.groupValues[3])
                if (isCode || match.value.contains("REDACTED_")) {
                    match.value
                } else {
                    count++
                    replacement(match)
                }
            }
        }

        keyRules.forEach { (regex, tag) -> replaceAll(regex) { tag } }
        replaceAll(bearerRegex) { "Bearer [REDACTED_TOKEN]" }
        replaceAll(assignmentRegex) { "${it.groupValues[1]}${it.groupValues[2]}[REDACTED_SECRET]" }
        laterRules.forEach { (regex, tag) -> replaceAll(regex) { tag } }

        return ScrubResult(result, count)
    }
}

data class RouteSuggestion(val target: AiAppTarget, val reason: String, val score: Int)

object RelayRouter {
    private class Rule(val targetId: String, val reason: String, strong: List<String>, soft: List<String>) {
        val strongRegex = strong.map { wordRegex(it) }
        val softRegex = soft.map { wordRegex(it) }

        fun score(text: String): Int =
            strongRegex.count { it.containsMatchIn(text) } * 2 + softRegex.count { it.containsMatchIn(text) }

        private fun wordRegex(term: String) =
            Regex("(?<![a-z0-9])" + Regex.escape(term) + "s?(?![a-z0-9])")
    }

    private val rules = listOf(
        Rule(
            "claude", "Better for code & debugging",
            listOf("code", "debug", "stack trace", "kotlin", "python", "turbo c", "c program", "gradle",
                "compile error", "exception", "segmentation fault"),
            listOf("error", "function", "bug", "class", "crash", "program")
        ),
        Rule(
            "chatgpt", "Better for images & visuals",
            listOf("image", "poster", "logo", "draw", "infographic", "flowchart image", "illustration"),
            listOf("diagram", "visual", "flowchart", "picture", "banner")
        ),
        Rule(
            "gemini", "Better for theory & notes",
            listOf("explain", "theory", "syllabus", "10-mark", "10 mark", "5-mark", "5 mark", "exam", "pdf"),
            listOf("summary", "note", "define", "concept")
        )
    )

    fun suggest(draft: String, currentPackage: String): RouteSuggestion? {
        val text = draft.lowercase()
        val current = RelayApps.findByPackage(currentPackage) ?: return null
        val scores = rules.map { it to it.score(text) }
        val best = scores.maxByOrNull { it.second } ?: return null
        val currentScore = scores.firstOrNull { it.first.targetId == current.id }?.second ?: 0
        if (best.first.targetId == current.id || best.second < 2 || best.second <= currentScore) return null
        val target = RelayApps.targets.first { it.id == best.first.targetId }
        return RouteSuggestion(target, best.first.reason, best.second)
    }
}

object RelayState {
    private const val MAX_CACHE_CHARS = 12_000
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var lastSourcePackage: String? = null
    @Volatile var lastRawScrubbedText: String = ""
    @Volatile var lastFormattedPrompt: String = ""
    @Volatile var lastEngineInfo: String = ""
    @Volatile var lastMaskedCount: Int = 0
    @Volatile var lastPasteStatus: String = "No handoff sent yet"
    @Volatile var pendingHandoff: PendingHandoff? = null
    @Volatile var routerQuietUntilMs: Long = 0L
    @Volatile var stateListener: (() -> Unit)? = null

    fun notifyChanged() {
        mainHandler.post { stateListener?.invoke() }
    }

    fun recordCapture(sourcePkg: String?, rawText: String, scrubEnabled: Boolean): ScrubResult {
        // Scrub first, then trim, so a key is never cut in half before it can be matched.
        val trimmed = rawText.trim()
        val scrubbed = if (scrubEnabled) SecretScrubber.scrub(trimmed) else ScrubResult(trimmed, 0)
        val bounded = scrubbed.cleanText.takeLast(MAX_CACHE_CHARS)
        lastSourcePackage = sourcePkg
        lastRawScrubbedText = bounded
        lastMaskedCount = scrubbed.maskedCount
        lastEngineInfo = ""
        notifyChanged()
        return ScrubResult(bounded, scrubbed.maskedCount)
    }

    fun clearCaptured() {
        lastSourcePackage = null
        lastRawScrubbedText = ""
        lastFormattedPrompt = ""
        lastEngineInfo = ""
        lastMaskedCount = 0
        pendingHandoff = null
        lastPasteStatus = "Cleared"
        notifyChanged()
    }
}

object RelayHandoff {
    private const val MAX_PASTE_CONTEXT_CHARS = 6_000
    private const val PENDING_TTL_MS = 12_000L
    private const val ROUTER_QUIET_MS = 3_000L

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(context, RelayAccessibilityService::class.java)
        return TextUtils.split(enabled, ":").any { ComponentName.unflattenFromString(it) == expected }
    }

    fun copyToClipboard(context: Context, text: String): Boolean {
        return try {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("RelayAI Handoff", text))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun wordCount(text: String): Int =
        text.trim().split(Regex("""\s+""")).count { it.isNotEmpty() }

    /** Local template, used when AI optimization is off or unavailable. */
    fun buildPrompt(target: AiAppTarget, scrubbedContext: String): String {
        val trimmed = scrubbedContext.trim()
        val bounded = if (trimmed.length > MAX_PASTE_CONTEXT_CHARS) {
            "[...earlier text trimmed...]\n" + trimmed.takeLast(MAX_PASTE_CONTEXT_CHARS)
        } else {
            trimmed
        }
        val instruction = when (target.id) {
            "claude" -> "Continue from the context below and give the required code directly " +
                "(complete, clean, and ready to run). Keep explanations brief unless essential."
            "chatgpt" -> "Based on the context below, create a clear visual concept or image " +
                "matching all key details, layout, and labels."
            else -> "Based on the context below, explain the theory and key concepts clearly " +
                "step by step in simple language."
        }
        return "$instruction\n\n--- Context ---\n$bounded"
    }

    /** Copies the final prompt, opens the target and queues auto-paste. Call on the main thread. */
    fun deliver(context: Context, target: AiAppTarget, prompt: String): Boolean {
        RelayState.lastFormattedPrompt = prompt
        RelayState.routerQuietUntilMs = System.currentTimeMillis() + ROUTER_QUIET_MS
        val copied = copyToClipboard(context, prompt)
        val autoPaste = RelayPrefs.isAutoPasteEnabled(context) &&
            isAccessibilityEnabled(context) &&
            RelayAccessibilityService.instance != null

        RelayState.pendingHandoff = if (autoPaste) {
            PendingHandoff(target.packageName, target.label, prompt, System.currentTimeMillis() + PENDING_TTL_MS)
        } else {
            null
        }
        val status = when {
            autoPaste -> "Opening ${target.label} to auto-paste..."
            copied -> "Copied for ${target.label}. Tap Paste"
            else -> "Could not copy the prompt"
        }
        RelayState.lastPasteStatus = status

        if (!RelayApps.launch(context, target)) {
            RelayState.pendingHandoff = null
            RelayState.lastPasteStatus = "Failed to open ${target.label}"
            RelayState.notifyChanged()
            return false
        }
        if (autoPaste) RelayAccessibilityService.instance?.schedulePaste()
        RelayState.notifyChanged()
        Toast.makeText(context, status, Toast.LENGTH_SHORT).show()
        return true
    }

    /**
     * Full handoff: scrub, then deliver the user's text as is. AI runs only if [useAi] is true.
     * [onWorking] fires only if a network call is about to start.
     */
    fun send(
        context: Context,
        target: AiAppTarget,
        rawText: String,
        useAi: Boolean,
        onWorking: () -> Unit = {},
        onDone: () -> Unit = {}
    ) {
        if (!RelayApps.isInstalled(context, target.packageName)) {
            Toast.makeText(context, "${target.label} is not installed", Toast.LENGTH_SHORT).show()
            onDone()
            return
        }
        if (rawText.isBlank()) {
            RelayApps.launch(context, target)
            onDone()
            return
        }
        val app = context.applicationContext
        val text = if (RelayPrefs.isScrubSecretsEnabled(app)) {
            SecretScrubber.scrub(rawText.trim()).cleanText
        } else {
            rawText.trim()
        }

        if (!useAi || !RelayBrain.hasUsableKey(app)) {
            if (useAi) Toast.makeText(app, "No API key saved. Sending your text as is", Toast.LENGTH_LONG).show()
            RelayState.lastEngineInfo = "Your text, not rewritten"
            deliver(context, target, text)
            onDone()
            return
        }

        val started = RelayBrain.optimizeAsync(app, target, text) { result ->
            RelayState.lastEngineInfo = result.info
            if (result.note.isNotEmpty()) Toast.makeText(app, result.note, Toast.LENGTH_LONG).show()
            deliver(app, target, result.prompt)
            onDone()
        }
        if (started) {
            onWorking()
        } else {
            Toast.makeText(app, "Still working on the previous request", Toast.LENGTH_SHORT).show()
        }
    }
}
