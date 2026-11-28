package com.delaytool.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        @Volatile
        var running = false
        val DEFAULT_MS = intArrayOf(0, 100, 250, 500)
        const val SETTINGS = 4
        const val BLOCK = 5

        /** Is delay icon i (1..3) switched on in settings? Old 'mode' value is the default. */
        fun isOn(p: SharedPreferences, i: Int): Boolean =
            p.getBoolean("en$i", i <= p.getInt("mode", 3))
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences

    // index 1..3 = delay icons, 4 = settings icon, 5 = No Internet icon
    private val balls = arrayOfNulls<TextView>(6)
    private val lps = arrayOfNulls<WindowManager.LayoutParams>(6)
    private val labels = arrayOfNulls<TextView>(4)
    private val chips = arrayOfNulls<TextView>(6)
    private var panel: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null

    @Volatile
    private var active = 0

    @Volatile
    private var appliedMs = 0

    // one worker keeps root commands in tap order, off the main thread
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun msOf(i: Int): Int = if (i in 1..3) prefs.getInt("ms$i", DEFAULT_MS[i]) else 0
    private fun accent() = prefs.getInt("accent", Color.parseColor("#1DB954"))
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val reapply = Runnable {
        val a = active
        if (a in 1..3) {
            val ms = msOf(a)
            if (ms != appliedMs) {
                appliedMs = ms
                io.execute { NetShell.enable(ms) }
            }
        }
    }

    private fun scheduleReapply() {
        main.removeCallbacks(reapply)
        main.postDelayed(reapply, 350)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startFg()
        io.execute { NetShell.warmUp() }
        if (Settings.canDrawOverlays(this)) {
            syncBalls()
            styleAll()
        } else {
            Toast.makeText(this, "Overlay permission is required", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) return START_NOT_STICKY
        syncBalls()
        styleAll()
        if (panel != null) {
            hidePanel()
            showPanel()
        }
        scheduleReapply()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(reapply)
        hidePanel()
        for (i in 1..5) removeBall(i)
        io.execute {
            NetShell.disableAll(true)
            NetShell.shutdown()
        }
        io.shutdown()
        super.onDestroy()
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun rounded(color: Int, r: Int, stroke: Int = 0, sw: Int = 0): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = r.toFloat()
        if (sw > 0) g.setStroke(sw, stroke)
        return g
    }

    private fun startFg() {
        val ch = "delay_fg"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(ch, "Ping Delay", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else Notification.Builder(this)
        b.setContentTitle("Ping Delay is running")
            .setContentText("Tap a floating icon to switch delay on or off")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi)
        val n = b.build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    // ---------------------------------------------------------------- icons

    private fun syncBalls() {
        for (i in 1..3) {
            if (isOn(prefs, i)) ensureBall(i) else removeBall(i)
        }
        ensureBall(SETTINGS)
        val showBlock = prefs.getBoolean("block", true)
        if (showBlock) ensureBall(BLOCK) else removeBall(BLOCK)
        val a = active
        if ((a in 1..3 && !isOn(prefs, a)) || (a == BLOCK && !showBlock)) {
            active = 0
            appliedMs = 0
            io.execute { NetShell.disableAll() }
        }
    }

    private fun removeBall(i: Int) {
        balls[i]?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        balls[i] = null
        lps[i] = null
    }

    private fun ensureBall(i: Int) {
        if (balls[i] != null) return

        val tv = TextView(this)
        tv.gravity = Gravity.CENTER
        tv.setTextColor(Color.WHITE)
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.includeFontPadding = false

        val p = WindowManager.LayoutParams(
            dp(60), dp(60), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = prefs.getInt("bx$i", dp(16))
        p.y = prefs.getInt("by$i", dp(160) + (i - 1) * dp(72))

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        val slop = dp(8)

        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        try {
                            wm.updateViewLayout(v, p)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt("bx$i", p.x).putInt("by$i", p.y).apply()
                    } else {
                        onTap(i)
                    }
                    true
                }
                else -> false
            }
        }

        balls[i] = tv
        lps[i] = p
        try {
            wm.addView(tv, p)
        } catch (e: Exception) {
            balls[i] = null
            lps[i] = null
        }
    }

    private fun styleBall(i: Int) {
        val tv = balls[i] ?: return
        val p = lps[i] ?: return
        val size = prefs.getInt("size", 60)
        val alpha = prefs.getInt("alpha", 90)
        val px = dp(size)
        p.width = px
        p.height = px
        val acc = accent()

        val bg = GradientDrawable()
        if (prefs.getInt("shape", 0) == 1) {
            bg.shape = GradientDrawable.RECTANGLE
            bg.cornerRadius = px * 0.28f
        } else {
            bg.shape = GradientDrawable.OVAL
        }
        val off = prefs.getInt("offcolor", Color.parseColor("#3A3F4B"))
        val blockCol = prefs.getInt("blockcolor", Color.parseColor("#E5484D"))
        val bw = dp(prefs.getInt("border", 2))
        if (i == SETTINGS) {
            bg.setColor(Color.parseColor("#2A2F3A"))
            if (bw > 0) bg.setStroke(bw, acc)
            tv.text = "\u2699"
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * 0.5f)
        } else if (i == BLOCK) {
            bg.setColor(if (active == BLOCK) blockCol else off)
            if (bw > 0) bg.setStroke(bw, Color.WHITE)
            tv.text = "NO\nNET"
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * 0.26f)
        } else {
            val ms = msOf(i)
            bg.setColor(if (active == i) acc else off)
            if (bw > 0) bg.setStroke(bw, Color.WHITE)
            tv.text = "$ms\nms"
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * (if (ms >= 10000) 0.19f else if (ms >= 1000) 0.22f else 0.26f))
        }
        tv.background = bg
        tv.alpha = alpha / 100f
        try {
            wm.updateViewLayout(tv, p)
        } catch (_: Exception) {
        }
    }

    private fun styleAll() {
        for (i in 1..5) styleBall(i)
        updateLabels()
    }

    private fun onTap(i: Int) {
        if (prefs.getBoolean("vib", false)) {
            @Suppress("DEPRECATION")
            balls[i]?.performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS,
                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        }
        if (i == SETTINGS) {
            if (panel == null) showPanel() else hidePanel()
        } else {
            toggleDelay(i)
        }
    }

    /** Tapping an icon turns it on. Tapping the active icon turns it off.
     *  Tapping another icon while one is on switches to it.
     *  The icon changes instantly; the root command runs in the background. */
    private fun toggleDelay(i: Int) {
        val turningOff = active == i
        active = if (turningOff) 0 else i
        appliedMs = if (turningOff || i == BLOCK) 0 else msOf(i)
        styleAll()

        val ms = msOf(i)
        io.execute {
            val ok = when {
                turningOff -> {
                    NetShell.disableAll()
                    true
                }
                i == BLOCK -> NetShell.blockAll()
                else -> NetShell.enable(ms)
            }
            if (!ok) {
                main.post {
                    if (active == i) {
                        active = 0
                        styleAll()
                    }
                    Toast.makeText(
                        this,
                        "Could not apply. Open the app and run Kernel Support Check.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- live panel

    private fun updateLabels() {
        for (i in 1..3) {
            labels[i]?.text = "Delay $i:  ${msOf(i)} ms" + (if (active == i) "   \u25CF ON" else "")
        }
    }

    private fun updateChips() {
        for (i in 1..3) {
            val c = chips[i] ?: continue
            val on = isOn(prefs, i)
            c.text = if (on) "ICON ON" else "ICON OFF"
            c.setTextColor(Color.WHITE)
            c.background = rounded(if (on) accent() else Color.parseColor("#3A3F4B"), dp(8))
        }
        chips[BLOCK]?.let { c ->
            val on = prefs.getBoolean("block", true)
            c.text = if (on) "ICON ON" else "ICON OFF"
            c.setTextColor(Color.WHITE)
            c.background = rounded(if (on) accent() else Color.parseColor("#3A3F4B"), dp(8))
        }
    }

    private fun stepButton(sym: String): TextView {
        val t = TextView(this)
        t.text = sym
        t.textSize = 20f
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.background = rounded(Color.parseColor("#2A2F3A"), dp(10))
        t.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        return t
    }

    private fun showPanel() {
        if (panel != null) return
        val acc = accent()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(8), dp(14), dp(14))
        box.background = rounded(Color.parseColor("#F2161A21"), dp(18), acc, dp(2))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL

        val title = TextView(this)
        title.text = "LIVE DELAY CONTROL  (drag me)"
        title.setTextColor(acc)
        title.typeface = Typeface.DEFAULT_BOLD
        title.textSize = 12f
        title.setPadding(0, dp(8), 0, dp(8))
        header.addView(
            title,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val close = TextView(this)
        close.text = "\u2715"
        close.setTextColor(Color.WHITE)
        close.textSize = 18f
        close.setPadding(dp(14), dp(4), dp(4), dp(4))
        close.setOnClickListener { hidePanel() }
        header.addView(close)
        box.addView(header)

        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        title.setOnTouchListener { _, e ->
            val p = panelLp
            if (p == null) {
                false
            } else {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = p.x
                        sy = p.y
                        tx = e.rawX
                        ty = e.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = sx + (e.rawX - tx).toInt()
                        p.y = sy + (e.rawY - ty).toInt()
                        try {
                            wm.updateViewLayout(box, p)
                        } catch (_: Exception) {
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        prefs.edit().putInt("px", p.x).putInt("py", p.y).apply()
                        true
                    }
                    else -> false
                }
            }
        }

        for (i in 1..3) {
            val head = LinearLayout(this)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            head.setPadding(0, dp(10), 0, dp(2))

            val lab = TextView(this)
            lab.setTextColor(Color.WHITE)
            lab.textSize = 14f
            lab.typeface = Typeface.DEFAULT_BOLD
            labels[i] = lab
            head.addView(lab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val chip = TextView(this)
            chip.textSize = 11f
            chip.typeface = Typeface.DEFAULT_BOLD
            chip.gravity = Gravity.CENTER
            chip.setPadding(dp(10), dp(5), dp(10), dp(5))
            chips[i] = chip
            chip.setOnClickListener {
                prefs.edit().putBoolean("en$i", !isOn(prefs, i)).apply()
                syncBalls()
                styleAll()
                updateChips()
            }
            head.addView(chip)
            box.addView(head)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL

            val minus = stepButton("\u2212")
            val plus = stepButton("+")
            val seek = SeekBar(this)
            seek.max = 1000
            seek.progress = msOf(i) / 10
            seek.progressTintList = ColorStateList.valueOf(acc)
            seek.thumbTintList = ColorStateList.valueOf(acc)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                    prefs.edit().putInt("ms$i", progress * 10).apply()
                    styleBall(i)
                    updateLabels()
                    if (active == i) scheduleReapply()
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            minus.setOnClickListener { seek.progress = (seek.progress - 1).coerceAtLeast(0) }
            plus.setOnClickListener { seek.progress = (seek.progress + 1).coerceAtMost(1000) }

            row.addView(minus)
            row.addView(seek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(plus)
            box.addView(row)
        }

        val bhead = LinearLayout(this)
        bhead.orientation = LinearLayout.HORIZONTAL
        bhead.gravity = Gravity.CENTER_VERTICAL
        bhead.setPadding(0, dp(14), 0, 0)
        val blab = TextView(this)
        blab.text = "No Internet icon"
        blab.setTextColor(Color.WHITE)
        blab.textSize = 14f
        blab.typeface = Typeface.DEFAULT_BOLD
        bhead.addView(blab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val bchip = TextView(this)
        bchip.textSize = 11f
        bchip.typeface = Typeface.DEFAULT_BOLD
        bchip.gravity = Gravity.CENTER
        bchip.setPadding(dp(10), dp(5), dp(10), dp(5))
        chips[BLOCK] = bchip
        bchip.setOnClickListener {
            prefs.edit().putBoolean("block", !prefs.getBoolean("block", true)).apply()
            syncBalls()
            styleAll()
            updateChips()
        }
        bhead.addView(bchip)
        box.addView(bhead)

        val off = TextView(this)
        off.text = "TURN OFF / RESTORE NORMAL"
        off.gravity = Gravity.CENTER
        off.setTextColor(Color.WHITE)
        off.typeface = Typeface.DEFAULT_BOLD
        off.textSize = 13f
        off.background = rounded(Color.parseColor("#E5484D"), dp(10))
        off.setPadding(0, dp(10), 0, dp(10))
        off.setOnClickListener {
            active = 0
            appliedMs = 0
            io.execute { NetShell.disableAll() }
            styleAll()
        }
        val olp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        olp.topMargin = dp(14)
        box.addView(off, olp)

        val p = WindowManager.LayoutParams(
            dp(300), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = prefs.getInt("px", dp(90))
        p.y = prefs.getInt("py", dp(120))

        panel = box
        panelLp = p
        try {
            wm.addView(box, p)
        } catch (e: Exception) {
            panel = null
            panelLp = null
        }
        updateLabels()
        updateChips()
    }

    private fun hidePanel() {
        panel?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        panelLp = null
        for (i in 0..3) labels[i] = null
        for (i in 0..5) chips[i] = null
    }
}
