package com.nightshift.claude

import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import java.util.Calendar

class MainActivity : Activity() {
    private lateinit var url: EditText
    private lateinit var time: TimePicker
    private lateinit var prompt: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createChannel()
        val p = getSharedPreferences("nightshift", MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            setBackgroundColor(0xFFF7F8FA.toInt())
        }
        fun label(s: String) {
            layout.addView(TextView(this).apply {
                text = s; textSize = 15f; setTextColor(0xFF27313A.toInt())
                setPadding(0, 18, 0, 8)
            })
        }
        layout.addView(TextView(this).apply {
            text = "Claude NightShift"; textSize = 28f
            setTextColor(0xFF18252D.toInt())
        })
        layout.addView(TextView(this).apply {
            text = "One-time scheduled Claude prompt"; textSize = 14f
            setTextColor(0xFF687782.toInt()); setPadding(0, 4, 0, 18)
        })

        label("Claude conversation URL")
        url = EditText(this).apply {
            hint = "https://claude.ai/chat/…"
            setSingleLine(true)
            setText(p.getString("url", ""))
        }
        layout.addView(url)

        label("Scheduled time")
        time = TimePicker(this).apply {
            setIs24HourView(false)
            hour = p.getInt("hour", 3)
            minute = p.getInt("minute", 20)
        }
        layout.addView(time)

        label("Prompt to submit")
        prompt = EditText(this).apply {
            setText(p.getString("prompt", "resume"))
            minLines = 2
            gravity = Gravity.TOP
        }
        layout.addView(prompt)

        val schedule = Button(this).apply {
            text = "Schedule automation"
            setOnClickListener { scheduleTask() }
        }
        layout.addView(schedule)

        val cancel = Button(this).apply {
            text = "Cancel scheduled task"
            setOnClickListener {
                getSystemService(AlarmManager::class.java).cancel(
                    PendingIntent.getBroadcast(this@MainActivity, 101,
                        Intent(this@MainActivity, AlarmReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
                p.edit().putBoolean("scheduled", false).putBoolean("pending", false).apply()
                status.text = "No task scheduled."
            }
        }
        layout.addView(cancel)

        status = TextView(this).apply {
            textSize = 14f; setTextColor(0xFF42515B.toInt()); setPadding(0, 20, 0, 0)
            text = if (p.getBoolean("scheduled", false)) "A task is scheduled." else "No task scheduled."
        }
        layout.addView(status)

        val permissions = Button(this).apply {
            text = "Open Android permissions"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        layout.addView(permissions)
        val note = TextView(this).apply {
            text = "Keep your phone lock enabled. If the phone is locked at trigger time, the task waits until unlock. Android may still require you to tap a notification to open Chrome."
            textSize = 12f; setTextColor(0xFF687782.toInt()); setPadding(0, 18, 0, 0)
        }
        layout.addView(note)

        setContentView(ScrollView(this).apply { addView(layout) })
        requestNotificationPermission()
    }

    private fun scheduleTask() {
        val link = url.text.toString().trim()
        val message = prompt.text.toString().trim()
        if (!link.startsWith("https://claude.ai/") || message.isBlank()) {
            status.text = "Enter a valid Claude URL and a prompt."
            return
        }
        val p = getSharedPreferences("nightshift", MODE_PRIVATE)
        val h = time.hour
        val m = time.minute
        p.edit().putString("url", link).putString("prompt", message)
            .putInt("hour", h).putInt("minute", m)
            .putBoolean("scheduled", true).putBoolean("pending", false).apply()

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val intent = Intent(this, AlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(this, 101, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am = getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            status.text = "Allow exact alarms, then return and schedule again."
            return
        }
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        status.text = "Scheduled for ${String.format("%02d:%02d", h, m)}. This is a one-time task."
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("nightshift", "Claude NightShift", NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 22)
        }
    }
}
