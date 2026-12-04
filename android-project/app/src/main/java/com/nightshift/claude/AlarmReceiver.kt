package com.nightshift.claude

import android.app.*
import android.app.KeyguardManager
import android.content.*
import android.os.Build

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val p = context.getSharedPreferences("nightshift", Context.MODE_PRIVATE)
        if (!p.getBoolean("scheduled", false)) return
        p.edit().putBoolean("pending", true).apply()

        val unlock = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val openApp = PendingIntent.getActivity(
            context, 202, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, "nightshift")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Claude NightShift is ready")
            .setContentText(if (unlock) "Waiting for you to unlock your phone." else "Tap to continue the scheduled Claude task.")
            .setContentIntent(openApp).setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(202, notification)
    }
}
