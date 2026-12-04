package com.nightshift.claude

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Best-effort UI helper. Android/Chrome/Claude UI changes can prevent automation.
 * It does not unlock the device or bypass authentication.
 */
class ClaudeAccessibilityService : AccessibilityService() {
    private var launchedForPendingTask = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = getSharedPreferences("nightshift", MODE_PRIVATE)
        if (!p.getBoolean("pending", false)) {
            launchedForPendingTask = false
            return
        }

        // Wait for the keyguard to be dismissed. Do not attempt to bypass it.
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (km.isKeyguardLocked) return

        // Launch Chrome only once after unlock. Android may still block background launches;
        // in that case the notification/main app must be used to continue.
        if (!launchedForPendingTask) {
            launchedForPendingTask = true
            val url = p.getString("url", "") ?: return
            val launch = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try { startActivity(launch) } catch (_: Exception) { launchedForPendingTask = false }
            return
        }

        // Do not submit blindly. Wait for Chrome's page to expose an editable field.
        if (event?.packageName?.toString() != "com.android.chrome") return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.android.chrome" || !isOnClaude(root)) return
        val edit = findMessageBox(root) ?: return
        val prompt = p.getString("prompt", "resume") ?: "resume"
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
        }
        if (edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            // Intentionally do not auto-click an ambiguous send control in this starter build.
            p.edit().putBoolean("pending", false).putBoolean("scheduled", false).apply()
            val n = android.app.Notification.Builder(this, "nightshift")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Prompt entered in Claude")
                .setContentText("Please review and tap Send if it has not been submitted.")
                .build()
            getSystemService(android.app.NotificationManager::class.java).notify(203, n)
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

    /**
     * Only fields inside the web page count, so Chrome's address bar and find bar are
     * never used. If the page has several, the lowest one on screen is the message box.
     */
    private fun findMessageBox(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo, inPage: Boolean) {
            val page = inPage || node.className?.toString() == "android.webkit.WebView"
            if (page && node.isEditable && node.isEnabled && node.isVisibleToUser) found.add(node)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it, page) }
            }
        }
        walk(root, false)
        return found.maxByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.bottom }
    }
    override fun onInterrupt() {}
}
