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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        @Volatile
        var running = false
        val DEFAULT_MS = intArrayOf(0, 100, 250, 500)
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences

    // index 1..3 = delay icons, 4 = settings icon
    private val balls = arrayOfNulls<TextView>(5)
    private val lps = arrayOfNulls<WindowManager.LayoutParams>(5)
    private val labels = arrayOfNulls<TextView>(4)
    private var panel: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null

    @Volatile
    private var active = 0

    @Volatile
    private var appliedMs = 0
    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    private fun msOf(i: Int) = prefs.getInt("ms$i", DEFAULT_MS[i])
    private fun accent() = prefs.getInt("accent", Color.parseColor("#1DB954"))
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val reapply = Runnable {
        val a = active
        if (a > 0) {
            val ms = msOf(a)
            if (ms != appliedMs) {
                appliedMs = ms
                Thread { NetShell.enable(ms) }.start()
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
        for (i in 1..4) removeBall(i)
        Thread { NetShell.disableAll() }.start()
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
        val n = prefs.getInt("mode", 3).coerceIn(1, 3)
        for (i in 1..3) {
            if (i <= n) ensureBall(i) else removeBall(i)
        }
        ensureBall(4)
        if (active > n) {
            active = 0
            Thread { NetShell.disableAll() }.start()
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
        bg.shape = GradientDrawable.OVAL
        if (i == 4) {
            bg.setColor(Color.parseColor("#2A2F3A"))
            bg.setStroke(dp(2), acc)
            tv.text = "\u2699"
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * 0.5f)
        } else {
            val ms = msOf(i)
            bg.setColor(if (active == i) acc else Color.parseColor("#3A3F4B"))
            bg.setStroke(dp(2), Color.WHITE)
            tv.text = "$ms\nms"
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * (if (ms >= 1000) 0.22f else 0.26f))
        }
        tv.background = bg
        tv.alpha = alpha / 100f
        try {
            wm.updateViewLayout(tv, p)
        } catch (_: Exception) {
        }
    }

    private fun styleAll() {
        for (i in 1..4) styleBall(i)
        updateLabels()
    }

    private fun onTap(i: Int) {
        if (i == 4) {
            if (panel == null) showPanel() else hidePanel()
        } else {
            toggleDelay(i)
        }
    }

    /** Tapping an icon turns its delay on. Tapping the active icon turns it off.
     *  Tapping a different icon while one is on switches to the new delay. */
    private fun toggleDelay(i: Int) {
        if (!busy.compareAndSet(false, true)) return
        val ms = msOf(i)
        Thread {
            var failed = false
            if (active == i) {
                NetShell.disableAll()
                active = 0
            } else {
                if (NetShell.enable(ms)) {
                    active = i
                    appliedMs = ms
                } else {
                    failed = true
                }
            }
            main.post {
                styleAll()
                if (failed) {
                    Toast.makeText(
                        this,
                        "Could not apply delay. Open the app and run Kernel Support Check.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                busy.set(false)
            }
        }.start()
    }

    // ---------------------------------------------------------------- live panel

    private fun updateLabels() {
        for (i in 1..3) {
            labels[i]?.text = "Delay $i:  ${msOf(i)} ms" + (if (active == i) "   \u25CF ON" else "")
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
        val n = prefs.getInt("mode", 3).coerceIn(1, 3)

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

        for (i in 1..n) {
            val lab = TextView(this)
            lab.setTextColor(Color.WHITE)
            lab.textSize = 14f
            lab.typeface = Typeface.DEFAULT_BOLD
            lab.setPadding(0, dp(10), 0, dp(2))
            labels[i] = lab
            box.addView(lab)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL

            val minus = stepButton("\u2212")
            val plus = stepButton("+")
            val seek = SeekBar(this)
            seek.max = 143
            seek.progress = (msOf(i) - 10) / 10
            seek.progressTintList = ColorStateList.valueOf(acc)
            seek.thumbTintList = ColorStateList.valueOf(acc)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                    prefs.edit().putInt("ms$i", 10 + progress * 10).apply()
                    styleBall(i)
                    updateLabels()
                    if (active == i) scheduleReapply()
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            minus.setOnClickListener { seek.progress = (seek.progress - 1).coerceAtLeast(0) }
            plus.setOnClickListener { seek.progress = (seek.progress + 1).coerceAtMost(143) }

            row.addView(minus)
            row.addView(seek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(plus)
            box.addView(row)
        }

        val off = TextView(this)
        off.text = "TURN OFF DELAY"
        off.gravity = Gravity.CENTER
        off.setTextColor(Color.WHITE)
        off.typeface = Typeface.DEFAULT_BOLD
        off.textSize = 13f
        off.background = rounded(Color.parseColor("#E5484D"), dp(10))
        off.setPadding(0, dp(10), 0, dp(10))
        off.setOnClickListener {
            active = 0
            Thread { NetShell.disableAll() }.start()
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
    }
}
