package com.nightshift.claude

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Path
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
    private var problem = ""
    private var retried = false
    private var setDirectly = false
    private var tapped = ""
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
                if (stage == Stage.CONFIRM) "Send was tapped but could not be confirmed. $tapped"
                else "Could not send the prompt. $problem"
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
        problem = "The claude.ai page was not visible in Chrome."
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.android.chrome" || !isOnClaude(root)) return
        problem = "The message box was not found."
        val box = findMessageBox(root) ?: return
        val hasPrompt = squash(textOf(box)).contains(squash(prompt))

        when (stage) {
            Stage.TYPE -> {
                setDirectly = false
                if (paste(box, prompt) || setText(box, prompt)) {
                    if (autoSend) moveTo(Stage.SEND)
                    else finish("Prompt entered", "Review it in Claude and tap Send.")
                }
            }
            Stage.SEND -> {
                // Only send while the box holds the scheduled prompt.
                if (!hasPrompt) {
                    problem = "The typed prompt could not be read back from the message box."
                    // Pasting did nothing, so set the text directly instead.
                    if (!setDirectly) {
                        setDirectly = true
                        if (setText(box, prompt)) moveTo(Stage.SEND)
                    }
                    return
                }
                val send = findSendButton(root, box)
                if (send == null) {
                    problem = "No Send button found. Buttons seen: " + buttonNames(root, box)
                    return
                }
                problem = "The Send button did not respond."
                retried = false
                val area = bounds(send)
                tapped = "Button \"${label(send)}\" at ${area.centerX()},${area.centerY()}."
                if (tap(send) || click(send)) moveTo(Stage.CONFIRM)
            }
            Stage.CONFIRM -> if (!hasPrompt) {
                finish("Prompt sent", "Your scheduled prompt was sent to Claude.")
            } else if (!retried && SystemClock.elapsedRealtime() - stageAt >= RETRY_MS) {
                // The prompt is still in the box, so try one click action on the same button.
                findSendButton(root, box)?.let {
                    retried = true
                    click(it)
                }
            }
            Stage.LAUNCH -> {}
        }
    }

    /** Replaces the box contents by pasting, which web editors treat like user input. */
    private fun paste(box: AccessibilityNodeInfo, prompt: String): Boolean {
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        box.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("NightShift prompt", prompt))
        val everything = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, box.text?.length ?: 0)
        }
        box.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, everything)
        return box.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun setText(box: AccessibilityNodeInfo, prompt: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
        }
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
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

    private fun label(node: AccessibilityNodeInfo) =
        (node.contentDescription?.takeIf { it.isNotBlank() } ?: node.text)?.toString()?.trim() ?: ""

    /** An enabled, clearly labelled Send button at or below the top of the message box. */
    private fun findSendButton(root: AccessibilityNodeInfo, box: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val top = bounds(box).top
        val names = setOf("send", "send message", "send prompt", "submit")
        return pageNodes(root).filter { node ->
            node.isEnabled && !node.isEditable && label(node).lowercase() in names &&
                bounds(node).bottom >= top
        }.minByOrNull { bounds(it).top - top }
    }

    /** Names of the buttons around the message box, shown when Send cannot be found. */
    private fun buttonNames(root: AccessibilityNodeInfo, box: AccessibilityNodeInfo): String {
        val top = bounds(box).top
        return pageNodes(root)
            .filter { it.isClickable && !it.isEditable && bounds(it).bottom >= top }
            .joinToString(", ") { node ->
                label(node).ifEmpty { "(unnamed)" }.take(30) + if (node.isEnabled) "" else " [disabled]"
            }.ifEmpty { "none" }.take(300)
    }

    /** Clicks the node, or the closest parent that accepts clicks. */
    private fun click(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        repeat(3) {
            val current = target ?: return false
            if (current.isClickable) return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            target = current.parent
        }
        return false
    }

    /** Touches the middle of the button, like a finger would. */
    private fun tap(node: AccessibilityNodeInfo): Boolean {
        val area = bounds(node)
        if (area.isEmpty) return false
        val path = Path().apply { moveTo(area.exactCenterX(), area.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(gesture, null, null)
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
        const val RETRY_MS = 8000L
        const val TIMEOUT_MS = 90_000L
    }
}
