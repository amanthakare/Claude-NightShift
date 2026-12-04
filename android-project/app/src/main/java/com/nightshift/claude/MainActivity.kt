package com.nightshift.claude

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*
import java.util.Calendar

private const val BG = 0xFF0F1220.toInt()
private const val CARD = 0xFF1A1E31.toInt()
private const val FIELD = 0xFF242942.toInt()
private const val ACCENT = 0xFF8B7CF6.toInt()
private const val TEXT = 0xFFF2F3FA.toInt()
private const val MUTED = 0xFFA3A8C3.toInt()
private const val GOOD = 0xFF5FD6A0.toInt()
private const val WARN = 0xFFF5C064.toInt()

class MainActivity : Activity() {
    private lateinit var url: EditText
    private lateinit var prompt: EditText
    private lateinit var clock: TextView
    private lateinit var day: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var autoSend: Switch
    private lateinit var checklist: LinearLayout
    private lateinit var cancel: Button
    private var hour = 3
    private var minute = 20

    private val prefs by lazy { getSharedPreferences("nightshift", MODE_PRIVATE) }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createChannel()
        hour = savedInstanceState?.getInt("hour") ?: prefs.getInt("hour", 3)
        minute = savedInstanceState?.getInt("minute") ?: prefs.getInt("minute", 20)

        val page = column().apply { setPadding(dp(20), dp(24), dp(20), dp(32)) }
        page.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) },
            LinearLayout.LayoutParams(dp(64), dp(64)))
        page.addView(text("NightShift", 28f, TEXT, true), spaced(12))
        page.addView(text("Send a prompt to Claude while you rest", 14f, MUTED), spaced(4))

        val status = card(page)
        statusTitle = text("", 18f, TEXT, true)
        statusDetail = text("", 14f, MUTED)
        status.addView(statusTitle)
        status.addView(statusDetail, spaced(6))

        val chat = card(page, "Chat link")
        url = field("https://claude.ai/chat/…", prefs.getString("url", "") ?: "")
        url.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        chat.addView(url, spaced(10))

        val message = card(page, "Prompt")
        prompt = field("What should Claude do?", prefs.getString("prompt", "resume") ?: "resume")
        prompt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        prompt.minLines = 3
        prompt.gravity = Gravity.TOP
        message.addView(prompt, spaced(10))

        val timing = card(page, "Send at")
        clock = text("", 48f, TEXT, true).apply {
            gravity = Gravity.CENTER
            background = pressable(FIELD)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                TimePickerDialog(this@MainActivity, { _, h, m -> setTime(h, m) }, hour, minute,
                    DateFormat.is24HourFormat(this@MainActivity)).show()
            }
        }
        timing.addView(clock, spaced(10))
        day = text("", 13f, MUTED).apply { gravity = Gravity.CENTER }
        timing.addView(day, spaced(8))
        val quick = LinearLayout(this)
        listOf("+5 min" to 5, "+1 hour" to 60, "+5 hours" to 300).forEachIndexed { i, (label, mins) ->
            val chip = button(label, FIELD) {
                val c = Calendar.getInstance().apply { add(Calendar.MINUTE, mins) }
                setTime(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
            }
            quick.addView(chip, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
        timing.addView(quick, spaced(12))
        autoSend = Switch(this).apply {
            text = "Send automatically"
            textSize = 15f
            setTextColor(TEXT)
            isChecked = prefs.getBoolean("autoSend", true)
        }
        timing.addView(autoSend, spaced(16))

        page.addView(button("Schedule prompt", ACCENT) { scheduleTask() }, spaced(20, dp(56)))
        cancel = button("Cancel scheduled task", CARD) { cancelTask() }
        page.addView(cancel, spaced(10, dp(48)))

        checklist = card(page, "Setup")
        page.addView(text(
            "Keep your screen lock on. If the phone is locked at the set time, the prompt waits until you unlock it.",
            12f, MUTED), spaced(16))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(page)
        }
        // Android 15 draws behind the system bars, so pad around them and the keyboard.
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        } else {
            scroll.fitsSystemWindows = true
        }
        setContentView(scroll)
        setTime(hour, minute)
        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("hour", hour)
        outState.putInt("minute", minute)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun nextTime(h: Int, m: Int) = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
    }

    private fun format(c: Calendar) = DateFormat.getTimeFormat(this).format(c.time)

    private fun setTime(h: Int, m: Int) {
        hour = h
        minute = m
        val next = nextTime(h, m)
        clock.text = format(next)
        val today = next.get(Calendar.DAY_OF_YEAR) == Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        day.text = (if (today) "Today" else "Tomorrow") + " · tap the time to change"
    }

    private fun refresh() {
        val scheduled = prefs.getBoolean("scheduled", false)
        val pending = prefs.getBoolean("pending", false)
        val result = prefs.getString("result", null)
        when {
            pending -> showStatus("Waiting to send", "Unlock your phone to continue.", WARN)
            scheduled -> showStatus(
                "Scheduled for " + format(nextTime(prefs.getInt("hour", 3), prefs.getInt("minute", 20))),
                prefs.getString("prompt", "") ?: "", GOOD)
            result != null -> showStatus("Last run", result, TEXT)
            else -> showStatus("Nothing scheduled", "Add a chat link, a prompt and a time.", TEXT)
        }
        cancel.visibility = if (scheduled || pending) View.VISIBLE else View.GONE
        refreshChecklist()
    }

    private fun showStatus(title: String, detail: String, color: Int) {
        statusTitle.text = title
        statusTitle.setTextColor(color)
        statusDetail.text = detail
    }

    private fun refreshChecklist() {
        while (checklist.childCount > 1) checklist.removeViewAt(1)
        check("Notifications", getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        check("Exact alarms", canSchedule()) { openAlarmSettings() }
        check("Accessibility service", accessibilityOn()) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun check(name: String, ok: Boolean, fix: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(text((if (ok) "✓  " else "!  ") + name, 15f, if (ok) GOOD else WARN),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (!ok) row.addView(button("Turn on", FIELD, fix), LinearLayout.LayoutParams(-2, dp(40)))
        checklist.addView(row, spaced(10, dp(40)))
    }

    private fun canSchedule() =
        Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun openAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        }
    }

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val mine = ComponentName(this, ClaudeAccessibilityService::class.java)
        return enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == mine } == true
    }

    private fun alarmIntent() = PendingIntent.getBroadcast(this, 101, Intent(this, AlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun scheduleTask() {
        val link = url.text.toString().trim()
        val message = prompt.text.toString().trim()
        if (!link.startsWith("https://claude.ai/")) {
            url.error = "Enter a link that starts with https://claude.ai/"
            url.requestFocus()
            return
        }
        if (message.isEmpty()) {
            prompt.error = "Enter a prompt"
            prompt.requestFocus()
            return
        }
        if (!canSchedule()) {
            toast("Allow exact alarms, then schedule again.")
            openAlarmSettings()
            return
        }
        val next = nextTime(hour, minute)
        getSystemService(AlarmManager::class.java)
            .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, alarmIntent())
        prefs.edit().putString("url", link).putString("prompt", message)
            .putInt("hour", hour).putInt("minute", minute)
            .putBoolean("autoSend", autoSend.isChecked)
            .putBoolean("scheduled", true).putBoolean("pending", false)
            .remove("result").apply()
        setTime(hour, minute)
        toast(if (accessibilityOn()) "Scheduled for " + format(next)
              else "Scheduled. Turn on Accessibility so it can send.")
    }

    private fun cancelTask() {
        getSystemService(AlarmManager::class.java).cancel(alarmIntent())
        prefs.edit().putBoolean("scheduled", false).putBoolean("pending", false).remove("result").apply()
        toast("Task cancelled")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun spaced(top: Int, height: Int = -2) =
        LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(top) }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun pressable(color: Int) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(color, 14), null)

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun card(parent: LinearLayout, title: String? = null): LinearLayout {
        val box = column().apply {
            background = rounded(CARD, 20)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        if (title != null) box.addView(text(title, 13f, MUTED, true))
        parent.addView(box, spaced(16))
        return box
    }

    private fun field(placeholder: String, value: String) = EditText(this).apply {
        hint = placeholder
        setText(value)
        textSize = 15f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        background = rounded(FIELD, 14)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private fun button(label: String, color: Int, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(TEXT)
        background = pressable(color)
        stateListAnimator = null
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { action() }
    }

    private fun createChannel() {
        val channel = NotificationChannel("nightshift", "Claude NightShift", NotificationManager.IMPORTANCE_HIGH)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 22)
        }
    }
}
