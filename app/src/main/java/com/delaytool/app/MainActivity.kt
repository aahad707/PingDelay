package com.delaytool.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var out: TextView
    private var accent = 0

    private val cardColor = Color.parseColor("#1A1D24")
    private val fieldColor = Color.parseColor("#262A33")
    private val muted = Color.parseColor("#9AA0A6")
    private val danger = Color.parseColor("#E5484D")

    private val segViews = ArrayList<TextView>()
    private val rows = arrayOfNulls<LinearLayout>(4)

    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = r.toFloat()
        return g
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = sizeSp
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    private fun card(title: String): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(14), dp(16), dp(16))
        c.background = rounded(cardColor, dp(16))
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.topMargin = dp(14)
        root.addView(c, lp)
        c.addView(label(title, 12f, accent, true))
        return c
    }

    private fun button(text: String, color: Int, action: () -> Unit): TextView {
        val b = label(text, 14f, Color.WHITE, true)
        b.gravity = Gravity.CENTER
        b.background = rounded(color, dp(12))
        b.setOnClickListener { action() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        accent = prefs.getInt("accent", Color.parseColor("#1DB954"))

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#0F1115"))
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(24), dp(16), dp(32))
        scroll.addView(root)
        setContentView(scroll)

        buildHeader()
        buildIcons()
        buildDelays()
        buildAppearance()
        buildTools()
        styleSegments()
    }

    private fun buildHeader() {
        root.addView(label("Ping Delay", 30f, Color.WHITE, true))
        val sub = label("Floating latency injector  \u2022  root required", 13f, muted)
        sub.setPadding(0, dp(2), 0, 0)
        root.addView(sub)
    }

    private fun buildIcons() {
        val c = card("FLOATING ICONS")
        val hint = label("How many delay icons to show (a settings icon is always added)", 13f, muted)
        hint.setPadding(0, dp(6), 0, dp(10))
        c.addView(hint)

        val seg = LinearLayout(this)
        seg.orientation = LinearLayout.HORIZONTAL
        segViews.clear()
        for (n in 1..3) {
            val t = label("$n", 18f, Color.WHITE, true)
            t.gravity = Gravity.CENTER
            t.setOnClickListener {
                prefs.edit().putInt("mode", n).apply()
                styleSegments()
                refreshService()
            }
            segViews.add(t)
            val lp = LinearLayout.LayoutParams(0, dp(48), 1f)
            if (n < 3) lp.marginEnd = dp(8)
            seg.addView(t, lp)
        }
        c.addView(seg)

        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        val startLp = LinearLayout.LayoutParams(0, dp(50), 1f)
        startLp.marginEnd = dp(8)
        btns.addView(button("START", accent) { startBall() }, startLp)
        btns.addView(
            button("STOP", danger) { stopService(Intent(this, FloatingService::class.java)) },
            LinearLayout.LayoutParams(0, dp(50), 1f)
        )
        val blp = LinearLayout.LayoutParams(MATCH, WRAP)
        blp.topMargin = dp(16)
        c.addView(btns, blp)
    }

    private fun buildDelays() {
        val c = card("DELAY PRESETS  (10 - 1440 ms)")
        for (i in 1..3) {
            rows[i] = addSeek(
                c, "Delay $i", { "$it ms" }, 10, 1440, 10, "ms$i", FloatingService.DEFAULT_MS[i]
            )
        }
    }

    private fun buildAppearance() {
        val c = card("APPEARANCE")
        addSeek(c, "Icon size", { "$it dp" }, 30, 120, 2, "size", 60)
        addSeek(c, "Opacity", { "$it%" }, 20, 100, 5, "alpha", 90)

        val colorTitle = label("Accent color", 14f, Color.WHITE, true)
        colorTitle.setPadding(0, dp(16), 0, dp(8))
        c.addView(colorTitle)

        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        val colors = listOf("#1DB954", "#2D8CFF", "#E5484D", "#9B5DE5", "#FF8A00", "#F15BB5")
            .map { Color.parseColor(it) }
        for (col in colors) {
            val chip = View(this)
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(col)
            if (col == accent) g.setStroke(dp(3), Color.WHITE)
            chip.background = g
            chip.setOnClickListener {
                prefs.edit().putInt("accent", col).apply()
                refreshService()
                recreate()
            }
            val lp = LinearLayout.LayoutParams(dp(38), dp(38))
            lp.marginEnd = dp(12)
            chipRow.addView(chip, lp)
        }
        c.addView(chipRow)
    }

    private fun buildTools() {
        val c = card("TOOLS")
        val lp = LinearLayout.LayoutParams(MATCH, dp(48))
        lp.topMargin = dp(10)

        c.addView(button("Kernel Support Check", fieldColor) {
            out.text = "Checking..."
            Thread {
                val r = NetShell.check()
                runOnUiThread { out.text = r }
            }.start()
        }, lp)

        val lp2 = LinearLayout.LayoutParams(MATCH, dp(48))
        lp2.topMargin = dp(10)
        c.addView(button("Force Reset Delay", fieldColor) {
            out.text = "Resetting..."
            Thread {
                val r = NetShell.disableAll()
                runOnUiThread { out.text = r }
            }.start()
        }, lp2)

        out = label("", 13f, muted)
        out.setPadding(0, dp(12), 0, 0)
        c.addView(out)

        val note = label(
            "Delay is added to outgoing traffic, so your ping rises by about the selected amount. " +
                    "Only one delay is active at a time: tapping another icon switches to it, " +
                    "and tapping the active icon turns it off.",
            12f, muted
        )
        note.setPadding(dp(4), dp(18), dp(4), 0)
        root.addView(note)
    }

    private fun styleSegments() {
        val mode = prefs.getInt("mode", 3).coerceIn(1, 3)
        for ((idx, t) in segViews.withIndex()) {
            t.background = rounded(if (idx + 1 == mode) accent else fieldColor, dp(10))
        }
        for (i in 1..3) {
            rows[i]?.alpha = if (i <= mode) 1f else 0.35f
        }
    }

    private fun addSeek(
        parent: LinearLayout,
        name: String,
        fmt: (Int) -> String,
        min: Int,
        maxV: Int,
        step: Int,
        key: String,
        def: Int
    ): LinearLayout {
        val cur = prefs.getInt(key, def)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(14), 0, 0)

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.addView(label(name, 14f, Color.WHITE, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        val value = label(fmt(cur), 14f, accent, true)
        head.addView(value)
        box.addView(head)

        val sb = SeekBar(this)
        sb.max = (maxV - min) / step
        sb.progress = (cur - min) / step
        sb.progressTintList = ColorStateList.valueOf(accent)
        sb.thumbTintList = ColorStateList.valueOf(accent)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = min + progress * step
                value.text = fmt(v)
                if (fromUser) {
                    prefs.edit().putInt(key, v).apply()
                    refreshService()
                }
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(sb)
        parent.addView(box)
        return box
    }

    private fun refreshService() {
        if (FloatingService.running) {
            startService(Intent(this, FloatingService::class.java))
        }
    }

    private fun startBall() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant overlay permission, then press START again", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val i = Intent(this, FloatingService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }
}
