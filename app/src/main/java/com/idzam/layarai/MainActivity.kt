package com.idzam.layarai

import android.animation.ObjectAnimator
import android.app.Activity
import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var pages: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var drawer: LinearLayout
    private lateinit var scrim: View
    private var drawerOpen = false
    private var current = "home"
    private var editing = false
    private var pulse: ObjectAnimator? = null
    private val navItems = HashMap<String, LinearLayout>()
    private lateinit var navBar: NavBar
    private lateinit var menuBtn: ImageView
    private var homeFox: VulpiView? = null
    private val NAV_POOL = listOf("home", "history", "memory", "train", "api", "guide")

    private fun dp(v: Int): Int = Glass.dp(this, v)

    // ---------- komponen dasar ----------

    private fun medium(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun text(s: String, sp: Float, color: Int = Glass.TEXT, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = sp
        t.setTextColor(color)
        if (bold) t.typeface = medium()
        return t
    }

    private fun vbox(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    private fun hbox(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    private fun lp(w: Int, h: Int, top: Int = 0, left: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        p.topMargin = dp(top)
        p.leftMargin = dp(left)
        return p
    }

    private fun full(top: Int = 0): LinearLayout.LayoutParams =
        lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, top)

    private fun wrap(top: Int = 0, left: Int = 0): LinearLayout.LayoutParams =
        lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, top, left)

    private fun weighted(left: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        p.leftMargin = dp(left)
        return p
    }

    private fun sectionLabel(s: String): TextView {
        val t = text(s.uppercase(), 11f, Glass.MUTED, true)
        t.letterSpacing = 0.1f
        return t
    }

    /** Wadah daftar: satu permukaan dengan garis pemisah tipis antar baris. */
    private fun group(): LinearLayout {
        val g = vbox()
        g.background = Glass.surface(this, 12)
        return g
    }

    private fun addRow(g: LinearLayout, row: View) {
        if (g.childCount > 0) {
            val d = View(this)
            d.setBackgroundColor(Glass.BORDER)
            g.addView(d, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        g.addView(row, full())
    }

    private fun row(iconRes: Int, iconTint: Int, title: String, sub: String?, trailing: View?): LinearLayout {
        val r = hbox()
        r.setPadding(dp(14), dp(12), dp(14), dp(12))
        if (iconRes != 0) r.addView(Glass.icon(this, iconRes, 20, iconTint))
        val col = vbox()
        col.addView(text(title, 15f, Glass.TEXT))
        if (sub != null) {
            val s = text(sub, 12f, Glass.TEXT2)
            s.maxLines = 2
            s.ellipsize = TextUtils.TruncateAt.END
            col.addView(s, wrap(2))
        }
        r.addView(col, weighted(if (iconRes != 0) 14 else 0))
        if (trailing != null) r.addView(trailing, wrap(0, 10))
        return r
    }

    private fun primaryButton(label: String, onClick: () -> Unit): TextView {
        val t = text(label, 14f, Glass.ON_ACCENT, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(18), dp(11), dp(18), dp(11))
        t.background = Glass.accent(this, 10)
        t.setOnClickListener { onClick() }
        Glass.pressable(t)
        return t
    }

    private fun outlineButton(label: String, onClick: () -> Unit): TextView {
        val t = text(label, 13f, Glass.TEXT, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(16), dp(10), dp(16), dp(10))
        t.background = Glass.surface(this, 10, Color.TRANSPARENT, Glass.BORDER_STRONG)
        t.setOnClickListener { onClick() }
        Glass.pressable(t)
        return t
    }

    private fun linkButton(label: String, color: Int, onClick: () -> Unit): TextView {
        val t = text(label, 13f, color, true)
        t.setPadding(0, dp(8), dp(8), dp(8))
        t.setOnClickListener { onClick() }
        Glass.pressable(t)
        return t
    }

    private fun setEnabledLook(v: View, enabled: Boolean) {
        v.isEnabled = enabled
        v.alpha = if (enabled) 1f else 0.5f
    }

    private fun styledSwitch(checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this)
        sw.isChecked = checked
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Glass.c(0xFFFFFDF9)))
        sw.trackTintList = ColorStateList(states, intArrayOf(Glass.ACCENT, Glass.c(0xFFD9C5AE)))
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        return sw
    }

    private fun field(hint: String, value: String, secret: Boolean, multi: Boolean): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        Glass.styleField(this, e)
        if (multi) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            e.minLines = 3
            e.gravity = Gravity.TOP
        } else if (secret) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        return e
    }

    // ---------- kerangka ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Glass.BG
        window.navigationBarColor = Glass.BG

        // Kalau aplikasi sebelumnya force close, tampilkan penyebabnya dulu supaya bisa dikirim.
        val crash = CrashLog.read(this)
        if (crash != null) {
            showCrashScreen(crash)
            return
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(Glass.BG)

        val main = vbox()
        val bar = hbox()
        bar.setPadding(dp(8), 0, dp(20), 0)
        val menu = Glass.icon(this, R.drawable.ic_menu, 24, Glass.TEXT)
        menu.setPadding(dp(12), dp(12), dp(12), dp(12))
        menu.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        menu.setOnClickListener { toggleDrawer() }
        menuBtn = menu
        Glass.pressable(menu)
        bar.addView(menu)
        titleView = text("Home", 18f, Glass.TEXT, true)
        bar.addView(titleView, wrap(0, 6))
        main.addView(bar, lp(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
        val line = View(this)
        line.setBackgroundColor(Glass.BORDER)
        main.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        pages = FrameLayout(this)
        main.addView(pages, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(main, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        navBar = NavBar(this)
        navBar.onSelect = { go(it) }
        val nlp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(68))
        nlp.gravity = Gravity.BOTTOM
        nlp.setMargins(dp(16), 0, dp(16), dp(14))
        root.addView(navBar, nlp)

        scrim = View(this)
        scrim.setBackgroundColor(Glass.c(0x663D2C23))
        scrim.alpha = 0f
        scrim.visibility = View.GONE
        scrim.setOnClickListener { closeDrawer() }
        root.addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        drawer = buildDrawer()
        root.addView(drawer, FrameLayout.LayoutParams(dp(272), FrameLayout.LayoutParams.MATCH_PARENT))
        drawer.translationX = -dp(290).toFloat()

        setContentView(root)
        applyNavStyle()
        // ikon bilah status gelap di latar terang (setelah tampilan terpasang, dan tidak boleh sampai membuat crash)
        try {
            root.windowInsetsController?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } catch (_: Throwable) {
        }
    }

    private fun micGranted(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMic() {
        if (micGranted()) {
            Toast.makeText(this, "Izin mikrofon sudah aktif", Toast.LENGTH_SHORT).show()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 77)
        }
    }

    private fun cameraGranted(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun requestCamera() {
        if (cameraGranted()) {
            Toast.makeText(this, "Izin kamera sudah aktif", Toast.LENGTH_SHORT).show()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 79)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 79) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            Toast.makeText(this, if (ok) "Kamera diizinkan" else "Izin kamera ditolak", Toast.LENGTH_LONG).show()
            if (::pages.isInitialized && current == "settings") go("settings")
        }
        if (requestCode == 77) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            Toast.makeText(this, if (ok) "Mikrofon diizinkan. Tekan ikon mikrofon di panel Vulpi." else "Izin mikrofon ditolak", Toast.LENGTH_LONG).show()
            if (::pages.isInitialized && current == "settings") go("settings")
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::pages.isInitialized) return
        if (intent?.getBooleanExtra("ask_mic", false) == true) {
            intent.removeExtra("ask_mic")
            requestMic()
        }
        if (!editing) go(current)
    }

    override fun onPause() {
        pulse?.cancel()
        pulse = null
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerOpen) {
            closeDrawer()
        } else if (editing) {
            go(current)
        } else if (current != "home") {
            go("home")
        } else {
            super.onBackPressed()
        }
    }

    // ---------- menu samping (kaca) ----------

    private fun buildDrawer(): LinearLayout {
        val d = vbox()
        val bg = GradientDrawable()
        bg.setColor(Glass.c(0xFAFFF8F0))
        bg.setStroke(dp(1), Glass.BORDER)
        d.background = bg
        d.setPadding(0, dp(32), 0, dp(16))

        val head = hbox()
        head.setPadding(dp(20), 0, dp(20), dp(20))
        head.addView(Glass.icon(this, R.drawable.ic_logo, 26, Glass.ACCENT_DEEP))
        val ht = vbox()
        ht.addView(text("Vulpi", 17f, Glass.TEXT, true))
        ht.addView(text("teman AI kecilmu", 12f, Glass.MUTED))
        head.addView(ht, wrap(0, 12))
        d.addView(head, full())

        d.addView(navItem("home", R.drawable.ic_home, "Home"), full())
        d.addView(navItem("history", R.drawable.ic_history, "Riwayat"), full())
        d.addView(navItem("api", R.drawable.ic_key, "API"), full())
        d.addView(navItem("train", R.drawable.ic_auto, "Latih AI"), full())
        d.addView(navItem("memory", R.drawable.ic_book, "Ingatan"), full())
        d.addView(navItem("settings", R.drawable.ic_sliders, "Pengaturan"), full())
        d.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        val sep = View(this)
        sep.setBackgroundColor(Glass.BORDER)
        d.addView(sep, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        d.addView(navItem("guide", R.drawable.ic_help, "Cara pakai"), full())
        return d
    }

    /** Layar sederhana berisi penyebab force close terakhir, dengan tombol salin dan lanjut. */
    private fun showCrashScreen(report: String) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(40), dp(20), dp(20))
        col.setBackgroundColor(Glass.BG)
        val title = TextView(this)
        title.text = "Vulpi tadi berhenti tiba-tiba"
        title.textSize = 18f
        title.setTextColor(Glass.TEXT)
        col.addView(title)
        val sub = TextView(this)
        sub.text = "Tekan Salin, lalu kirim teks di bawah ini supaya penyebabnya bisa diperbaiki."
        sub.textSize = 13f
        sub.setTextColor(Glass.TEXT2)
        sub.setPadding(0, dp(6), 0, dp(12))
        col.addView(sub)
        val body = TextView(this)
        body.text = report
        body.textSize = 11f
        body.typeface = Typeface.MONOSPACE
        body.setTextColor(Glass.TEXT)
        body.setTextIsSelectable(true)
        val sv = ScrollView(this)
        sv.addView(body)
        col.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(12), 0, 0)
        val copy = Button(this)
        copy.text = "Salin"
        copy.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", report))
            Toast.makeText(this, "Tersalin", Toast.LENGTH_SHORT).show()
        }
        val cont = Button(this)
        cont.text = "Lanjutkan"
        cont.setOnClickListener {
            CrashLog.clear(this)
            recreate()
        }
        row.addView(copy, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(cont, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row)
        setContentView(col)
    }

    private fun navItem(key: String, icon: Int, label: String): LinearLayout {
        val r = hbox()
        r.setPadding(dp(20), dp(14), dp(20), dp(14))
        r.addView(Glass.icon(this, icon, 20, Glass.TEXT2))
        r.addView(text(label, 15f, Glass.TEXT, false), wrap(0, 16))
        r.setOnClickListener {
            closeDrawer()
            go(key)
        }
        Glass.pressable(r)
        navItems[key] = r
        return r
    }

    private fun markNav() {
        for ((k, v) in navItems) {
            val sel = k == current
            val g = GradientDrawable()
            g.setColor(if (sel) Glass.SURFACE2 else Color.TRANSPARENT)
            v.background = g
            val icon = v.getChildAt(0) as ImageView
            icon.setColorFilter(if (sel) Glass.ACCENT else Glass.TEXT2)
        }
    }

    private fun toggleDrawer() {
        if (drawerOpen) closeDrawer() else openDrawer()
    }

    private fun openDrawer() {
        drawerOpen = true
        scrim.visibility = View.VISIBLE
        scrim.animate().alpha(1f).setDuration(200).start()
        drawer.animate().translationX(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun closeDrawer() {
        drawerOpen = false
        scrim.animate().alpha(0f).setDuration(180).withEndAction { scrim.visibility = View.GONE }.start()
        drawer.animate().translationX(-dp(290).toFloat()).setDuration(200).start()
    }

    private fun go(key: String) {
        current = key
        editing = false
        pulse?.cancel()
        pulse = null
        titleView.text = when (key) {
            "settings" -> "Pengaturan"
            "history" -> "Riwayat"
            "api" -> "API"
            "train" -> "Latih AI"
            "memory" -> "Ingatan"
            "guide" -> "Cara pakai"
            else -> "Home"
        }
        pages.removeAllViews()
        val page = when (key) {
            "settings" -> settingsPage()
            "history" -> historyPage()
            "api" -> apiPage()
            "train" -> trainPage()
            "memory" -> memoryPage()
            "guide" -> guidePage()
            else -> homePage()
        }
        pages.addView(page)
        page.alpha = 0f
        page.animate().alpha(1f).setDuration(150).start()
        markNav()
        navBar.mark(key)
        navBar.visibility = if (Prefs.navStyle(this) == "bar") View.VISIBLE else View.GONE
    }

    // ---------- bar bawah ----------

    private fun navDef(key: String): NavBar.Def = when (key) {
        "home" -> NavBar.Def("home", R.drawable.ic_home, "Home")
        "history" -> NavBar.Def("history", R.drawable.ic_history, "Riwayat")
        "memory" -> NavBar.Def("memory", R.drawable.ic_book, "Ingatan")
        "train" -> NavBar.Def("train", R.drawable.ic_auto, "Latih AI")
        "api" -> NavBar.Def("api", R.drawable.ic_key, "API")
        "guide" -> NavBar.Def("guide", R.drawable.ic_help, "Panduan")
        else -> NavBar.Def("settings", R.drawable.ic_sliders, "Pengaturan")
    }

    private fun barKeys(): List<String> = Prefs.navItems(this) + "settings"

    private fun bottomPad(): Int = if (Prefs.navStyle(this) == "bar") dp(112) else dp(36)

    /** Terapkan gaya menu: bar bawah (tombol menu samping disembunyikan) atau menu samping. */
    private fun applyNavStyle() {
        val bar = Prefs.navStyle(this) == "bar"
        menuBtn.visibility = if (bar) View.GONE else View.VISIBLE
        if (bar) navBar.setItems(barKeys().map { navDef(it) }, current)
        navBar.visibility = if (bar && !editing) View.VISIBLE else View.GONE
    }

    private fun hideNav() {
        navBar.visibility = View.GONE
    }

    private fun scrollOf(col: LinearLayout): ScrollView {
        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = false
        col.setPadding(dp(20), dp(20), dp(20), bottomPad())
        sv.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        return sv
    }

    // ---------- aktivasi ----------

    private fun serviceFlat(): String = ComponentName(this, AssistService::class.java).flattenToString()

    private fun canWriteSecure(): Boolean =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Nyalakan layanan langsung (hanya kalau izin WRITE_SECURE_SETTINGS sudah diberikan lewat ADB). */
    private fun enableDirect(): Boolean {
        return try {
            val flat = serviceFlat()
            val cur = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: ""
            if (!cur.split(":").contains(flat)) {
                val n = if (cur.isEmpty()) flat else "$cur:$flat"
                Settings.Secure.putString(contentResolver, "enabled_accessibility_services", n)
            }
            Settings.Secure.putInt(contentResolver, "accessibility_enabled", 1)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun openAccessibility() {
        if (canWriteSecure() && enableDirect()) {
            Toast.makeText(this, "Vulpi dinyalakan", Toast.LENGTH_SHORT).show()
            pages.postDelayed({ if (current == "home") go("home") }, 900)
            return
        }
        try {
            val i = Intent("android.settings.ACCESSIBILITY_DETAIL_SETTINGS")
            i.putExtra("android.provider.extra.ACCESSIBILITY_SERVICE_COMPONENT_NAME", serviceFlat())
            startActivity(i)
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Throwable) {
            }
        }
    }

    private fun greetingText(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when {
            h < 4 -> "Belum tidur?"
            h < 11 -> "Selamat pagi!"
            h < 15 -> "Selamat siang!"
            h < 18 -> "Selamat sore!"
            else -> "Selamat malam!"
        }
    }

    // ---------- Home ----------

    private fun homePage(): View {
        val col = vbox()
        val items = ArrayList<View>()
        val active = AssistService.instance != null

        val greet = text(greetingText(), 22f, Glass.TEXT, true)
        greet.gravity = Gravity.CENTER
        col.addView(greet, full())
        items.add(greet)
        val sub = text(
            if (active) "Aku siap membantu. Colek aku kalau mau bercanda." else "Aku belum aktif. Nyalakan aku dulu ya.",
            13f, Glass.TEXT2
        )
        sub.gravity = Gravity.CENTER
        col.addView(sub, full(4))
        items.add(sub)

        // panggung Vulpi
        val stage = FrameLayout(this)
        val sbg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Glass.c(0xFFFFEFDB), Glass.c(0xFFFFF8F0)))
        sbg.cornerRadius = dp(28).toFloat()
        stage.background = sbg
        val fox = VulpiView(this)
        fox.interactive = true
        fox.showGround = true
        fox.setBase(if (active) Mood.IDLE else Mood.SLEEPY)
        stage.addView(fox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(260)))
        homeFox = fox
        col.addView(stage, full(16))
        items.add(stage)

        // status + tombol Aktifkan tepat di bawah Vulpi
        val chip = hbox()
        chip.gravity = Gravity.CENTER
        val dot = View(this)
        dot.background = Glass.circle(if (active) Glass.OK else Glass.DANGER, Color.TRANSPARENT, 0)
        chip.addView(dot, lp(dp(8), dp(8)))
        chip.addView(text(if (active) "Vulpi aktif" else "Vulpi belum aktif", 14f, Glass.TEXT, true), wrap(0, 8))
        col.addView(chip, full(14))
        items.add(chip)
        if (active) {
            val a1 = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.45f)
            a1.duration = 1400
            a1.repeatCount = ObjectAnimator.INFINITE
            a1.repeatMode = ObjectAnimator.REVERSE
            a1.start()
            pulse = a1
        }
        if (active) {
            val talk = primaryButton("Bicara dengan Vulpi") { AssistService.instance?.toggleVoiceInput() }
            col.addView(talk, full(12))
            items.add(talk)
        }
        val btn = if (active) {
            outlineButton("Pengaturan aksesibilitas") { openAccessibility() }
        } else {
            primaryButton("Aktifkan Vulpi") { openAccessibility() }
        }
        col.addView(btn, full(10))
        items.add(btn)
        if (!active) {
            val hint = linkButton("Tombol abu-abu? Izinkan setelan terbatas", Glass.ACCENT_DEEP) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            col.addView(hint, wrap(6))
            items.add(hint)
        }

        // penampilan: aksesoris dan warna bulu
        val look = sectionLabel("Penampilan")
        col.addView(look, full(26))
        items.add(look)
        val cats = listOf("Kepala" to "head", "Wajah" to "face", "Leher" to "neck", "Warna" to "fur")
        var cat = "head"
        val tabsRow = hbox()
        tabsRow.background = Glass.surface(this, 10, Glass.BG, Glass.BORDER)
        tabsRow.setPadding(dp(3), dp(3), dp(3), dp(3))
        val tabViews = ArrayList<TextView>()
        val optsScroll = HorizontalScrollView(this)
        optsScroll.isHorizontalScrollBarEnabled = false
        val optsRow = hbox()
        optsScroll.addView(optsRow)
        fun optionsFor(c: String): List<String> = when (c) {
            "head" -> Outfit.HEAD
            "face" -> Outfit.FACE
            "neck" -> Outfit.NECK
            else -> Outfit.FUR
        }
        fun renderOptions() {
            for ((i, tv) in tabViews.withIndex()) {
                if (cats[i].second == cat) {
                    tv.background = Glass.surface(this, 8, Glass.SURFACE2, Glass.BORDER_STRONG)
                    tv.setTextColor(Glass.TEXT)
                } else {
                    tv.background = null
                    tv.setTextColor(Glass.TEXT2)
                }
            }
            optsRow.removeAllViews()
            val cur = Prefs.outfit(this, cat)
            for (id in optionsFor(cat)) {
                val sel = id == cur
                val tile = hbox()
                tile.gravity = Gravity.CENTER_VERTICAL
                tile.setPadding(dp(14), dp(10), dp(14), dp(10))
                tile.background = Glass.tile(this, sel, 12)
                if (cat == "fur") {
                    val sw = View(this)
                    sw.background = Glass.circle(Outfit.palette(id).fur, Glass.BORDER_STRONG, dp(1))
                    tile.addView(sw, lp(dp(16), dp(16)))
                }
                tile.addView(text(Outfit.label(id), 13f, if (sel) Glass.TEXT else Glass.TEXT2, sel), wrap(0, if (cat == "fur") 8 else 0))
                val chosen = id
                tile.setOnClickListener {
                    Prefs.setOutfit(this, cat, chosen)
                    fox.flash(Mood.HAPPY, 1600L)
                    renderOptions()
                }
                Glass.pressable(tile)
                optsRow.addView(tile, wrap(0, 8))
            }
        }
        for ((label, key) in cats) {
            val tv = text(label, 13f, Glass.TEXT2, true)
            tv.gravity = Gravity.CENTER
            tv.setPadding(dp(8), dp(9), dp(8), dp(9))
            tv.setOnClickListener {
                cat = key
                renderOptions()
            }
            Glass.pressable(tv)
            tabViews.add(tv)
            tabsRow.addView(tv, weighted())
        }
        renderOptions()
        col.addView(tabsRow, full(8))
        col.addView(optsScroll, full(10))
        items.add(tabsRow)
        items.add(optsScroll)
        val tip = text("Colek Vulpi buat bercanda. Seret jarimu di atasnya dan matanya akan mengikuti.", 12f, Glass.MUTED)
        col.addView(tip, full(14))
        items.add(tip)

        Glass.enter(this, items)
        return scrollOf(col)
    }

    // ---------- Vulpi: kepribadian, izin, level catur ----------

    /** Pilihan tunggal berupa deretan baris dengan tanda centang di baris yang dipilih. */
    private fun choiceGroup(
        ids: List<String>,
        label: (String) -> String,
        desc: (String) -> String,
        current: () -> String,
        onPick: (String) -> Unit
    ): LinearLayout {
        val g = group()
        val checks = HashMap<String, ImageView>()
        fun refresh() {
            val cur = current()
            for ((k, c) in checks) c.visibility = if (k == cur) View.VISIBLE else View.INVISIBLE
        }
        for (id in ids) {
            val check = Glass.icon(this, R.drawable.ic_check, 18, Glass.ACCENT_DEEP)
            checks[id] = check
            val r = row(0, 0, label(id), desc(id), check)
            r.setOnClickListener {
                onPick(id)
                refresh()
            }
            Glass.pressable(r)
            addRow(g, r)
        }
        refresh()
        return g
    }

    private fun settingsPage(): View {
        val col = vbox()
        val items = ArrayList<View>()

        // ===== Menu =====
        val lm = sectionLabel("Menu")
        col.addView(lm, full())
        items.add(lm)
        val styleG = choiceGroup(
            listOf("bar", "drawer"),
            { if (it == "bar") "Bar bawah mengambang" else "Menu samping" },
            { if (it == "bar") "Lima menu di bawah layar, mudah dijangkau jempol." else "Daftar lengkap yang digeser dari kiri." },
            { Prefs.navStyle(this) }
        ) {
            Prefs.setNavStyle(this, it)
            applyNavStyle()
            col.setPadding(dp(20), dp(20), dp(20), bottomPad())
        }
        col.addView(styleG, full(8))
        items.add(styleG)

        val preview = NavBar(this)
        val slotsG = group()
        fun refreshPreview() {
            preview.setItems(barKeys().map { navDef(it) }, null)
        }
        fun renderSlots() {
            slotsG.removeAllViews()
            val cur = Prefs.navItems(this)
            for (i in 0..3) {
                val r = row(0, 0, "Slot " + (i + 1), navDef(cur[i]).label, Glass.icon(this, R.drawable.ic_chevron, 18, Glass.MUTED))
                r.setOnClickListener {
                    val labels = NAV_POOL.map { navDef(it).label }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("Isi slot " + (i + 1))
                        .setItems(labels) { _, which ->
                            val pick = NAV_POOL[which]
                            val l = Prefs.navItems(this).toMutableList()
                            val old = l[i]
                            val at = l.indexOf(pick)
                            if (at >= 0 && at != i) l[at] = old
                            l[i] = pick
                            Prefs.setNavItems(this, l)
                            renderSlots()
                            refreshPreview()
                            applyNavStyle()
                        }
                        .show()
                }
                Glass.pressable(r)
                addRow(slotsG, r)
            }
        }
        renderSlots()
        refreshPreview()
        val pl = text("Isi bar bawah (Pengaturan selalu di paling kanan)", 12f, Glass.MUTED)
        col.addView(pl, full(14))
        items.add(pl)
        col.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68)).also { it.topMargin = dp(8) })
        items.add(preview)
        col.addView(slotsG, full(10))
        items.add(slotsG)

        // ===== Kepribadian =====
        val l1 = sectionLabel("Kepribadian")
        col.addView(l1, full(28))
        items.add(l1)
        val pg = choiceGroup(Persona.ALL, { Persona.label(it) }, { Persona.desc(it) }, { Prefs.persona(this) }) {
            Prefs.setPersona(this, it)
            homeFox?.flash(Mood.HAPPY, 1800L)
            Toast.makeText(this, "Kepribadian: " + Persona.label(it), Toast.LENGTH_SHORT).show()
        }
        col.addView(pg, full(8))
        items.add(pg)

        // ===== Kontrol dan suara =====
        val l2 = sectionLabel("Kontrol dan suara")
        col.addView(l2, full(28))
        items.add(l2)
        val sg = group()
        addRow(sg, row(0, 0, "Kontrol AI", "Boleh menekan, mengetik, dan menggerakkan bidak", styledSwitch(Prefs.control(this)) { Prefs.setControl(this, it) }))
        addRow(sg, row(0, 0, "Suara jawaban", "Vulpi membacakan jawabannya", styledSwitch(Prefs.tts(this)) {
            Prefs.setTts(this, it)
            if (!it) AssistService.instance?.stopSpeaking()
            AssistService.instance?.ui?.refreshChips()
        }))
        val neuralAvail = NeuralVoice.isAvailable()
        val neuralSw = styledSwitch(Prefs.neuralVoice(this) && neuralAvail) { Prefs.setNeuralVoice(this, it) }
        neuralSw.isEnabled = neuralAvail
        addRow(sg, row(
            0, 0, "Suara Piper (di HP)",
            if (neuralAvail) "Suara neural bahasa Indonesia, tanpa Google. Pertama kali dipakai perlu beberapa detik untuk disiapkan."
            else "Tidak ikut di build ini, jadi Vulpi memakai suara bawaan HP.",
            neuralSw
        ))
        val micState = outlineButton(if (micGranted()) "Aktif" else "Izinkan") { requestMic() }
        addRow(sg, row(0, 0, "Mikrofon", "Untuk perintah suara: tekan ikon mikrofon di panel Vulpi, lalu bicara.", micState))
        val wakeAvail = WakeWord.isAvailable()
        val wakeSw = styledSwitch(wakeAvail && AssistService.instance?.wakeOn == true) { on ->
            Prefs.setWakeEnabled(this, on)
            val running = AssistService.instance
            if (running == null) {
                Toast.makeText(this, "Aktifkan Vulpi dulu di Home", Toast.LENGTH_SHORT).show()
            } else if (on) {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 78)
                }
                running.startWake()
            } else {
                running.stopWake()
            }
        }
        wakeSw.isEnabled = wakeAvail
        addRow(sg, row(
            0, 0, "Wake word \"Hei Vulpi\" (eksperimen)",
            if (wakeAvail) "Mikrofon mendengarkan terus di latar: lebih boros baterai dan ada notifikasi tetap. Perlu dinyalakan lagi setelah HP restart."
            else "Tidak ikut di build ini.",
            wakeSw
        ))
        val gestAvail = GestureControl.isAvailable()
        val camState = outlineButton(if (cameraGranted()) "Aktif" else "Izinkan") { requestCamera() }
        addRow(sg, row(0, 0, "Kamera", "Untuk gerakan tangan. Gambar kamera hanya diproses di HP dan tidak disimpan.", camState))
        val gestSw = styledSwitch(gestAvail && AssistService.instance?.gestureOn == true) { on ->
            val running = AssistService.instance
            if (running == null) {
                Toast.makeText(this, "Aktifkan Vulpi dulu di Home", Toast.LENGTH_SHORT).show()
            } else if (on) {
                running.startGesture()
            } else {
                running.stopGesture()
            }
        }
        gestSw.isEnabled = gestAvail
        addRow(sg, row(
            0, 0, "Gerakan tangan (eksperimen)",
            if (gestAvail) "Gerakkan tangan ke atas atau ke bawah di depan kamera depan untuk scroll. Kamera menyala terus, jadi lebih boros baterai dan tidak bisa dipakai aplikasi lain."
            else "Tidak ikut di build ini.",
            gestSw
        ))
        col.addView(sg, full(8))
        items.add(sg)
        if (wakeAvail) {
            val wl = text("Kepekaan wake word", 12f, Glass.MUTED)
            col.addView(wl, full(14))
            items.add(wl)
            val wg = choiceGroup(
                listOf("rendah", "sedang", "tinggi"),
                { when (it) { "rendah" -> "Rendah"; "tinggi" -> "Tinggi"; else -> "Sedang" } },
                { when (it) { "rendah" -> "Jarang salah dengar, tapi kadang tidak merespons."; "tinggi" -> "Lebih peka, tapi lebih sering terpicu tanpa sengaja."; else -> "Seimbang." } },
                { Prefs.wakeSens(this) }
            ) {
                Prefs.setWakeSens(this, it)
                AssistService.instance?.restartWake()
            }
            col.addView(wg, full(6))
            items.add(wg)
        }

        // ===== Izin sebelum bertindak =====
        val l3 = sectionLabel("Izin sebelum bertindak")
        col.addView(l3, full(28))
        items.add(l3)
        val cg = choiceGroup(Confirm.ALL, { Confirm.label(it) }, { Confirm.desc(it) }, { Confirm.level(this) }) {
            Prefs.setConfirmLevel(this, it)
        }
        col.addView(cg, full(8))
        items.add(cg)
        val cn = text("Di semua level: pembayaran selalu ditanyakan, dan Vulpi tidak pernah mengetik kata sandi, PIN, atau kode OTP. Kamu juga bisa menjawab \"ya\" atau \"batal\" lewat chat.", 12f, Glass.MUTED)
        col.addView(cn, full(8))
        items.add(cn)

        // ===== Catur =====
        val l4 = sectionLabel("Catur")
        col.addView(l4, full(28))
        items.add(l4)
        val colorBox = vbox()
        colorBox.background = Glass.surface(this, 12)
        colorBox.setPadding(dp(14), dp(12), dp(14), dp(14))
        colorBox.addView(text("Warna kamu di catur", 15f, Glass.TEXT))
        colorBox.addView(text("Warna yang ada di bawah papan. Auto = ditebak dari posisi bidak.", 12f, Glass.TEXT2), full(2))
        val seg = hbox()
        seg.background = Glass.surface(this, 10, Glass.BG, Glass.BORDER)
        seg.setPadding(dp(3), dp(3), dp(3), dp(3))
        val segs = ArrayList<TextView>()
        fun refreshSeg() {
            val cur = Prefs.myColor(this)
            for ((i, t) in segs.withIndex()) {
                if (i == cur) {
                    t.background = Glass.surface(this, 8, Glass.SURFACE2, Glass.BORDER_STRONG)
                    t.setTextColor(Glass.TEXT)
                } else {
                    t.background = null
                    t.setTextColor(Glass.TEXT2)
                }
            }
        }
        for ((i, l) in listOf("Auto", "Putih", "Hitam").withIndex()) {
            val t = text(l, 13f, Glass.TEXT2, true)
            t.gravity = Gravity.CENTER
            t.setPadding(dp(8), dp(8), dp(8), dp(8))
            t.setOnClickListener {
                Prefs.setMyColor(this, i)
                refreshSeg()
            }
            segs.add(t)
            seg.addView(t, weighted())
        }
        refreshSeg()
        colorBox.addView(seg, full(10))
        col.addView(colorBox, full(8))
        items.add(colorBox)

        // kekuatan Stockfish
        val l5 = sectionLabel("Kekuatan Stockfish saat Vulpi main")
        col.addView(l5, full(24))
        items.add(l5)
        val box = vbox()
        box.background = Glass.surface(this, 12)
        box.setPadding(dp(14), dp(12), dp(14), dp(14))
        val lvl = text("", 15f, Glass.TEXT, true)
        box.addView(lvl)
        val sb = SeekBar(this)
        sb.max = 20
        sb.progress = Prefs.skill(this).coerceIn(0, 20)
        sb.progressTintList = ColorStateList.valueOf(Glass.ACCENT)
        sb.thumbTintList = ColorStateList.valueOf(Glass.ACCENT_DEEP)
        sb.progressBackgroundTintList = ColorStateList.valueOf(Glass.BORDER_STRONG)
        box.addView(sb, full(8))
        val eloBox = vbox()
        val eloField = EditText(this)
        fun refreshLevel() {
            val st = Strength.setting(this)
            lvl.text = if (st.elo > 0) "Rating Elo sekitar " + st.elo else "Level " + Strength.levelName(sb.progress) + " (" + sb.progress + " dari 20)"
            sb.alpha = if (st.elo > 0) 0.4f else 1f
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                Prefs.setSkill(this@MainActivity, progress)
                refreshLevel()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        val presets = hbox()
        for ((name, v) in listOf("Pemula" to 2, "Santai" to 6, "Sedang" to 11, "Kuat" to 16, "Maks" to 20)) {
            val b = text(name, 12f, Glass.TEXT2, true)
            b.gravity = Gravity.CENTER
            b.setPadding(dp(4), dp(8), dp(4), dp(8))
            b.background = Glass.surface(this, 8, Glass.BG, Glass.BORDER)
            b.setOnClickListener { sb.progress = v }
            Glass.pressable(b)
            presets.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also { it.leftMargin = dp(4) })
        }
        box.addView(presets, full(10))
        val eloRow = hbox()
        val eloTexts = vbox()
        eloTexts.addView(text("Pakai rating Elo", 14f, Glass.TEXT))
        eloTexts.addView(text("Untuk menyamakan dengan rating temanmu (" + Strength.ELO_MIN + " sampai " + Strength.ELO_MAX + ").", 12f, Glass.TEXT2), full(2))
        eloRow.addView(eloTexts, weighted())
        eloRow.addView(styledSwitch(Prefs.useElo(this)) {
            Prefs.setUseElo(this, it)
            eloBox.visibility = if (it) View.VISIBLE else View.GONE
            refreshLevel()
        }, wrap(0, 10))
        box.addView(eloRow, full(14))
        Glass.styleField(this, eloField)
        eloField.inputType = InputType.TYPE_CLASS_NUMBER
        eloField.hint = "Contoh: 1600"
        eloField.setText(Prefs.elo(this).toString())
        eloField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = s?.toString()?.trim()?.toIntOrNull() ?: return
                Prefs.setElo(this@MainActivity, v.coerceIn(Strength.ELO_MIN, Strength.ELO_MAX))
                refreshLevel()
            }
        })
        eloBox.addView(eloField, full(8))
        eloBox.visibility = if (Prefs.useElo(this)) View.VISIBLE else View.GONE
        box.addView(eloBox, full())
        refreshLevel()
        col.addView(box, full(8))
        items.add(box)
        val sn = text("Mode analisa dan review selalu memakai kekuatan penuh supaya penilaiannya akurat. Level Maksimal setara kekuatan Layar AI sebelumnya.", 12f, Glass.MUTED)
        col.addView(sn, full(8))
        items.add(sn)

        // saran langkah
        val l6 = sectionLabel("Saran langkah di mode analisa")
        col.addView(l6, full(24))
        items.add(l6)
        val hg = choiceGroup(HintMode.ALL, { HintMode.label(it) }, { HintMode.desc(it) }, { HintMode.current(this) }) {
            Prefs.setHintMode(this, it)
        }
        col.addView(hg, full(8))
        items.add(hg)
        val hn = text("Saat analisa kamu juga bisa bilang: \"jalanin langkah itu\" (Vulpi menggerakkan sarannya), \"gantiin aku\" (Vulpi yang main), dan \"aku yang lanjut\".", 12f, Glass.MUTED)
        col.addView(hn, full(8))
        items.add(hn)

        // mesin catur
        val result = text("", 13f, Glass.TEXT2)
        val testBtn = outlineButton("Tes") { }
        testBtn.setOnClickListener {
            setEnabledLook(testBtn, false)
            result.text = "Mengetes..."
            Thread {
                val e = Engine(applicationContext)
                val r = try {
                    e.selfTest()
                } catch (t: Throwable) {
                    "Gagal: " + (t.message ?: t.javaClass.simpleName)
                }
                e.shutdown()
                runOnUiThread {
                    result.text = r
                    setEnabledLook(testBtn, true)
                }
            }.start()
        }
        val sfg = group()
        addRow(sfg, row(0, 0, "Mesin catur", "Cek apakah Stockfish terpasang dan bisa jalan di HP ini", testBtn))
        col.addView(sfg, full(14))
        items.add(sfg)
        col.addView(result, full(8))

        // ===== Aktif otomatis (lanjutan) =====
        val l7 = sectionLabel("Aktif otomatis (lanjutan)")
        col.addView(l7, full(28))
        items.add(l7)
        val adbCmd = "adb shell pm grant " + packageName + " android.permission.WRITE_SECURE_SETTINGS"
        val adbBox = vbox()
        adbBox.background = Glass.surface(this, 12)
        adbBox.setPadding(dp(14), dp(12), dp(14), dp(14))
        adbBox.addView(text(
            if (canWriteSecure()) "Izin sudah diberikan. Tombol Aktifkan di Home sekarang bisa menyalakan Vulpi langsung, tanpa membuka Aksesibilitas."
            else "Android mewajibkan layanan aksesibilitas dinyalakan manual. Kalau kamu mau tombol Aktifkan bekerja sendiri, beri izin satu kali lewat ADB (dari PC atau Shizuku):",
            13f, Glass.TEXT2
        ))
        if (!canWriteSecure()) {
            val code = text(adbCmd, 12f, Glass.TEXT)
            code.typeface = Typeface.MONOSPACE
            code.setTextIsSelectable(true)
            code.setPadding(dp(10), dp(8), dp(10), dp(8))
            code.background = Glass.surface(this, 8, Glass.BG, Glass.BORDER)
            adbBox.addView(code, full(10))
            adbBox.addView(linkButton("Salin perintah", Glass.ACCENT_DEEP) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("adb", adbCmd))
                Toast.makeText(this, "Tersalin", Toast.LENGTH_SHORT).show()
            }, wrap(6))
        }
        col.addView(adbBox, full(8))
        items.add(adbBox)

        // ===== Menu lain =====
        val l8 = sectionLabel("Menu lain")
        col.addView(l8, full(28))
        items.add(l8)
        val og = group()
        val inBar = barKeys()
        for (k in NAV_POOL) {
            if (Prefs.navStyle(this) == "bar" && inBar.contains(k)) continue
            if (k == "home") continue
            val d = navDef(k)
            val r = row(d.icon, Glass.TEXT2, d.label, null, Glass.icon(this, R.drawable.ic_chevron, 18, Glass.MUTED))
            r.setOnClickListener { go(k) }
            Glass.pressable(r)
            addRow(og, r)
        }
        if (og.childCount > 0) {
            col.addView(og, full(8))
            items.add(og)
        } else {
            val none = text("Semua menu sudah ada di bar bawah.", 12f, Glass.MUTED)
            col.addView(none, full(8))
            items.add(none)
        }

        Glass.enter(this, items)
        return scrollOf(col)
    }

    // ---------- Riwayat percakapan ----------

    private fun historyPage(): View {
        val col = vbox()
        val log = ChatLog.get(this)
        val search = EditText(this)
        Glass.styleField(this, search)
        search.hint = "Cari di riwayat"
        search.inputType = InputType.TYPE_CLASS_TEXT
        search.setSingleLine(true)
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        col.addView(search, full())
        val info = text("", 12f, Glass.MUTED)
        col.addView(info, full(8))
        val list = vbox()
        col.addView(list, full(8))
        col.addView(linkButton("Hapus semua riwayat", Glass.DANGER) {
            AlertDialog.Builder(this)
                .setTitle("Hapus semua riwayat?")
                .setMessage("Semua pesan yang tersimpan akan dihapus permanen.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus") { _, _ ->
                    log.clear()
                    pages.postDelayed({ if (current == "history") go("history") }, 300)
                }
                .show()
        }, wrap(16))
        val sv = scrollOf(col)
        val dayFmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id", "ID"))
        val timeFmt = SimpleDateFormat("HH:mm", Locale("id", "ID"))

        fun render(q: String) {
            list.removeAllViews()
            val rows = log.recent(300, q)
            val total = log.count()
            info.text = if (q.isEmpty()) {
                if (total == 0) "Belum ada percakapan." else "$total pesan tersimpan, menampilkan " + rows.size + " terbaru."
            } else {
                rows.size.toString() + " hasil untuk \"" + q + "\"."
            }
            var lastDay = ""
            for (e in rows) {
                val d = Date(e.ts)
                val day = dayFmt.format(d)
                if (day != lastDay) {
                    lastDay = day
                    val h = sectionLabel(day)
                    list.addView(h, full(if (list.childCount == 0) 0 else 18))
                }
                when (e.role) {
                    ChatLog.USER -> {
                        val t = text(e.text, 13.5f, Glass.TEXT)
                        t.setPadding(dp(12), dp(8), dp(12), dp(8))
                        t.background = Glass.tile(this, true, 12)
                        t.maxWidth = dp(280)
                        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        lp.gravity = Gravity.END
                        lp.topMargin = dp(8)
                        list.addView(t, lp)
                        val tm = text(timeFmt.format(d), 10f, Glass.MUTED)
                        val tlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        tlp.gravity = Gravity.END
                        tlp.topMargin = dp(2)
                        list.addView(tm, tlp)
                    }
                    ChatLog.AI -> {
                        val t = text(e.text, 13.5f, Glass.TEXT)
                        t.setLineSpacing(0f, 1.1f)
                        t.maxWidth = dp(300)
                        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        lp.topMargin = dp(10)
                        list.addView(t, lp)
                        list.addView(text(timeFmt.format(d), 10f, Glass.MUTED), wrap(2))
                    }
                    else -> {
                        val t = text(timeFmt.format(d) + "  " + e.text, 11f, Glass.MUTED)
                        list.addView(t, full(6))
                    }
                }
            }
            sv.post { sv.fullScroll(View.FOCUS_DOWN) }
        }

        search.setOnEditorActionListener { _, _, _ ->
            render(search.text.toString().trim())
            true
        }
        render("")
        return sv
    }

    // ---------- API ----------

    private fun apiPage(): View {
        val col = vbox()
        val items = ArrayList<View>()
        val list = Prefs.apis(this)

        val intro = text("Tiap AI punya peran sendiri. Mode Auto memilih yang paling cocok, dan mode Berdiskusi memakai semuanya.", 13f, Glass.TEXT2)
        col.addView(intro, full())
        items.add(intro)

        // Kunci bersama
        val kl = sectionLabel("Kunci API")
        col.addView(kl, full(24))
        items.add(kl)
        val kg = vbox()
        kg.setPadding(dp(14), dp(14), dp(14), dp(12))
        kg.background = Glass.surface(this, 12)
        kg.addView(text("OpenRouter", 12f, Glass.TEXT2, true))
        val etShared = field("sk-or-...", Prefs.sharedKey(this), true, false)
        kg.addView(etShared, full(6))
        kg.addView(text("Kunci gratis dibuat di openrouter.ai/keys.", 12f, Glass.MUTED), full(6))
        kg.addView(text("OpenCode Zen", 12f, Glass.TEXT2, true), full(16))
        val etOpen = field("Kunci dari opencode.ai/auth", Prefs.opencodeKey(this), true, false)
        kg.addView(etOpen, full(6))
        kg.addView(text("Dipakai AI yang base URL-nya opencode.ai (mis. DeepSeek). Kolom kunci milik tiap AI yang dikosongkan ikut kunci ini.", 12f, Glass.MUTED), full(6))
        val saveRow = hbox()
        saveRow.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        saveRow.addView(outlineButton("Simpan kunci") {
            Prefs.setSharedKey(this, etShared.text.toString())
            Prefs.setOpencodeKey(this, etOpen.text.toString())
            Toast.makeText(this, "Kunci tersimpan", Toast.LENGTH_SHORT).show()
            go("api")
        }, wrap())
        kg.addView(saveRow, full(12))
        col.addView(kg, full(8))
        items.add(kg)

        // Daftar AI
        val al = sectionLabel("AI dan peran")
        col.addView(al, full(28))
        items.add(al)
        val ag = group()
        if (list.isEmpty()) {
            val empty = text("Belum ada AI. Tambahkan satu di bawah.", 13f, Glass.TEXT2)
            empty.setPadding(dp(14), dp(16), dp(14), dp(16))
            ag.addView(empty, full())
        }
        for (api in list) {
            val sw = styledSwitch(api.enabled) {
                api.enabled = it
                Prefs.saveApis(this, list)
            }
            val sub = ApiCfg.roleName(api.role) + (if (api.role == "umum") " (moderator)" else "") + "  -  " + api.model
            val r = row(ApiCfg.roleIcon(api.role), ApiCfg.roleColor(api.role), api.name, sub, sw)
            r.setOnClickListener { editor(list, api, false) }
            Glass.pressable(r)
            addRow(ag, r)
        }
        col.addView(ag, full(8))
        items.add(ag)

        val actions = hbox()
        val add = linkButton("Tambah AI", Glass.ACCENT) { editor(list, ApiCfg.blank(), true) }
        actions.addView(add, wrap())
        actions.addView(linkButton("Kembalikan daftar bawaan", Glass.TEXT2) {
            AlertDialog.Builder(this)
                .setMessage("Ganti semua AI dengan AI bawaan (Pembaca layar, Pemikir keras, Kreatif, Serba tahu, dan DeepSeek lewat OpenCode)?")
                .setPositiveButton("Kembalikan") { _, _ ->
                    Prefs.saveApis(this, ApiCfg.defaults())
                    go("api")
                }
                .setNegativeButton("Batal", null)
                .show()
        }, wrap(0, 12))
        col.addView(actions, full(10))
        items.add(actions)

        val note = text(
            "Model gratis OpenRouter dibatasi sekitar 20 permintaan per menit dan 200 per hari. Daftar model gratis sering berganti, jadi ganti modelnya di sini kalau ada yang hilang. Kalau model gratis penuh, aplikasi otomatis mencoba router gratis OpenRouter.",
            12f, Glass.MUTED
        )
        col.addView(note, full(18))
        items.add(note)

        Glass.enter(this, items)
        return scrollOf(col)
    }

    private fun editor(list: MutableList<ApiCfg>, api: ApiCfg, isNew: Boolean) {
        editing = true
        hideNav()
        titleView.text = if (isNew) "Tambah AI" else "Edit AI"
        pulse?.cancel()
        pulse = null
        pages.removeAllViews()

        val col = vbox()
        val items = ArrayList<View>()
        fun label(t: String, top: Int): TextView {
            val l = text(t, 12f, Glass.TEXT2, true)
            col.addView(l, full(top))
            return l
        }

        var role = api.role
        label("Nama", 0)
        val etName = field("Nama AI", api.name, false, false)
        col.addView(etName, full(6))

        label("Peran", 18)
        val roleHint = text("", 12f, Glass.MUTED)
        val chips = HashMap<String, LinearLayout>()
        val etBase = field("Base URL", api.base, false, false)
        val etModel = field("Model", api.model, false, false)
        val etPersona = field("Kepribadian AI ini", api.persona, false, true)
        fun refreshRoles() {
            for ((k, c) in chips) {
                val sel = k == role
                c.background = Glass.tile(this, sel, 10)
                (c.getChildAt(0) as ImageView).setColorFilter(if (sel) ApiCfg.roleColor(k) else Glass.TEXT2)
            }
            roleHint.text = ApiCfg.roleHint(role)
        }
        val grid = vbox()
        for (pair in ApiCfg.ROLES.chunked(2)) {
            val r = hbox()
            for ((i, k) in pair.withIndex()) {
                val chip = hbox()
                chip.setPadding(dp(12), dp(11), dp(12), dp(11))
                chip.addView(Glass.icon(this, ApiCfg.roleIcon(k), 18, Glass.TEXT2))
                chip.addView(text(ApiCfg.roleName(k), 13f, Glass.TEXT, true), wrap(0, 10))
                chip.setOnClickListener {
                    val old = role
                    role = k
                    // ganti isi bawaan hanya kalau belum diubah pengguna
                    if (etPersona.text.toString().isBlank() || etPersona.text.toString() == ApiCfg.rolePersona(old)) etPersona.setText(ApiCfg.rolePersona(k))
                    if (etModel.text.toString().isBlank() || etModel.text.toString() == ApiCfg.roleModel(old)) etModel.setText(ApiCfg.roleModel(k))
                    refreshRoles()
                }
                Glass.pressable(chip)
                chips[k] = chip
                r.addView(chip, weighted(if (i == 1) 8 else 0))
            }
            grid.addView(r, full(if (grid.childCount == 0) 0 else 8))
        }
        col.addView(grid, full(6))
        col.addView(roleHint, full(8))
        refreshRoles()

        label("Base URL", 18)
        val presets = hbox()
        presets.addView(linkButton("OpenRouter", Glass.ACCENT) { etBase.setText(ApiCfg.OPENROUTER) }, wrap())
        presets.addView(linkButton("OpenCode Zen", Glass.ACCENT) {
            etBase.setText(ApiCfg.OPENCODE)
            val m = etModel.text.toString()
            if (m.isBlank() || m.endsWith(":free")) etModel.setText(ApiCfg.OPENCODE_MODEL)
        }, wrap(0, 14))
        col.addView(presets, full(2))
        col.addView(etBase, full(2))
        label("Model", 18)
        col.addView(etModel, full(6))
        label("Kunci API", 18)
        val sk = Prefs.keyForBase(this, api.base)
        val etKey = field("Kosong = pakai kunci bersama (sesuai base URL)", if (api.key == sk) "" else api.key, true, false)
        col.addView(etKey, full(6))
        label("Kepribadian", 18)
        col.addView(etPersona, full(6))

        fun cfg(): ApiCfg {
            val base = etBase.text.toString().trim().ifBlank { ApiCfg.OPENROUTER }
            return ApiCfg(
            api.id,
            etName.text.toString().trim().ifBlank { "AI" },
            base,
            etKey.text.toString().trim().ifBlank { Prefs.keyForBase(this, base) },
            etModel.text.toString().trim(),
            etPersona.text.toString().trim(),
            api.enabled,
            role
            )
        }

        val btns = hbox()
        val test = outlineButton("Tes koneksi") { }
        test.setOnClickListener {
            val t = cfg()
            setEnabledLook(test, false)
            test.text = "Mengetes..."
            Thread {
                val msg = try {
                    val m = JSONArray().put(JSONObject().put("role", "user").put("content", "Balas satu kata saja: ok"))
                    "Berhasil: " + Ai.chat(t, m, 20, 0.0).trim().take(40)
                } catch (e: Throwable) {
                    "Gagal: " + (e.message ?: e.javaClass.simpleName).take(160)
                }
                runOnUiThread {
                    setEnabledLook(test, true)
                    test.text = "Tes koneksi"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }.start()
        }
        btns.addView(test, weighted())
        btns.addView(primaryButton("Simpan") {
            val n = cfg()
            api.name = n.name
            api.base = n.base
            api.key = n.key
            api.model = n.model
            api.persona = n.persona
            api.role = n.role
            if (isNew) list.add(api)
            Prefs.saveApis(this, list)
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show()
            go("api")
        }, weighted(10))
        col.addView(btns, full(24))
        if (!isNew) {
            col.addView(linkButton("Hapus AI ini", Glass.DANGER) {
                AlertDialog.Builder(this)
                    .setMessage("Hapus \"" + api.name + "\"?")
                    .setPositiveButton("Hapus") { _, _ ->
                        list.remove(api)
                        Prefs.saveApis(this, list)
                        go("api")
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }, wrap(8))
        }

        val sv = scrollOf(col)
        pages.addView(sv)
        sv.alpha = 0f
        sv.animate().alpha(1f).setDuration(150).start()
        items.clear()
    }

    // ---------- Latih AI ----------

    private fun trainPage(): View {
        val col = vbox()
        val items = ArrayList<View>()
        val list = Prefs.skills(this)

        val intro = text(
            "Ajari AI cara kerjamu. Skill dipakai otomatis kalau salah satu kata pemicunya muncul di pesanmu. Kalau kata pemicu kosong, skill selalu dipakai.",
            13f, Glass.TEXT2
        )
        col.addView(intro, full())
        items.add(intro)

        val label = sectionLabel("Skill")
        col.addView(label, full(24))
        items.add(label)
        val g = group()
        if (list.isEmpty()) {
            val empty = text("Belum ada skill. Tambahkan satu di bawah.", 13f, Glass.TEXT2)
            empty.setPadding(dp(14), dp(16), dp(14), dp(16))
            g.addView(empty, full())
        }
        for (sk in list) {
            val sw = styledSwitch(sk.enabled) {
                sk.enabled = it
                Prefs.saveSkills(this, list)
            }
            val trig = if (sk.triggers.isBlank()) "Selalu aktif" else "Pemicu: " + sk.triggers.replace(",", ", ")
            val sub = trig + (if (sk.samples.isNotBlank()) "  -  ada contoh tulisan" else "")
            val r = row(R.drawable.ic_auto, Glass.ACCENT, sk.name, sub, sw)
            r.setOnClickListener { skillEditor(list, sk, false) }
            Glass.pressable(r)
            addRow(g, r)
        }
        col.addView(g, full(8))
        items.add(g)

        val add = linkButton("Tambah skill", Glass.ACCENT) { skillEditor(list, Skill.blank(), true) }
        col.addView(add, full(6))
        items.add(add)

        val tip = text(
            "Bisa juga lewat panel. Ketik \"latih: <instruksi>\" untuk menambah skill, atau \"contoh tulisanku: <teks>\" supaya AI meniru gaya tulisanmu. Skill bawaan Joki tulis membuat AI menulis atas namamu, langsung hasil jadi, dan bisa mengetiknya ke kolom teks di layar.",
            12f, Glass.MUTED
        )
        tip.setLineSpacing(0f, 1.2f)
        col.addView(tip, full(18))
        items.add(tip)

        Glass.enter(this, items)
        return scrollOf(col)
    }

    private fun skillEditor(list: MutableList<Skill>, skill: Skill, isNew: Boolean) {
        editing = true
        hideNav()
        titleView.text = if (isNew) "Skill baru" else "Edit skill"
        pulse?.cancel()
        pulse = null
        pages.removeAllViews()

        val col = vbox()
        fun label(t: String, top: Int) {
            col.addView(text(t, 12f, Glass.TEXT2, true), full(top))
        }
        label("Nama", 0)
        val etName = field("Mis. Joki tulis", skill.name, false, false)
        col.addView(etName, full(6))
        label("Instruksi (apa yang harus dilakukan AI)", 18)
        val etIns = field("Mis. Tulis dengan gaya santai pelajar, maksimal 3 paragraf", skill.instruction, false, true)
        etIns.minLines = 4
        col.addView(etIns, full(6))
        label("Contoh tulisanmu (opsional, AI akan meniru gayanya)", 18)
        val etSam = field("Tempel beberapa contoh tulisanmu di sini", skill.samples, false, true)
        etSam.minLines = 6
        col.addView(etSam, full(6))
        label("Kata pemicu (pisahkan dengan koma, kosong = selalu aktif)", 18)
        val etTrig = field("tulis,tugas,balas", skill.triggers, false, false)
        col.addView(etTrig, full(6))

        val btns = hbox()
        btns.addView(outlineButton("Batal") { go("train") }, weighted())
        btns.addView(primaryButton("Simpan") {
            skill.name = etName.text.toString().trim().ifBlank { "Skill" }
            skill.instruction = etIns.text.toString().trim()
            skill.samples = etSam.text.toString().trim()
            skill.triggers = etTrig.text.toString().trim()
            if (isNew) list.add(skill)
            Prefs.saveSkills(this, list)
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show()
            go("train")
        }, weighted(10))
        col.addView(btns, full(24))
        if (!isNew) {
            col.addView(linkButton("Hapus skill ini", Glass.DANGER) {
                AlertDialog.Builder(this)
                    .setMessage("Hapus skill \"" + skill.name + "\"?")
                    .setPositiveButton("Hapus") { _, _ ->
                        list.remove(skill)
                        Prefs.saveSkills(this, list)
                        go("train")
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }, wrap(8))
        }
        val sv = scrollOf(col)
        pages.addView(sv)
        sv.alpha = 0f
        sv.animate().alpha(1f).setDuration(150).start()
    }

    // ---------- Ingatan ----------

    private fun memoryPage(): View {
        val col = vbox()
        val items = ArrayList<View>()
        val list = Prefs.memories(this)

        val intro = text(
            "Catatan yang diingat semua AI. AI mencatat sendiri fakta penting dari obrolan, dan kamu bisa menambah atau menghapusnya di sini. Riwayat obrolan terakhir juga ikut diingat.",
            13f, Glass.TEXT2
        )
        col.addView(intro, full())
        items.add(intro)

        val addLabel = sectionLabel("Tambah catatan")
        col.addView(addLabel, full(24))
        items.add(addLabel)
        val addBox = hbox()
        val et = field("Mis. Namaku Idzam, aku suka jawaban singkat", "", false, false)
        addBox.addView(et, weighted())
        addBox.addView(primaryButton("Tambah") {
            val t = et.text.toString().trim()
            if (t.length < 3) {
                Toast.makeText(this, "Tulis catatan dulu", Toast.LENGTH_SHORT).show()
            } else {
                Prefs.addMemory(this, t)
                go("memory")
            }
        }, wrap(0, 8))
        col.addView(addBox, full(8))
        items.add(addBox)

        val label = sectionLabel("Yang diingat (" + list.size + ")")
        col.addView(label, full(28))
        items.add(label)
        val g = group()
        if (list.isEmpty()) {
            val empty = text("Belum ada. AI akan mencatat sendiri, atau ketik \"ingat bahwa ...\" di panel.", 13f, Glass.TEXT2)
            empty.setPadding(dp(14), dp(16), dp(14), dp(16))
            g.addView(empty, full())
        }
        for ((i, note) in list.withIndex()) {
            val del = Glass.icon(this, R.drawable.ic_delete, 20, Glass.MUTED)
            del.setPadding(dp(6), dp(6), dp(6), dp(6))
            del.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            del.setOnClickListener {
                list.removeAt(i)
                Prefs.saveMemories(this, list)
                go("memory")
            }
            Glass.pressable(del)
            addRow(g, row(0, 0, note, null, del))
        }
        col.addView(g, full(8))
        items.add(g)

        if (list.isNotEmpty()) {
            val clear = linkButton("Hapus semua ingatan", Glass.DANGER) {
                AlertDialog.Builder(this)
                    .setMessage("Hapus semua ingatan?")
                    .setPositiveButton("Hapus") { _, _ ->
                        Prefs.saveMemories(this, emptyList())
                        go("memory")
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }
            col.addView(clear, full(10))
            items.add(clear)
        }

        Glass.enter(this, items)
        return scrollOf(col)
    }

    // ---------- Cara pakai ----------

    private fun guidePage(): View {
        val col = vbox()
        val items = ArrayList<View>()

        fun section(n: String, title: String, body: String) {
            val b = vbox()
            val h = hbox()
            h.addView(text(n, 13f, Glass.ACCENT_DEEP, true), lp(dp(22), LinearLayout.LayoutParams.WRAP_CONTENT))
            h.addView(text(title, 15f, Glass.TEXT, true))
            b.addView(h)
            val t = text(body, 13f, Glass.TEXT2)
            t.setLineSpacing(0f, 1.2f)
            b.addView(t, lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 6, 22))
            col.addView(b, full(if (items.isEmpty()) 0 else 22))
            items.add(b)
        }

        section("1", "Aktifkan layanan",
            "Buka Home, tekan Aktifkan Vulpi di bawah rubahnya, lalu nyalakan Vulpi di halaman Aksesibilitas. Kalau tombolnya abu-abu: buka Info aplikasi, tekan menu titik tiga, pilih Izinkan setelan terbatas, lalu coba lagi. Setelah aktif, Vulpi muncul di layar sebagai maskot rubah kecil.")
        section("2", "Panel melayang",
            "Tap Vulpi untuk membuka panel. Saat panel tertutup, Vulpi tetap bisa bicara: teksnya muncul di atas kepalanya dan batang suara menari di sampingnya. Geser lewat judul panel untuk memindahkan, tarik pojok kanan bawah untuk memperbesar atau memperkecil. Tombol garis mengecilkan panel jadi gelembung. Tombol silang mematikan layanan sepenuhnya (aktifkan lagi lewat Aksesibilitas).")
        section("3", "Isi kunci API",
            "Buka menu API, isi kunci OpenRouter sekali saja. Empat AI bawaan sudah memakai model gratis: Pembaca layar, Pemikir keras, Kreatif, dan Serba tahu. Ada juga DeepSeek lewat OpenCode Zen (isi kunci OpenCode dari opencode.ai/auth). Kamu bisa mengganti model, menambah AI, atau memberi kepribadian sendiri.")
        section("4", "Pilih mode",
            "Auto: AI memilih yang paling cocok. Tugas layar dikerjakan Pembaca layar, hitungan oleh Pemikir keras, tulisan oleh Kreatif, dan lainnya oleh Serba tahu. Kalau ragu, AI bertanya ke AI lain, lalu ke kamu.\n\nCatur: Stockfish bermain, menganalisa, atau diajak ngobrol.\n\nBerpikir keras: satu AI menjawab lalu memeriksa ulang.\n\nBerdiskusi: semua AI saling menanggapi, lalu dirangkum. Pemikiran tiap AI tampil 2 baris, ketuk kartunya untuk membuka semuanya.\n\nVulpi memilih mode yang cocok sendiri. Kalau mau memaksa, ketik di panel, misalnya \"ganti mode ke diskusi\".")
        section("5", "Main catur",
            "Di mode Catur ada tiga hal. Ketik \"mulai\" (atau \"mulai hitam\") supaya Stockfish yang main: ia membaca papan, menghitung, dan menggerakkan bidak sampai selesai. Ketik \"analisa permainan ini\" supaya ia cuma menilai langkahmu tanpa menggerakkan apa pun, dan kalau kamu blunder ia akan meledek. Pesan lain dianggap ngobrol dengan Stockfish, bahkan saat permainan berjalan. Posisi dibaca AI dari gambar papan, jadi tema papan apa pun bisa, tidak perlu belajar bentuk bidak. Saat mencari papan, panel mengecil sebentar jadi gelembung. Mau berhenti? Ketik \"stop\" atau tekan tombol stop. Mulailah saat giliranmu.\n\nSaat analisa kamu bisa bilang \"hint\" untuk petunjuk bertahap, \"jalanin langkah itu\" supaya Vulpi menggerakkan sarannya, \"gantiin aku\" supaya Vulpi yang main, dan \"aku yang lanjut\" untuk kembali menganalisa. Kekuatan Vulpi saat main diatur di Pengaturan.")
        section("6", "Tanya cepat",
            "Coba ketik \"kamu pakai model apa?\" untuk tahu model yang dipakai tiap peran, atau \"stockfish jalan nggak?\" untuk mengetes mesin caturnya.")

        section("7", "Ingatan",
            "Semua AI berbagi ingatan. Mereka mencatat sendiri fakta penting dari obrolan dan mengingat riwayat obrolan terakhir, jadi tidak gampang lupa. Di panel ketik \"ingat bahwa ...\", \"apa yang kamu ingat?\", atau \"lupakan ...\". Daftar lengkapnya ada di menu Ingatan.")
        section("8", "Latih AI",
            "Di menu Latih AI kamu bisa membuat skill: instruksi tambahan, contoh tulisanmu, dan kata pemicu. Skill bawaan Joki tulis membuat AI menulis atas namamu (tugas, pesan, caption, balasan) dengan gayamu, bahkan mengetiknya langsung ke kolom teks. Lewat panel: \"latih: <instruksi>\" atau \"contoh tulisanku: <teks>\".")
        section("9", "HP miring",
            "Aplikasi bisa dipakai saat HP tegak maupun miring. Papan catur dicari ulang otomatis kalau posisinya berubah, dan panel pindah ke ruang kosong di samping atau di atas papan.")

        section("10", "Pengaturan, menu, dan penampilan",
            "Di Pengaturan kamu memilih gaya menu (bar bawah atau samping) dan isinya, kepribadian (santai, sopan, atau playful), seberapa sering Vulpi minta izin sebelum bertindak, kekuatan Stockfish saat Vulpi main, dan cara Vulpi memberi saran langkah. Di Home kamu bisa memakaikan aksesoris dan mengganti warna bulu Vulpi, dan matanya mengikuti jarimu kalau kamu menyeretnya di atas Vulpi. Pembayaran selalu ditanyakan, dan Vulpi tidak pernah mengetik kata sandi, PIN, atau kode OTP.")
        section("11", "Suara",
            "Tekan ikon mikrofon di panel Vulpi, atau tombol Bicara dengan Vulpi di Home, lalu bicara. Vulpi menjawab dengan suara. Suara Vulpi memakai Piper (neural, bahasa Indonesia) yang jalan di HP tanpa Google; pertama kali dipakai perlu beberapa detik untuk disiapkan. Pengenal ucapan memakai layanan bawaan HP dan butuh izin mikrofon (Pengaturan > Mikrofon). Wake word \"Hei Vulpi\" (eksperimen, nyalakan di Pengaturan) membuat Vulpi langsung mendengarkan tanpa menyentuh HP; ia memakai mikrofon terus-menerus sehingga lebih boros baterai, dan perlu dinyalakan lagi setelah HP restart.")
        section("12", "Gerakan tangan dan baca papan",
            "Gerakan tangan (eksperimen, nyalakan di Pengaturan): gerakkan tangan ke atas atau ke bawah di depan kamera depan, dan layar scroll. Kamera hanya diproses di HP. Baca papan catur: posisi awal dikenali langsung dari gambar, bidak di tengah partai dikelompokkan dari bentuknya lalu AI cukup menamai tiap kelompok, jadi lebih cepat dan tahan beda tema.")
        section("13", "Riwayat",
            "Semua percakapan dan aksi Vulpi tersimpan di menu Riwayat, bisa dicari dan dibaca kapan saja walau panelnya sedang tertutup.")
        section("14", "AI cadangan",
            "Urutan AI di menu API adalah urutan cadangan. Kalau satu AI kena limit atau sibuk, Vulpi otomatis pindah ke AI aktif berikutnya dan memberi tahu di panel. Untuk membaca papan catur dipakai AI yang bisa melihat gambar.")

        val warn = hbox()
        warn.gravity = Gravity.TOP
        val bar = View(this)
        bar.setBackgroundColor(Glass.ACCENT)
        warn.addView(bar, LinearLayout.LayoutParams(dp(3), LinearLayout.LayoutParams.MATCH_PARENT))
        val wt = vbox()
        wt.setPadding(dp(14), dp(2), 0, dp(2))
        wt.addView(text("Penting untuk catur", 14f, Glass.TEXT, true))
        val wb = text("Kalau kamu pakai mode catur atau lagi main catur, pastikan papan tidak tertutup apa pun, termasuk panel ini, notifikasi, dialog, iklan, atau pop-up. Kalau ada yang menutupi papan, aku tidak bisa membacanya dan permainan berhenti.", 13f, Glass.TEXT2)
        wb.setLineSpacing(0f, 1.2f)
        wt.addView(wb, full(4))
        warn.addView(wt, weighted())
        col.addView(warn, full(28))
        items.add(warn)

        val note = text(
            "Layar yang diblokir aplikasi (misalnya aplikasi bank) tampil hitam dan tidak bisa dibaca. Jangan pakai bantuan mesin catur untuk melawan orang di game online: itu curang dan bisa membuat akunmu diblokir. Aksi berisiko seperti bayar atau transfer akan ditanyakan dulu. Kalau panel menutupi sesuatu yang mau ditanyakan, geser atau kecilkan panelnya.",
            12f, Glass.MUTED
        )
        note.setLineSpacing(0f, 1.2f)
        col.addView(note, full(24))
        items.add(note)

        Glass.enter(this, items)
        return scrollOf(col)
    }
}
