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

        private const val MAX_TREE_DEPTH = 35
        private const val MAX_NODES = 700
        private const val MAX_LINES = 250
        private const val INITIAL_PASTE_DELAY_MS = 850L
        private const val RETRY_PASTE_DELAY_MS = 700L
        private const val MAX_PASTE_RETRIES = 6

        private val ignoredUiWords = setOf(
            "send", "stop", "copy", "edit", "share", "new chat",
            "ask gemini", "message claude", "message chatgpt",
            "good response", "bad response", "regenerate", "search",
            "voice", "like", "dislike", "more options", "attach"
        )
    }

    private class EditableHolder(
        var node: AccessibilityNodeInfo? = null,
        var score: Int = Int.MIN_VALUE
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pasteAttemptInFlight = false
    private var pasteRetryCount = 0

    private val pasteRunnable = Runnable {
        attemptPendingPaste()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        RelayState.notifyChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in RelayApps.ALLOWED_PACKAGES) return

        RelayState.activeAiPackage = pkg

        val now = System.currentTimeMillis()
        val pending = RelayState.pendingHandoff
        if (pending != null) {
            if (now > pending.expiresAtMs) {
                clearPendingWithFallback("Auto-paste timed out — prompt is in your clipboard")
                return
            }
            if (pkg == pending.targetPackage) {
                if (!pasteAttemptInFlight) {
                    pasteAttemptInFlight = true
                    pasteRetryCount = 0
                    mainHandler.removeCallbacks(pasteRunnable)
                    mainHandler.postDelayed(pasteRunnable, INITIAL_PASTE_DELAY_MS)
                }
                return
            }
        }
    }

    // Tapping the RelayAI overlay can make it the "active" window, so search all
    // visible app windows for an AI app instead of trusting rootInActiveWindow.
    private fun findAiRoot(expectedPackage: String? = null): AccessibilityNodeInfo? {
        fun matches(node: AccessibilityNodeInfo): Boolean {
            val pkg = node.packageName?.toString() ?: return false
            return pkg in RelayApps.ALLOWED_PACKAGES &&
                (expectedPackage == null || pkg == expectedPackage)
        }

        try {
            for (window in windows) {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                if (matches(root)) return root
                safeRecycle(root)
            }
        } catch (_: Exception) {
        }

        val active = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null
        if (matches(active)) return active
        safeRecycle(active)
        return null
    }

    fun currentPackage(): String? {
        val root = findAiRoot() ?: return null
        val pkg = root.packageName?.toString()
        safeRecycle(root)
        return pkg
    }

    fun captureCurrentScreenText(expectedPackage: String? = null): Pair<String, String>? {
        val root = findAiRoot(expectedPackage) ?: return null

        return try {
            val rootPkg = root.packageName?.toString() ?: return null

            val lines = mutableListOf<String>()
            val seenLongLines = HashSet<String>()
            collectVisibleTextLines(root, lines, seenLongLines, 0, intArrayOf(0))

            val joined = lines.joinToString("\n").trim()
            if (joined.length >= 4) rootPkg to joined else null
        } catch (_: Exception) {
            null
        } finally {
            safeRecycle(root)
        }
    }

    private fun collectVisibleTextLines(
        node: AccessibilityNodeInfo,
        outLines: MutableList<String>,
        seenLongLines: HashSet<String>,
        depth: Int,
        counter: IntArray
    ) {
        if (depth > MAX_TREE_DEPTH || counter[0] >= MAX_NODES || outLines.size >= MAX_LINES) return
        counter[0]++

        if (node.isPassword) return

        val shouldReadText = node.isVisibleToUser && !node.isEditable
        if (shouldReadText) {
            val rawText = node.text?.toString()?.trim()
            val candidate = if (!rawText.isNullOrEmpty()) {
                rawText
            } else if (!node.isClickable) {
                node.contentDescription?.toString()?.trim()?.takeIf { it.length >= 25 }
            } else {
                null
            }

            if (!candidate.isNullOrEmpty()) {
                val lower = candidate.lowercase()
                val isUiNoise = lower in ignoredUiWords
                val isAdjacentDup = outLines.isNotEmpty() && outLines.last() == candidate
                val isLongDup = candidate.length >= 30 && !seenLongLines.add(candidate)

                if (!isUiNoise && !isAdjacentDup && !isLongDup) {
                    outLines.add(candidate)
                }
            }
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            try {
                collectVisibleTextLines(child, outLines, seenLongLines, depth + 1, counter)
            } finally {
                safeRecycle(child)
            }
        }
    }

    private fun attemptPendingPaste() {
        val pending = RelayState.pendingHandoff
        if (pending == null) {
            resetPasteFlags()
            return
        }

        if (System.currentTimeMillis() > pending.expiresAtMs) {
            clearPendingWithFallback("Auto-paste timed out — prompt is in your clipboard")
            return
        }

        val root = findAiRoot(pending.targetPackage)

        if (root == null) {
            scheduleNextRetry()
            return
        }

        var editable: AccessibilityNodeInfo? = null
        try {
            editable = findBestEditableNode(root)
            if (editable == null) {
                scheduleNextRetry()
                return
            }

            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    pending.promptText
                )
            }

            var pasted = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!pasted) {
                editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                pasted = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            if (!pasted) {
                RelayHandoff.copyToClipboard(this, pending.promptText)
                editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                pasted = editable.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }

            if (pasted) {
                RelayState.pendingHandoff = null
                resetPasteFlags()
                RelayState.lastPasteStatus = "Auto-pasted into ${pending.targetLabel} — review & tap Send"
                RelayState.notifyChanged()
                Toast.makeText(
                    this,
                    "Pasted into ${pending.targetLabel} — review & tap Send",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                scheduleNextRetry()
            }
        } catch (_: Exception) {
            scheduleNextRetry()
        } finally {
            safeRecycle(editable)
            safeRecycle(root)
        }
    }

    private fun scheduleNextRetry() {
        if (pasteRetryCount >= MAX_PASTE_RETRIES) {
            clearPendingWithFallback("Auto-paste missed input box — prompt is in your clipboard")
        } else {
            pasteRetryCount++
            mainHandler.postDelayed(pasteRunnable, RETRY_PASTE_DELAY_MS)
        }
    }

    private fun clearPendingWithFallback(message: String) {
        RelayState.pendingHandoff = null
        resetPasteFlags()
        RelayState.lastPasteStatus = message
        RelayState.notifyChanged()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun resetPasteFlags() {
        pasteAttemptInFlight = false
        pasteRetryCount = 0
        mainHandler.removeCallbacks(pasteRunnable)
    }

    private fun findBestEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val holder = EditableHolder()
        traverseForEditable(root, holder, 0, intArrayOf(0))
        return holder.node
    }

    private fun traverseForEditable(
        node: AccessibilityNodeInfo,
        holder: EditableHolder,
        depth: Int,
        counter: IntArray
    ) {
        if (depth > MAX_TREE_DEPTH || counter[0] >= MAX_NODES) return
        counter[0]++

        val className = node.className?.toString().orEmpty()
        val isEditableCandidate = node.isVisibleToUser &&
            node.isEnabled &&
            !node.isPassword &&
            (node.isEditable || className.contains("EditText", ignoreCase = true))

        if (isEditableCandidate) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() >= 80 && bounds.height() >= 24) {
                var score = bounds.bottom
                if (node.isEditable) score += 400
                if (supportsSetText(node)) score += 300
                if (bounds.width() >= 300) score += 200

                if (score > holder.score) {
                    val previous = holder.node
                    holder.node = copyNode(node)
                    holder.score = score
                    safeRecycle(previous)
                }
            }
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            try {
                traverseForEditable(child, holder, depth + 1, counter)
            } finally {
                safeRecycle(child)
            }
        }
    }

    private fun supportsSetText(node: AccessibilityNodeInfo): Boolean {
        return node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    }

    private fun copyNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AccessibilityNodeInfo(node)
        } else {
            @Suppress("DEPRECATION")
            AccessibilityNodeInfo.obtain(node)
        }
    }

    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    override fun onInterrupt() {
        resetPasteFlags()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        resetPasteFlags()
        instance = null
        RelayState.notifyChanged()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        resetPasteFlags()
        instance = null
        RelayState.notifyChanged()
        super.onDestroy()
    }
}
