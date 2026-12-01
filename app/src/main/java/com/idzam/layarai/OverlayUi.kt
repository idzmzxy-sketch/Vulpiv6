package com.idzam.layarai

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Gelembung + panel chat mengambang bergaya kaca (TYPE_ACCESSIBILITY_OVERLAY, tanpa izin "tampil di atas aplikasi lain"). */
class OverlayUi(private val svc: AssistService) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val imm = svc.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val main = Handler(Looper.getMainLooper())
    private val dm = svc.resources.displayMetrics
    private fun dp(v: Int): Int = (v * dm.density).toInt()

    private lateinit var panel: FrameLayout
    private lateinit var bubble: FrameLayout
    private lateinit var logCol: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var modeLabel: TextView
    private lateinit var modeIcon: ImageView
    private lateinit var btnTts: ImageView
    private lateinit var btnStop: ImageView
    private lateinit var statusView: TextView
    private lateinit var panelLp: WindowManager.LayoutParams
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var statusAnim: ObjectAnimator? = null

    // maskot, waveform, subtitle
    private lateinit var headerFox: VulpiView
    private lateinit var bubbleFox: VulpiView
    private lateinit var wave: WaveView
    private lateinit var micBtn: ImageView
    private var listeningOn = false
    private lateinit var caption: TextView
    private var thinkingOn = false
    private var typingOn = false
    private val speechSafety = Runnable { speechEnd() }
    private val captionHide = Runnable { if (built) caption.visibility = View.GONE }
    private val waveHide = Runnable { if (built && !wave.active) wave.visibility = View.INVISIBLE }
    private val waveOff = Runnable {
        if (built) {
            wave.active = false
            main.postDelayed(waveHide, 500)
        }
    }

    // permintaan izin (Ya / Batal)
    @Volatile private var confirmCb: ((Boolean) -> Unit)? = null
    private var confirmCard: View? = null

    private var built = false
    private var panelOn = false
    private var bubbleOn = false
    private var hidden = false
    private var ghosted = false
    private var focusable = false

    private fun screenW(): Int = try { wm.currentWindowMetrics.bounds.width() } catch (_: Throwable) { dm.widthPixels }
    private fun screenH(): Int = try { wm.currentWindowMetrics.bounds.height() } catch (_: Throwable) { dm.heightPixels }

    @Suppress("DEPRECATION")
    private fun newLp(w: Int, h: Int, blur: Boolean): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (blur && Build.VERSION.SDK_INT >= 31) {
            // Kaca buram di belakang panel (hanya berefek jika ROM mengaktifkan blur antar-jendela).
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = dp(24)
        }
        return lp
    }

    // ---------- siklus hidup ----------

    fun show() {
        svc.onMain {
            buildBubble()
            buildPanel()
            val pw = min(dp(Prefs.panelW(svc)), screenW() - dp(16))
            val ph = min(dp(Prefs.panelH(svc)), screenH() - dp(120))
            panelLp = newLp(max(pw, dp(240)), max(ph, dp(260)), true)
            panelLp.flags = panelLp.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            panelLp.x = dp(12)
            panelLp.y = dp(90)
            bubbleLp = newLp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, false)
            bubbleLp.x = dp(12)
            bubbleLp.y = dp(200)
            built = true
            showPanel()
            refreshChips()
            addAi(Persona.greeting(Persona.current))
        }
    }

    fun remove() {
        svc.onMain {
            if (panelOn) {
                try { wm.removeView(panel) } catch (_: Throwable) {}
                panelOn = false
            }
            if (bubbleOn) {
                try { wm.removeView(bubble) } catch (_: Throwable) {}
                bubbleOn = false
            }
        }
    }

    // ---------- pembuat komponen ----------

    private fun iconBtn(res: Int, onClick: () -> Unit): ImageView {
        val v = ImageView(svc)
        v.setImageResource(res)
        v.setColorFilter(Glass.TEXT2)
        v.scaleType = ImageView.ScaleType.FIT_CENTER
        val p = dp(7)
        v.setPadding(p, p, p, p)
        v.setOnClickListener { onClick() }
        Glass.pressable(v)
        return v
    }

    private fun addTo(parent: LinearLayout, v: View, w: Int, h: Int, left: Int = 0) {
        val lp = LinearLayout.LayoutParams(w, h)
        lp.leftMargin = left
        parent.addView(v, lp)
    }

    private fun modeIconRes(m: String): Int = when (m) {
        "catur" -> R.drawable.ic_chess
        "pikir" -> R.drawable.ic_think
        "diskusi" -> R.drawable.ic_discuss
        else -> R.drawable.ic_auto
    }

    private fun buildBubble() {
        val f = FrameLayout(svc)
        val col = LinearLayout(svc)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.START

        // subtitle di atas maskot
        caption = TextView(svc)
        caption.setTextColor(Glass.TEXT)
        caption.textSize = 12.5f
        caption.maxWidth = dp(230)
        caption.maxLines = 4
        caption.ellipsize = TextUtils.TruncateAt.END
        caption.setPadding(dp(12), dp(8), dp(12), dp(8))
        caption.background = Glass.surface(svc, 14, Glass.c(0xF5FFFDF9), Glass.BORDER_STRONG)
        caption.visibility = View.GONE
        col.addView(caption, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // maskot + waveform di sampingnya
        val row = LinearLayout(svc)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        bubbleFox = VulpiView(svc)
        row.addView(bubbleFox, LinearLayout.LayoutParams(dp(60), dp(60)))
        wave = WaveView(svc)
        wave.visibility = View.INVISIBLE
        row.addView(wave, LinearLayout.LayoutParams(dp(34), dp(26)))
        col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        f.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        bubble = f
        // saat subtitle muncul atau hilang, geser jendela supaya maskot tidak ikut melompat
        f.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val dh = (bottom - top) - (oldBottom - oldTop)
            if (bubbleOn && oldBottom - oldTop > 0 && dh != 0) {
                bubbleLp.y = max(0, bubbleLp.y - dh)
                main.post { try { wm.updateViewLayout(bubble, bubbleLp) } catch (_: Throwable) {} }
            }
        }
        makeDraggable(f, { bubbleLp }, f) { showPanel() }
    }

    private fun buildPanel() {
        val root = FrameLayout(svc)
        root.background = Glass.darkCard(svc, 18)
        panel = root

        val content = LinearLayout(svc)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(10), dp(8), dp(10), dp(10))
        root.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // Header: logo + judul (area geser) + chip mode + tombol
        val header = LinearLayout(svc)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val drag = LinearLayout(svc)
        drag.orientation = LinearLayout.HORIZONTAL
        drag.gravity = Gravity.CENTER_VERTICAL
        headerFox = VulpiView(svc)
        addTo(drag, headerFox, dp(38), dp(38))
        val title = TextView(svc)
        title.text = "Vulpi"
        title.setTextColor(Glass.TEXT)
        title.textSize = 13f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        addTo(drag, title, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, dp(6))
        header.addView(drag, LinearLayout.LayoutParams(0, dp(40), 1f))
        makeDraggable(drag, { panelLp }, root, null)

        // chip mode (ketuk untuk ganti)
        val chip = LinearLayout(svc)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.background = Glass.surface(svc, 8, Glass.SURFACE2, Glass.BORDER)
        chip.setPadding(dp(8), dp(4), dp(9), dp(4))
        modeIcon = ImageView(svc)
        modeIcon.setColorFilter(Glass.TEXT2)
        addTo(chip, modeIcon, dp(14), dp(14))
        modeLabel = TextView(svc)
        modeLabel.setTextColor(Glass.TEXT)
        modeLabel.textSize = 11f
        modeLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        addTo(chip, modeLabel, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, dp(4))
        chip.setOnClickListener { cycleMode() }
        Glass.pressable(chip)
        addTo(header, chip, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, dp(4))

        btnTts = iconBtn(R.drawable.ic_volume_off) {
            Prefs.setTts(svc, !Prefs.tts(svc))
            if (!Prefs.tts(svc)) svc.stopSpeaking()
            refreshChips()
        }
        addTo(header, btnTts, dp(32), dp(32), dp(4))
        addTo(header, iconBtn(R.drawable.ic_minimize) { showBubble() }, dp(32), dp(32), dp(4))
        addTo(header, iconBtn(R.drawable.ic_close) { svc.exit() }, dp(32), dp(32), dp(4))
        content.addView(header)

        // Log percakapan
        logCol = LinearLayout(svc)
        logCol.orientation = LinearLayout.VERTICAL
        scroll = ScrollView(svc)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(logCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        val slp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        slp.topMargin = dp(6)
        content.addView(scroll, slp)

        // Status (mis. "Berpikir...")
        statusView = TextView(svc)
        statusView.setTextColor(Glass.ACCENT_DEEP)
        statusView.textSize = 11f
        statusView.typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
        statusView.visibility = View.GONE
        statusView.setPadding(dp(4), dp(3), dp(4), dp(1))
        content.addView(statusView)

        // Input
        input = EditText(svc)
        input.hint = "Tanya atau perintahkan AI"
        input.setHintTextColor(Glass.MUTED)
        input.setTextColor(Glass.TEXT)
        input.textSize = 14f
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.background = Glass.surface(svc, 10, Glass.SURFACE, Glass.BORDER_STRONG)
        input.setPadding(dp(12), dp(8), dp(12), dp(8))
        input.setOnFocusChangeListener { _, focused ->
            typingOn = focused
            foxBase()
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) {
                submit()
                true
            } else {
                false
            }
        }
        input.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                setFocusable(true)
                main.postDelayed({
                    input.requestFocus()
                    imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                }, 150)
            }
            false
        }
        micBtn = iconBtn(R.drawable.ic_mic) { svc.toggleVoiceInput() }
        micBtn.background = Glass.surface(svc, 10, Glass.SURFACE2, Glass.BORDER)
        micBtn.setColorFilter(Glass.TEXT2)
        btnStop = iconBtn(R.drawable.ic_stop) { svc.agent.stop() }
        btnStop.visibility = View.GONE
        val btnSend = iconBtn(R.drawable.ic_send) { submit() }
        btnSend.background = Glass.accent(svc, 10)
        btnSend.setColorFilter(Glass.ON_ACCENT)
        val row = LinearLayout(svc)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addTo(row, micBtn, dp(36), dp(36), dp(6))
        addTo(row, btnStop, dp(36), dp(36), dp(6))
        addTo(row, btnSend, dp(36), dp(36), dp(6))
        val rlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = dp(6)
        content.addView(row, rlp)

        // Pegangan ubah ukuran (pojok kanan bawah)
        val handle = ImageView(svc)
        handle.setImageResource(R.drawable.ic_resize)
        handle.setColorFilter(Glass.MUTED)
        handle.setPadding(dp(2), dp(2), dp(2), dp(2))
        val hlp = FrameLayout.LayoutParams(dp(22), dp(22))
        hlp.gravity = Gravity.BOTTOM or Gravity.END
        hlp.setMargins(0, 0, dp(2), dp(2))
        root.addView(handle, hlp)
        makeResizable(handle)

        // Sentuhan di luar panel: tutup keyboard agar fokus kembali ke aplikasi di bawah
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closeKeyboard()
            false
        }
    }

    private fun makeDraggable(handle: View, lp: () -> WindowManager.LayoutParams, target: View, onTap: (() -> Unit)?) {
        var sx = 0f
        var sy = 0f
        var ox = 0
        var oy = 0
        var moved = false
        handle.setOnTouchListener { _, e ->
            val params = lp()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX
                    sy = e.rawY
                    ox = params.x
                    oy = params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx
                    val dy = e.rawY - sy
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        params.x = (ox + dx).toInt()
                        params.y = (oy + dy).toInt()
                        try { wm.updateViewLayout(target, params) } catch (_: Throwable) {}
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                }
            }
            true
        }
    }

    private fun makeResizable(handle: View) {
        var sx = 0f
        var sy = 0f
        var ow = 0
        var oh = 0
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX
                    sy = e.rawY
                    ow = panelLp.width
                    oh = panelLp.height
                }
                MotionEvent.ACTION_MOVE -> {
                    val w = (ow + (e.rawX - sx)).toInt().coerceIn(dp(240), max(dp(240), screenW() - dp(8)))
                    val h = (oh + (e.rawY - sy)).toInt().coerceIn(dp(260), max(dp(260), screenH() - dp(60)))
                    panelLp.width = w
                    panelLp.height = h
                    try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
                }
                MotionEvent.ACTION_UP -> {
                    Prefs.setPanelSize(svc, (panelLp.width / dm.density).toInt(), (panelLp.height / dm.density).toInt())
                }
            }
            true
        }
    }

    // ---------- panel <-> gelembung ----------

    private fun showPanel() {
        if (!built) return
        if (bubbleOn) {
            panelLp.x = bubbleLp.x
            panelLp.y = bubbleLp.y
            try { wm.removeView(bubble) } catch (_: Throwable) {}
            bubbleOn = false
        }
        if (!panelOn) {
            // jaga agar panel tidak keluar layar
            panelLp.width = min(panelLp.width, screenW() - dp(16))
            panelLp.height = min(panelLp.height, screenH() - dp(16))
            panelLp.x = panelLp.x.coerceIn(0, max(0, screenW() - panelLp.width))
            panelLp.y = panelLp.y.coerceIn(0, max(0, screenH() - panelLp.height))
            wm.addView(panel, panelLp)
            panelOn = true
            panel.alpha = 0f
            panel.scaleX = 0.92f
            panel.scaleY = 0.92f
            panel.animate().alpha(if (hidden) 0f else 1f).scaleX(1f).scaleY(1f).setDuration(220)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        applyFlags()
    }

    private fun showBubble() {
        if (!built) return
        closeKeyboard()
        if (panelOn) {
            bubbleLp.x = panelLp.x
            bubbleLp.y = panelLp.y
            try { wm.removeView(panel) } catch (_: Throwable) {}
            panelOn = false
        }
        if (!bubbleOn) {
            wm.addView(bubble, bubbleLp)
            bubbleOn = true
            bubble.alpha = 0f
            bubble.animate().alpha(if (hidden) 0f else 1f).setDuration(180).start()
        }
        applyFlags()
    }

    // ---------- keyboard ----------

    private fun setFocusable(f: Boolean) {
        if (!panelOn || focusable == f) return
        focusable = f
        panelLp.flags = if (f) {
            panelLp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            panelLp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
    }

    private fun closeKeyboard() {
        if (!built) return
        if (focusable) {
            try { imm.hideSoftInputFromWindow(input.windowToken, 0) } catch (_: Throwable) {}
            input.clearFocus()
            setFocusable(false)
        }
    }

    private fun submit() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        svc.voiceTurn = false
        input.setText("")
        submitText(t)
    }

    private fun submitText(t: String) {
        closeKeyboard()
        addUser(t)
        val cb = confirmCb
        if (cb != null) {
            val low = t.lowercase()
            if (Regex("^(ya|iya|yap|oke|ok|lanjut|gas|boleh|yes|setuju)\\W*$").containsMatchIn(low)) {
                cb(true)
                return
            }
            if (Regex("^(batal|tidak|nggak|gak|jangan|no)\\W*$").containsMatchIn(low)) {
                cb(false)
                return
            }
        }
        svc.agent.submit(t)
    }

    private fun cycleMode() {
        if (svc.agent.isRunning()) {
            addNote("Lagi bekerja. Hentikan dulu (ketik \"stop\") sebelum ganti mode.")
            return
        }
        val order = listOf("auto", "catur", "pikir", "diskusi")
        val next = order[(order.indexOf(Prefs.mode(svc)) + 1) % order.size]
        Prefs.setMode(svc, next)
        refreshChips()
        addNote("Mode sekarang: " + svc.agent.modeName(next))
        if (next == "catur") addAi("Mode catur aktif. Ketik \"mulai\" supaya aku yang main, atau \"analisa permainan ini\" supaya aku cuma menilai langkahmu.")
    }

    // ---------- tak terlihat / tak tersentuh ----------

    /** Sembunyikan total (transparan + tidak tersentuh). Dipakai jarang karena terlihat berkedip. */
    fun hide(h: Boolean) {
        svc.onMain {
            hidden = h
            applyFlags()
        }
    }

    /** Hanya membuat overlay tidak tersentuh (tanpa perubahan tampilan) agar tap AI tidak mengenai panel. */
    fun ghost(g: Boolean) {
        svc.onMain {
            ghosted = g
            applyFlags()
        }
    }

    private fun applyFlags() {
        val nt = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val off = hidden || ghosted
        val a = if (hidden) 0f else 1f
        if (panelOn) {
            panelLp.flags = if (off) panelLp.flags or nt else panelLp.flags and nt.inv()
            if (hidden || panel.alpha == 0f) panel.alpha = a
            try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
        }
        if (bubbleOn) {
            bubbleLp.flags = if (off) bubbleLp.flags or nt else bubbleLp.flags and nt.inv()
            if (hidden || bubble.alpha == 0f) bubble.alpha = a
            try { wm.updateViewLayout(bubble, bubbleLp) } catch (_: Throwable) {}
        }
    }

    /**
     * Pindahkan/kecilkan panel supaya tidak menutupi area r (mis. papan catur).
     * Memilih ruang kosong terbaik di atas, bawah, kiri, atau kanan area itu (kiri/kanan penting saat HP miring).
     */
    fun avoid(r: Rect) {
        svc.onMain {
            if (built && panelOn) {
                val sw = screenW()
                val sh = screenH()
                val m = dp(8)
                val overlaps = panelLp.x < r.right && panelLp.x + panelLp.width > r.left &&
                    panelLp.y < r.bottom && panelLp.y + panelLp.height > r.top
                if (overlaps) {
                    val minW = min(dp(240), sw - 2 * m)
                    val minH = dp(150)
                    val wantW = min(dp(Prefs.panelW(svc)), sw - 2 * m)
                    val wantH = min(dp(Prefs.panelH(svc)), sh - 2 * m)
                    // x, y, lebar, tinggi tiap ruang kosong
                    val regions = arrayOf(
                        intArrayOf(m, m, sw - 2 * m, r.top - 2 * m),
                        intArrayOf(m, r.bottom + m, sw - 2 * m, sh - r.bottom - 2 * m),
                        intArrayOf(m, m, r.left - 2 * m, sh - 2 * m),
                        intArrayOf(r.right + m, m, sw - r.right - 2 * m, sh - 2 * m)
                    )
                    var best = -1
                    var bestScore = 0
                    var bw = 0
                    var bh = 0
                    for ((i, g) in regions.withIndex()) {
                        if (g[2] < minW || g[3] < minH) continue
                        val fw = min(wantW, g[2])
                        val fh = min(wantH, g[3])
                        val full = if (fw == wantW && fh == wantH) 1 else 0
                        val score = full * 100000000 + fw * fh
                        if (score > bestScore) {
                            bestScore = score
                            best = i
                            bw = fw
                            bh = fh
                        }
                    }
                    if (best < 0) {
                        showBubble()
                    } else {
                        val g = regions[best]
                        panelLp.width = bw
                        panelLp.height = bh
                        panelLp.x = panelLp.x.coerceIn(g[0], max(g[0], g[0] + g[2] - bw))
                        panelLp.y = panelLp.y.coerceIn(g[1], max(g[1], g[1] + g[3] - bh))
                        if (best == 1) panelLp.y = g[1]
                        if (best == 0) panelLp.y = g[1]
                        if (best == 2) panelLp.x = g[0]
                        if (best == 3) panelLp.x = g[0]
                        if (panelOn) {
                            try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
                        }
                    }
                }
            }
        }
    }

    /** Dipanggil saat layar diputar: jaga panel dan gelembung tetap di dalam layar baru. */
    fun onRotate() {
        svc.onMain {
            if (built) {
                val sw = screenW()
                val sh = screenH()
                val m = dp(8)
                panelLp.width = min(panelLp.width, sw - 2 * m)
                panelLp.height = min(panelLp.height, sh - 2 * m)
                panelLp.x = panelLp.x.coerceIn(0, max(0, sw - panelLp.width))
                panelLp.y = panelLp.y.coerceIn(0, max(0, sh - panelLp.height))
                bubbleLp.x = bubbleLp.x.coerceIn(0, max(0, sw - max(dp(68), bubble.width)))
                bubbleLp.y = bubbleLp.y.coerceIn(0, max(0, sh - max(dp(68), bubble.height)))
                if (panelOn) {
                    try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
                }
                if (bubbleOn) {
                    try { wm.updateViewLayout(bubble, bubbleLp) } catch (_: Throwable) {}
                }
            }
        }
    }

    // ---------- mode pindai (mencari papan catur) ----------

    private var scanWasPanel = false
    private var savedX = 0
    private var savedY = 0

    /** on = panel mengecil jadi gelembung di pojok kanan atas dan keyboard ditutup; off = panel kembali. */
    fun scanMode(on: Boolean) {
        svc.onMain {
            if (built) {
                if (on) {
                    closeKeyboard()
                    scanWasPanel = panelOn
                    if (panelOn) {
                        savedX = panelLp.x
                        savedY = panelLp.y
                        showBubble()
                        bubbleLp.x = max(0, screenW() - dp(70))
                        bubbleLp.y = dp(28)
                        if (bubbleOn) {
                            try { wm.updateViewLayout(bubble, bubbleLp) } catch (_: Throwable) {}
                        }
                    }
                } else if (scanWasPanel) {
                    scanWasPanel = false
                    showPanel()
                    panelLp.x = savedX
                    panelLp.y = savedY
                    if (panelOn) {
                        try { wm.updateViewLayout(panel, panelLp) } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    // ---------- isi percakapan ----------

    private fun maxBubbleWidth(): Int = ((if (built) panelLp.width else dp(330)) * 0.82f).toInt()

    private fun push(v: View, gravity: Int) {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.gravity = gravity
        lp.topMargin = dp(5)
        logCol.addView(v, lp)
        if (logCol.childCount > 90) logCol.removeViewAt(0)
        v.alpha = 0f
        v.translationY = dp(8).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(220).start()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubbleText(text: String, mine: Boolean): TextView {
        val t = TextView(svc)
        t.text = text
        t.setTextColor(Glass.TEXT)
        t.textSize = 13.5f
        t.maxWidth = maxBubbleWidth()
        if (mine) {
            t.setPadding(dp(11), dp(7), dp(11), dp(7))
            t.background = Glass.tile(svc, true, 12)
        } else {
            t.setPadding(dp(2), dp(2), dp(2), dp(2))
            t.setLineSpacing(0f, 1.1f)
        }
        return t
    }

    fun addUser(text: String) {
        ChatLog.get(svc).add(ChatLog.USER, text)
        main.post {
            if (built) {
                push(bubbleText(text, true), Gravity.END)
                bubbleFox.poke()
                headerFox.poke()
            }
        }
    }

    fun addAi(text: String) {
        ChatLog.get(svc).add(ChatLog.AI, text)
        main.post {
            if (built) {
                push(bubbleText(text, false), Gravity.START)
                speakFx(text)
            }
        }
    }

    fun addNote(text: String) {
        ChatLog.get(svc).add(ChatLog.NOTE, text)
        main.post {
            if (built) {
                if (text.startsWith("Gagal")) foxFlash(Mood.CONFUSED, 2500L)
                val t = TextView(svc)
                t.text = text
                t.setTextColor(Glass.MUTED)
                t.textSize = 11f
                t.setPadding(dp(4), 0, dp(4), 0)
                t.maxWidth = maxBubbleWidth()
                push(t, Gravity.START)
            }
        }
    }

    /** Kartu pemikiran satu AI: tampil 2 baris, ketuk untuk membuka semuanya. */
    fun addThought(name: String, tag: String, color: Int, preview: String, full: String) {
        main.post {
            if (built) {
                val card = LinearLayout(svc)
                card.orientation = LinearLayout.VERTICAL
                card.background = Glass.surface(svc, 10, Glass.SURFACE2, Glass.BORDER)
                card.setPadding(dp(10), dp(8), dp(10), dp(8))

                val head = LinearLayout(svc)
                head.orientation = LinearLayout.HORIZONTAL
                head.gravity = Gravity.CENTER_VERTICAL
                val dot = View(svc)
                dot.background = Glass.circle(color, Glass.BORDER_STRONG, dp(1))
                addTo(head, dot, dp(9), dp(9))
                val nm = TextView(svc)
                nm.text = name
                nm.setTextColor(Glass.TEXT)
                nm.textSize = 12f
                nm.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                addTo(head, nm, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, dp(6))
                val tg = TextView(svc)
                tg.text = tag
                tg.setTextColor(Glass.MUTED)
                tg.textSize = 10f
                addTo(head, tg, 0, LinearLayout.LayoutParams.WRAP_CONTENT, dp(6))
                (tg.layoutParams as LinearLayout.LayoutParams).weight = 1f
                val chev = ImageView(svc)
                chev.setImageResource(R.drawable.ic_chevron)
                chev.setColorFilter(Glass.TEXT2)
                addTo(head, chev, dp(18), dp(18))
                card.addView(head)

                val body = TextView(svc)
                body.text = preview
                body.setTextColor(Glass.TEXT2)
                body.textSize = 12f
                body.maxLines = 2
                body.ellipsize = TextUtils.TruncateAt.END
                val blp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                blp.topMargin = dp(4)
                card.addView(body, blp)

                var open = false
                card.setOnClickListener {
                    open = !open
                    if (open) {
                        body.maxLines = 400
                        body.ellipsize = null
                        body.text = full
                    } else {
                        body.maxLines = 2
                        body.ellipsize = TextUtils.TruncateAt.END
                        body.text = preview
                    }
                    chev.animate().rotation(if (open) 90f else 0f).setDuration(180).start()
                }
                Glass.pressable(card)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.topMargin = dp(5)
                logCol.addView(card, lp)
                card.alpha = 0f
                card.animate().alpha(1f).setDuration(220).start()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    fun setStatus(text: String?) {
        main.post {
            if (built) {
                statusAnim?.cancel()
                statusAnim = null
                thinkingOn = text != null
                foxBase()
                if (text == null) {
                    statusView.visibility = View.GONE
                } else {
                    statusView.text = text
                    statusView.visibility = View.VISIBLE
                    val a = ObjectAnimator.ofFloat(statusView, "alpha", 0.4f, 1f)
                    a.duration = 700
                    a.repeatCount = ObjectAnimator.INFINITE
                    a.repeatMode = ObjectAnimator.REVERSE
                    a.start()
                    statusAnim = a
                }
            }
        }
    }

    // ---------- maskot ----------

    private fun foxBase() {
        if (!built) return
        val m = if (thinkingOn) Mood.THINKING else if (typingOn) Mood.LISTENING else Mood.IDLE
        bubbleFox.setBase(m)
        headerFox.setBase(m)
    }

    private fun foxFlash(m: Mood, ms: Long) {
        if (!built) return
        bubbleFox.flash(m, ms)
        headerFox.flash(m, ms)
    }

    /** Vulpi senang sebentar (mis. langkahmu bagus). */
    fun cheer() {
        main.post { foxFlash(Mood.HAPPY, 2600L) }
    }

    private fun looksLikeProblem(t: String): Boolean {
        val l = t.lowercase()
        return l.contains("gagal") || l.contains("nggak mau") || l.contains("belum nemu") ||
            l.contains("belum ada ai") || l.contains("berhenti dulu")
    }

    /**
     * Vulpi bicara. Subtitle selalu muncul di atas kepalanya. Kalau suara jawaban menyala, animasi mulut dan
     * waveform menunggu suara yang sebenarnya (speechStart/speechEnd); kalau tidak, memakai perkiraan durasi.
     */
    private fun speakFx(text: String) {
        val ms = (text.length * 60L).coerceIn(1800L, 12000L)
        val problem = looksLikeProblem(text)
        caption.text = text
        caption.visibility = View.VISIBLE
        main.removeCallbacks(captionHide)
        if (problem) {
            foxFlash(Mood.CONFUSED, 2800L)
            main.postDelayed(captionHide, ms + 1500L)
            return
        }
        if (svc.willSpeak()) {
            // pengaman: kalau suara tidak pernah mulai, subtitle hilang sendiri
            main.postDelayed(captionHide, 9000L)
            return
        }
        foxFlash(Mood.SPEAKING, ms)
        main.removeCallbacks(waveOff)
        main.removeCallbacks(waveHide)
        wave.visibility = View.VISIBLE
        wave.active = true
        main.postDelayed(waveOff, ms)
        main.postDelayed(captionHide, ms + 1500L)
    }

    /** Suara benar-benar mulai terdengar: mulut dan batang suara bergerak. */
    fun speechStart() {
        main.post {
            if (!built) return@post
            main.removeCallbacks(waveOff)
            main.removeCallbacks(waveHide)
            main.removeCallbacks(captionHide)
            foxFlash(Mood.SPEAKING, 90000L)
            wave.visibility = View.VISIBLE
            wave.active = true
            main.removeCallbacks(speechSafety)
            main.postDelayed(speechSafety, 90000L)
        }
    }

    /** Level suara asli (0..1) dari Piper untuk menggerakkan mulut dan batang suara. */
    fun speechLevel(v: Float) {
        main.post {
            if (built) {
                bubbleFox.setTalk(v)
                headerFox.setTalk(v)
                wave.setExternal(v)
            }
        }
    }

    // ---------- mendengarkan (perintah suara) ----------

    fun listenStart() {
        main.post {
            if (!built) return@post
            listeningOn = true
            micBtn.setColorFilter(Glass.ACCENT_DEEP)
            micBtn.background = Glass.surface(svc, 10, Glass.ACCENT_SOFT, Glass.ACCENT)
            input.hint = "Aku mendengarkan..."
            foxFlash(Mood.LISTENING, 60000L)
            main.removeCallbacks(waveHide)
            main.removeCallbacks(captionHide)
            wave.visibility = View.VISIBLE
            wave.active = true
            caption.text = "Mendengarkan..."
            caption.visibility = View.VISIBLE
        }
    }

    fun listenLevel(v: Float) {
        main.post { if (built && listeningOn) wave.setExternal(v) }
    }

    fun listenPartial(t: String) {
        main.post {
            if (built && listeningOn) {
                input.setText(t)
                input.setSelection(t.length)
                caption.text = t
            }
        }
    }

    fun listenEnd() {
        main.post {
            if (!built) return@post
            listeningOn = false
            micBtn.setColorFilter(Glass.TEXT2)
            micBtn.background = Glass.surface(svc, 10, Glass.SURFACE2, Glass.BORDER)
            input.hint = "Tanya atau perintahkan AI"
            bubbleFox.endFlash()
            headerFox.endFlash()
            wave.setExternal(-1f)
            wave.active = false
            main.removeCallbacks(waveHide)
            main.postDelayed(waveHide, 500L)
            main.removeCallbacks(captionHide)
            main.postDelayed(captionHide, 1200L)
        }
    }

    /** Hasil ucapan masuk sebagai pesan; Vulpi akan menjawab dengan suara. */
    fun submitVoice(t: String) {
        main.post {
            if (built) {
                input.setText("")
                submitText(t)
            }
        }
    }

    /** Suara selesai: mulut berhenti, subtitle hilang sebentar lagi. */
    fun speechEnd() {
        main.post {
            if (!built) return@post
            main.removeCallbacks(speechSafety)
            bubbleFox.endFlash()
            headerFox.endFlash()
            bubbleFox.setTalk(-1f)
            headerFox.setTalk(-1f)
            wave.setExternal(-1f)
            wave.active = false
            main.removeCallbacks(waveHide)
            main.postDelayed(waveHide, 500L)
            main.removeCallbacks(captionHide)
            main.postDelayed(captionHide, 1500L)
        }
    }

    // ---------- permintaan izin ----------

    private fun chipButton(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(svc)
        t.text = label
        t.textSize = 13f
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(14), dp(8), dp(14), dp(8))
        if (primary) {
            t.setTextColor(Glass.ON_ACCENT)
            t.background = Glass.accent(svc, 10)
        } else {
            t.setTextColor(Glass.TEXT)
            t.background = Glass.surface(svc, 10, Color.TRANSPARENT, Glass.BORDER_STRONG)
        }
        t.setOnClickListener { onClick() }
        Glass.pressable(t)
        return t
    }

    private fun showConfirmCard(question: String, cb: (Boolean) -> Unit) {
        if (!built) {
            cb(false)
            return
        }
        showPanel()
        val card = LinearLayout(svc)
        card.orientation = LinearLayout.VERTICAL
        card.background = Glass.surface(svc, 12, Glass.ACCENT_SOFT, Glass.ACCENT)
        card.setPadding(dp(12), dp(10), dp(12), dp(10))
        val q = TextView(svc)
        q.text = question
        q.setTextColor(Glass.TEXT)
        q.textSize = 13f
        card.addView(q)
        val row = LinearLayout(svc)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.END
        row.addView(chipButton("Batal", false) { cb(false) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val yesLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        yesLp.leftMargin = dp(8)
        row.addView(chipButton("Ya, lanjut", true) { cb(true) }, yesLp)
        val rlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = dp(8)
        card.addView(row, rlp)
        confirmCard = card
        foxFlash(Mood.LISTENING, 6000L)
        push(card, Gravity.START)
    }

    private fun removeConfirmCard() {
        val c = confirmCard ?: return
        confirmCard = null
        try { logCol.removeView(c) } catch (_: Throwable) {}
    }

    /**
     * Tanya pengguna (Ya / Batal) dan tunggu jawabannya. Panggil dari worker thread.
     * Tanpa jawaban dalam 90 detik, atau kalau tugas dihentikan, dianggap Batal.
     */
    fun confirm(question: String): Boolean {
        ChatLog.get(svc).add(ChatLog.NOTE, "Minta izin: $question")
        val latch = CountDownLatch(1)
        val answer = AtomicBoolean(false)
        val done = AtomicBoolean(false)
        val cb: (Boolean) -> Unit = { ok ->
            if (done.compareAndSet(false, true)) {
                answer.set(ok)
                confirmCb = null
                latch.countDown()
            }
        }
        confirmCb = cb
        main.post { showConfirmCard(question, cb) }
        val t0 = System.currentTimeMillis()
        while (!latch.await(400, TimeUnit.MILLISECONDS)) {
            if (svc.agent.isCancelled() || System.currentTimeMillis() - t0 > 90000L) {
                cb(false)
                break
            }
        }
        main.post { removeConfirmCard() }
        ChatLog.get(svc).add(ChatLog.NOTE, if (answer.get()) "Izin diberikan." else "Izin ditolak.")
        return answer.get()
    }

    fun setBusy(b: Boolean) {
        main.post { if (built) btnStop.visibility = if (b) View.VISIBLE else View.GONE }
    }

    fun refreshChips() {
        main.post {
            if (built) {
                val m = Prefs.mode(svc)
                modeLabel.text = svc.agent.modeName(m)
                modeIcon.setImageResource(modeIconRes(m))
                btnTts.setImageResource(if (Prefs.tts(svc)) R.drawable.ic_volume_on else R.drawable.ic_volume_off)
                input.hint = when (m) {
                    "catur" -> "\"mulai\", \"analisa\", atau ngobrol"
                    "pikir" -> "Soal yang perlu dipikir keras"
                    "diskusi" -> "Tanya, biar AI-AI berdiskusi"
                    else -> "Tanya atau perintahkan AI"
                }
            }
        }
    }
}
