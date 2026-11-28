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
import android.widget.Switch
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
        val hint = label("Switch each delay icon on or off separately (a settings icon is always added)", 13f, muted)
        hint.setPadding(0, dp(6), 0, dp(4))
        c.addView(hint)

        for (n in 1..3) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.addView(label("Delay $n icon", 14f, Color.WHITE, true), LinearLayout.LayoutParams(0, WRAP, 1f))
            val dsw = Switch(this)
            dsw.isChecked = FloatingService.isOn(prefs, n)
            dsw.thumbTintList = ColorStateList.valueOf(accent)
            dsw.trackTintList = ColorStateList.valueOf(fieldColor)
            dsw.setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("en$n", on).apply()
                styleSegments()
                refreshService()
            }
            r.addView(dsw)
            val rlp = LinearLayout.LayoutParams(MATCH, WRAP)
            rlp.topMargin = dp(10)
            c.addView(r, rlp)
        }

        val blockRow = LinearLayout(this)
        blockRow.orientation = LinearLayout.HORIZONTAL
        blockRow.gravity = Gravity.CENTER_VERTICAL
        val blockText = LinearLayout(this)
        blockText.orientation = LinearLayout.VERTICAL
        blockText.addView(label("No Internet icon", 14f, Color.WHITE, true))
        blockText.addView(
            label("Tap = Wi-Fi and mobile data stop at once. Tap again = back to normal.", 12f, muted)
        )
        blockRow.addView(blockText, LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = Switch(this)
        sw.isChecked = prefs.getBoolean("block", true)
        sw.thumbTintList = ColorStateList.valueOf(accent)
        sw.trackTintList = ColorStateList.valueOf(fieldColor)
        sw.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("block", on).apply()
            refreshService()
        }
        blockRow.addView(sw)
        val brlp = LinearLayout.LayoutParams(MATCH, WRAP)
        brlp.topMargin = dp(18)
        c.addView(blockRow, brlp)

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
        val c = card("DELAY PRESETS  (0 - 10000 ms)")
        for (i in 1..3) {
            rows[i] = addSeek(
                c, "Delay $i", { "$it ms" }, 0, 10000, 10, "ms$i", FloatingService.DEFAULT_MS[i]
            )
        }
    }

    private fun colorPicker(parent: LinearLayout, title: String, key: String, def: String, colors: List<String>) {
        val cur = prefs.getInt(key, Color.parseColor(def))
        val t = label(title, 14f, Color.WHITE, true)
        t.setPadding(0, dp(16), 0, dp(8))
        parent.addView(t)
        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        for (hex in colors) {
            val col = Color.parseColor(hex)
            val chip = View(this)
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(col)
            g.setStroke(dp(if (col == cur) 3 else 1), if (col == cur) Color.WHITE else Color.parseColor("#4A4F5A"))
            chip.background = g
            chip.setOnClickListener {
                prefs.edit().putInt(key, col).apply()
                refreshService()
                recreate()
            }
            val lp = LinearLayout.LayoutParams(dp(36), dp(36))
            lp.marginEnd = dp(12)
            chipRow.addView(chip, lp)
        }
        parent.addView(chipRow)
    }

    private fun segmented(parent: LinearLayout, title: String, key: String, names: List<String>, def: Int) {
        val cur = prefs.getInt(key, def)
        val t = label(title, 14f, Color.WHITE, true)
        t.setPadding(0, dp(16), 0, dp(8))
        parent.addView(t)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        names.forEachIndexed { idx, name ->
            val b = label(name, 13f, Color.WHITE, true)
            b.gravity = Gravity.CENTER
            b.background = rounded(if (idx == cur) accent else fieldColor, dp(10))
            b.setOnClickListener {
                prefs.edit().putInt(key, idx).apply()
                refreshService()
                recreate()
            }
            val lp = LinearLayout.LayoutParams(0, dp(40), 1f)
            if (idx < names.size - 1) lp.marginEnd = dp(8)
            row.addView(b, lp)
        }
        parent.addView(row)
    }

    private fun switchRow(parent: LinearLayout, title: String, sub: String, key: String, def: Boolean) {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        val tx = LinearLayout(this)
        tx.orientation = LinearLayout.VERTICAL
        tx.addView(label(title, 14f, Color.WHITE, true))
        tx.addView(label(sub, 12f, muted))
        r.addView(tx, LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = Switch(this)
        sw.isChecked = prefs.getBoolean(key, def)
        sw.thumbTintList = ColorStateList.valueOf(accent)
        sw.trackTintList = ColorStateList.valueOf(fieldColor)
        sw.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean(key, on).apply()
            refreshService()
        }
        r.addView(sw)
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.topMargin = dp(16)
        parent.addView(r, lp)
    }

    private fun buildAppearance() {
        val c = card("APPEARANCE")
        addSeek(c, "Icon size", { "$it dp" }, 30, 120, 2, "size", 60)
        addSeek(c, "Opacity", { "$it%" }, 20, 100, 5, "alpha", 90)
        addSeek(c, "Border thickness", { "$it dp" }, 0, 6, 1, "border", 2)
        segmented(c, "Icon shape", "shape", listOf("Circle", "Rounded square"), 0)

        colorPicker(c, "ON color (delay icons and app accent)", "accent", "#1DB954",
            listOf("#1DB954", "#2D8CFF", "#E5484D", "#9B5DE5", "#FF8A00", "#F15BB5"))
        colorPicker(c, "OFF color (idle icons)", "offcolor", "#3A3F4B",
            listOf("#3A3F4B", "#000000", "#1E2A44", "#4B2E2E", "#2E4B3A", "#5C5C5C"))
        colorPicker(c, "NO NET icon color when active", "blockcolor", "#E5484D",
            listOf("#E5484D", "#FF8A00", "#9B5DE5", "#2D8CFF", "#F15BB5", "#FFFFFF"))

        switchRow(c, "Vibrate on tap", "Short haptic feedback when you tap an icon", "vib", false)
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
        c.addView(button("Force Reset (Delay / No Net)", fieldColor) {
            out.text = "Resetting..."
            Thread {
                val r = NetShell.disableAll(true)
                runOnUiThread { out.text = r }
            }.start()
        }, lp2)

        val lp3 = LinearLayout.LayoutParams(MATCH, dp(48))
        lp3.topMargin = dp(10)
        c.addView(button("Reset icon positions", fieldColor) {
            val e = prefs.edit()
            for (k in 1..5) e.remove("bx$k").remove("by$k")
            e.apply()
            if (FloatingService.running) {
                stopService(Intent(this, FloatingService::class.java))
                root.postDelayed({ startBall() }, 400)
            }
            out.text = "Icon positions reset"
        }, lp3)

        out = label("", 13f, muted)
        out.setPadding(0, dp(12), 0, 0)
        c.addView(out)

        val note = label(
            "Delay is added to outgoing traffic, so your ping rises by about the selected amount. " +
                    "Only one delay is active at a time: tapping another icon switches to it, " +
                    "and tapping the active icon turns it off. The NO NET icon cuts all outgoing " +
                    "internet (Wi-Fi and data) until you tap it again.",
            12f, muted
        )
        note.setPadding(dp(4), dp(18), dp(4), 0)
        root.addView(note)
    }

    private fun styleSegments() {
        for (i in 1..3) {
            rows[i]?.alpha = if (FloatingService.isOn(prefs, i)) 1f else 0.35f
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
