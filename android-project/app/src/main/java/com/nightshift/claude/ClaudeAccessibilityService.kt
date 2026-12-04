package com.nightshift.claude

import android.accessibilityservice.AccessibilityService
import android.content.Intent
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
        val edit = findEditable(root) ?: return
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

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            val found = node.getChild(i)?.let { findEditable(it) }
            if (found != null) return found
        }
        return null
    }
    override fun onInterrupt() {}
}
