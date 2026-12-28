package com.viswesh.relayai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast

class RelayAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: RelayAccessibilityService? = null

        private const val MAX_TREE_DEPTH = 60
        private const val MAX_NODES = 2000
        private const val MAX_LINES = 300
        private const val INITIAL_PASTE_DELAY_MS = 850L
        private const val RETRY_PASTE_DELAY_MS = 700L
        private const val MAX_PASTE_RETRIES = 8
        private const val ROUTER_DEBOUNCE_MS = 1_500L
        private const val MIN_DRAFT_CHARS = 18
        private const val MIN_DRAFT_WORDS = 4

        private val ignoredUiWords = setOf(
            "send", "stop", "copy", "edit", "share", "new chat", "ask gemini", "message claude",
            "message chatgpt", "reply to chatgpt", "reply to claude", "good response", "bad response",
            "regenerate", "search", "voice", "like", "dislike", "more options", "attach", "read aloud",
            "learn more", "open sidebar", "back", "close", "menu"
        )
    }

    private class Walk(val screen: Rect, val requireVisibleFlag: Boolean) {
        val lines = mutableListOf<String>()
        val seenLong = HashSet<String>()
        var nodes = 0
    }

    private class Editable {
        var node: AccessibilityNodeInfo? = null
        var score = Int.MIN_VALUE
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pasteScheduled = false
    private var pasteRetryCount = 0
    private var draftText = ""
    private var draftPackage = ""

    private val pasteRunnable = Runnable { attemptPendingPaste() }
    private val routerRunnable = Runnable { evaluateDraft() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        RelayState.notifyChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val rawPkg = event.packageName?.toString() ?: return
        if (rawPkg !in RelayApps.ALLOWED_PACKAGES) return
        val pkg = RelayApps.normalize(rawPkg)

        if (RelayState.pendingHandoff?.targetPackage == pkg) {
            schedulePaste()
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            watchDraft(event, pkg)
        }
    }

    // ---------- Windows ----------

    /** Root nodes of AI app windows, best first. Other packages are only noted by name. */
    private fun aiRoots(seen: MutableSet<String>): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        try {
            val all = windows
            val bounds = Rect()
            fun area(window: AccessibilityWindowInfo): Long {
                window.getBoundsInScreen(bounds)
                return bounds.width().toLong() * bounds.height().toLong()
            }
            val sorted = all.sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .thenByDescending { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { area(it) }
            )
            for (window in sorted) {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                seen.add(pkg)
                if (pkg in RelayApps.ALLOWED_PACKAGES) result.add(root) else recycle(root)
            }
            all.forEach { recycle(it) }
        } catch (_: Exception) {
        }

        if (result.isEmpty()) {
            val active = try {
                rootInActiveWindow
            } catch (_: Exception) {
                null
            }
            if (active != null) {
                val pkg = active.packageName?.toString().orEmpty()
                seen.add(pkg)
                if (pkg in RelayApps.ALLOWED_PACKAGES) result.add(active) else recycle(active)
            }
        }
        return result
    }

    /** Package of the AI app on screen, without reading its chat. */
    fun currentPackage(): String? {
        val roots = aiRoots(mutableSetOf())
        val pkg = roots.firstOrNull()?.packageName?.toString()?.let { RelayApps.normalize(it) }
        roots.forEach { recycle(it) }
        return pkg
    }

    private fun isGeminiScreen(): Boolean {
        val roots = aiRoots(mutableSetOf())
        val found = roots.any { hasGeminiMarker(it, 0, intArrayOf(0)) }
        roots.forEach { recycle(it) }
        return found
    }

    private fun hasGeminiMarker(node: AccessibilityNodeInfo, depth: Int, count: IntArray): Boolean {
        if (depth > MAX_TREE_DEPTH || count[0]++ >= MAX_NODES) return false
        val id = node.viewIdResourceName.orEmpty()
        if (id.contains("assistant_robin") || id.contains("bard")) return true
        val labels = listOf(node.text, node.contentDescription, node.hintText)
        if (labels.any { it != null && it.length < 40 && it.contains("Gemini", ignoreCase = true) }) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = hasGeminiMarker(child, depth + 1, count)
            recycle(child)
            if (found) return true
        }
        return false
    }

    // ---------- Capture ----------

    fun captureCurrentScreenText(): CaptureResult {
        val seen = linkedSetOf<String>()
        val roots = aiRoots(seen)
        var failure: CaptureResult? = null
        try {
            for (root in roots) {
                val pkg = RelayApps.normalize(root.packageName?.toString().orEmpty())
                var walk = readTree(root, requireVisibleFlag = true)
                // Some apps report on-screen nodes as invisible. Retry using screen bounds instead.
                if (walk.lines.isEmpty()) walk = readTree(root, requireVisibleFlag = false)
                val text = walk.lines.joinToString("\n").trim()
                if (text.length >= 4) return CaptureResult.Ok(pkg, text)
                if (failure == null) failure = CaptureResult.NoText(pkg, walk.nodes)
            }
        } catch (_: Exception) {
        } finally {
            roots.forEach { recycle(it) }
        }
        return failure
            ?: if (seen.isEmpty()) CaptureResult.NoWindow else CaptureResult.WrongWindow(seen.toList())
    }

    private fun readTree(root: AccessibilityNodeInfo, requireVisibleFlag: Boolean): Walk {
        val metrics = resources.displayMetrics
        val screen = Rect(0, 0, metrics.widthPixels, metrics.heightPixels * 2)
        root.getBoundsInScreen(screen)
        val walk = Walk(screen, requireVisibleFlag)
        collectText(root, walk, 0)
        return walk
    }

    private fun collectText(node: AccessibilityNodeInfo, walk: Walk, depth: Int) {
        if (depth > MAX_TREE_DEPTH || walk.nodes >= MAX_NODES || walk.lines.size >= MAX_LINES) return
        walk.nodes++
        if (node.isPassword) return

        val onScreen = if (walk.requireVisibleFlag) {
            node.isVisibleToUser
        } else {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            !bounds.isEmpty && Rect.intersects(bounds, walk.screen)
        }

        if (onScreen && !node.isEditable) {
            val text = node.text?.toString()?.trim().orEmpty()
            val candidate = text.ifEmpty {
                val description = node.contentDescription?.toString()?.trim().orEmpty()
                val minLength = if (node.isClickable) 40 else 12
                if (description.length >= minLength) description else ""
            }
            if (candidate.isNotEmpty() &&
                candidate.lowercase() !in ignoredUiWords &&
                walk.lines.lastOrNull() != candidate &&
                (candidate.length < 30 || walk.seenLong.add(candidate))
            ) {
                walk.lines.add(candidate)
            }
        }

        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            try {
                collectText(child, walk, depth + 1)
            } finally {
                recycle(child)
            }
        }
    }

    // ---------- Router ----------

    private fun watchDraft(event: AccessibilityEvent, pkg: String) {
        if (!RelayPrefs.isRouterEnabled(this)) return
        if (System.currentTimeMillis() < RelayState.routerQuietUntilMs) return
        val source = try {
            event.source
        } catch (_: Exception) {
            null
        } ?: return
        try {
            if (!source.isEditable || !source.isVisibleToUser || source.isPassword || source.isShowingHintText) {
                return
            }
            // Don't watch ordinary Google searches, only Gemini inside the Google app.
            if (event.packageName?.toString() == RelayApps.GOOGLE_APP_PKG && !isGeminiScreen()) return
            draftText = source.text?.toString()?.trim().orEmpty()
            draftPackage = pkg
            mainHandler.removeCallbacks(routerRunnable)
            mainHandler.postDelayed(routerRunnable, ROUTER_DEBOUNCE_MS)
        } finally {
            recycle(source)
        }
    }

    private fun evaluateDraft() {
        val draft = draftText
        if (draft.length < MIN_DRAFT_CHARS || RelayHandoff.wordCount(draft) < MIN_DRAFT_WORDS) return
        if (System.currentTimeMillis() < RelayState.routerQuietUntilMs) return
        if (draft.contains("--- Context ---") || draft == RelayState.lastFormattedPrompt.trim()) return
        if (currentPackage() != draftPackage) return
        val suggestion = RelayRouter.suggest(draft, draftPackage) ?: return
        if (!RelayApps.isInstalled(this, suggestion.target.packageName)) return
        RelayOverlayService.instance?.showRouterPill(suggestion, draft)
    }

    // ---------- Auto-paste ----------

    fun schedulePaste() {
        if (pasteScheduled || RelayState.pendingHandoff == null) return
        pasteScheduled = true
        pasteRetryCount = 0
        mainHandler.removeCallbacks(pasteRunnable)
        mainHandler.postDelayed(pasteRunnable, INITIAL_PASTE_DELAY_MS)
    }

    private fun attemptPendingPaste() {
        val pending = RelayState.pendingHandoff
        if (pending == null) {
            resetPaste()
            return
        }
        if (System.currentTimeMillis() > pending.expiresAtMs) {
            finishPaste("Auto-paste timed out. Prompt is in your clipboard")
            return
        }

        val roots = aiRoots(mutableSetOf())
        var editable: AccessibilityNodeInfo? = null
        try {
            val root = roots.firstOrNull {
                RelayApps.normalize(it.packageName?.toString().orEmpty()) == pending.targetPackage
            }
            editable = root?.let { findEditable(it) }
            if (editable != null && paste(editable, pending.promptText)) {
                RelayState.routerQuietUntilMs = System.currentTimeMillis() + 3_000L
                finishPaste("Pasted into ${pending.targetLabel}. Review and tap Send")
            } else {
                retryPaste()
            }
        } catch (_: Exception) {
            retryPaste()
        } finally {
            recycle(editable)
            roots.forEach { recycle(it) }
        }
    }

    private fun paste(editable: AccessibilityNodeInfo, prompt: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
        }
        if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        RelayHandoff.copyToClipboard(this, prompt)
        return editable.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun retryPaste() {
        if (pasteRetryCount >= MAX_PASTE_RETRIES) {
            finishPaste("Auto-paste missed the input box. Prompt is in your clipboard")
        } else {
            pasteRetryCount++
            mainHandler.postDelayed(pasteRunnable, RETRY_PASTE_DELAY_MS)
        }
    }

    private fun finishPaste(message: String) {
        RelayState.pendingHandoff = null
        resetPaste()
        RelayState.lastPasteStatus = message
        RelayState.notifyChanged()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun resetPaste() {
        pasteScheduled = false
        pasteRetryCount = 0
        mainHandler.removeCallbacks(pasteRunnable)
    }

    private fun findEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val best = Editable()
        searchEditable(root, best, 0, intArrayOf(0))
        return best.node
    }

    private fun searchEditable(node: AccessibilityNodeInfo, best: Editable, depth: Int, count: IntArray) {
        if (depth > MAX_TREE_DEPTH || count[0] >= MAX_NODES) return
        count[0]++

        val isInput = node.isEditable || node.className?.toString().orEmpty().contains("EditText")
        if (isInput && node.isVisibleToUser && node.isEnabled && !node.isPassword) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() >= 80 && bounds.height() >= 24) {
                var score = bounds.bottom
                if (node.isEditable) score += 400
                if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) score += 300
                if (bounds.width() >= 300) score += 200
                if (score > best.score) {
                    recycle(best.node)
                    best.node = copy(node)
                    best.score = score
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                searchEditable(child, best, depth + 1, count)
            } finally {
                recycle(child)
            }
        }
    }

    // ---------- Node helpers and lifecycle ----------

    @Suppress("DEPRECATION")
    private fun copy(node: AccessibilityNodeInfo): AccessibilityNodeInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AccessibilityNodeInfo(node)
        } else {
            AccessibilityNodeInfo.obtain(node)
        }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) node?.recycle()
    }

    @Suppress("DEPRECATION")
    private fun recycle(window: AccessibilityWindowInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) window.recycle()
    }

    private fun shutDown() {
        resetPaste()
        mainHandler.removeCallbacks(routerRunnable)
        draftText = ""
        if (instance === this) instance = null
        RelayState.notifyChanged()
    }

    override fun onInterrupt() {
        resetPaste()
        mainHandler.removeCallbacks(routerRunnable)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        super.onDestroy()
    }
}
