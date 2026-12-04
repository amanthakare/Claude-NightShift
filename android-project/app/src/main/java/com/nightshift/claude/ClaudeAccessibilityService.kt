package com.nightshift.claude

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Best-effort UI helper. Android/Chrome/Claude UI changes can prevent automation.
 * It does not unlock the device or bypass authentication.
 */
class ClaudeAccessibilityService : AccessibilityService() {
    private enum class Stage { LAUNCH, TYPE, SEND, CONFIRM }

    private var stage = Stage.LAUNCH
    private var startedAt = 0L
    private var stageAt = 0L
    private var ticking = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            ticking = false
            step()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!ticking) step()
    }

    private fun step() {
        val p = getSharedPreferences("nightshift", MODE_PRIVATE)
        if (!p.getBoolean("pending", false)) {
            reset()
            return
        }
        // Wait for the keyguard to be dismissed. Do not attempt to bypass it.
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            if (stage != Stage.LAUNCH) fail("The phone was locked before the task finished.")
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (stage == Stage.LAUNCH) {
            val launch = Intent(Intent.ACTION_VIEW, Uri.parse(p.getString("url", "") ?: "")).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(launch)
            } catch (_: Exception) {
                fail("Chrome could not be opened.")
                return
            }
            startedAt = now
            moveTo(Stage.TYPE)
        } else if (now - startedAt > TIMEOUT_MS) {
            fail(
                if (stage == Stage.CONFIRM) "Send was tapped but could not be confirmed. Check the chat."
                else "Could not send the prompt. Check the chat."
            )
            return
        } else if (now - stageAt >= SETTLE_MS) {
            advance(p.getString("prompt", "resume") ?: "resume", p.getBoolean("autoSend", true))
        }

        if (p.getBoolean("pending", false)) {
            ticking = true
            handler.postDelayed(tick, 1000)
        }
    }

    private fun advance(prompt: String, autoSend: Boolean) {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.android.chrome" || !isOnClaude(root)) return
        val box = findMessageBox(root) ?: return
        val hasPrompt = squash(textOf(box)).contains(squash(prompt))

        when (stage) {
            Stage.TYPE -> {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
                }
                if (box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    if (autoSend) moveTo(Stage.SEND)
                    else finish("Prompt entered", "Review it in Claude and tap Send.")
                }
            }
            Stage.SEND -> {
                // Only send while the box holds the scheduled prompt.
                if (!hasPrompt) return
                val send = findSendButton(root, box) ?: return
                // Tap once only, so a slow page can never receive the prompt twice.
                if (send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) moveTo(Stage.CONFIRM)
            }
            Stage.CONFIRM -> if (!hasPrompt) finish("Prompt sent", "Your scheduled prompt was sent to Claude.")
            Stage.LAUNCH -> {}
        }
    }

    /** True only when Chrome's address bar shows a claude.ai page. */
    private fun isOnClaude(root: AccessibilityNodeInfo): Boolean {
        val bar = root.findAccessibilityNodeInfosByViewId("com.android.chrome:id/url_bar")
            .firstOrNull() ?: return false
        if (bar.isFocused) return false
        val address = bar.text?.toString()?.trim()?.removePrefix("https://") ?: return false
        return address == "claude.ai" || address.startsWith("claude.ai/")
    }

    /** Visible nodes inside the web page, so Chrome's own controls are never used. */
    private fun pageNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo, inPage: Boolean) {
            val page = inPage || node.className?.toString() == "android.webkit.WebView"
            if (page && node.isVisibleToUser) found.add(node)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it, page) }
            }
        }
        walk(root, false)
        return found
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }

    /** The lowest editable field on the page is the message box. */
    private fun findMessageBox(root: AccessibilityNodeInfo) =
        pageNodes(root).filter { it.isEditable && it.isEnabled }.maxByOrNull { bounds(it).bottom }

    /** An enabled, clearly labelled Send button at or below the top of the message box. */
    private fun findSendButton(root: AccessibilityNodeInfo, box: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val top = bounds(box).top
        return pageNodes(root).filter { node ->
            val label = (node.contentDescription ?: node.text)?.toString()?.trim()?.lowercase()
            node.isEnabled && node.isClickable && (label == "send message" || label == "send") &&
                bounds(node).bottom >= top
        }.minByOrNull { bounds(it).top - top }
    }

    private fun textOf(node: AccessibilityNodeInfo): String {
        val own = node.text?.toString() ?: ""
        val children = (0 until node.childCount).joinToString("") { i ->
            node.getChild(i)?.let { textOf(it) } ?: ""
        }
        return own + "\n" + children
    }

    private fun squash(s: String) = s.filterNot { it.isWhitespace() }

    private fun moveTo(next: Stage) {
        stage = next
        stageAt = SystemClock.elapsedRealtime()
    }

    private fun reset() {
        stage = Stage.LAUNCH
        ticking = false
        handler.removeCallbacks(tick)
    }

    private fun fail(reason: String) = finish("NightShift needs your attention", reason)

    private fun finish(title: String, message: String) {
        getSharedPreferences("nightshift", MODE_PRIVATE).edit()
            .putBoolean("pending", false).putBoolean("scheduled", false)
            .putString("result", "$title. $message").apply()
        reset()
        val open = PendingIntent.getActivity(
            this, 203, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "nightshift")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(open).setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(203, n)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private companion object {
        const val SETTLE_MS = 2000L
        const val TIMEOUT_MS = 90_000L
    }
}
