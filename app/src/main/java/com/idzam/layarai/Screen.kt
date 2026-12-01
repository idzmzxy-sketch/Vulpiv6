package com.idzam.layarai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Semua operasi layar: screenshot, baca UI, klik, swipe, ketik. Dipanggil dari worker thread. */
class Screen(private val s: AssistService) {
    @Volatile private var lastW = 0
    @Volatile private var lastH = 0

    /** Node hasil dump terakhir; indeksnya dipakai AI sebagai id (#0, #1, ...). */
    private val nodes = ArrayList<AccessibilityNodeInfo>()

    fun capture(): Bitmap? {
        for (attempt in 0 until 3) {
            var result: Bitmap? = null
            val latch = CountDownLatch(1)
            s.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                s.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
                            if (hw != null) {
                                result = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            try { shot.hardwareBuffer.close() } catch (_: Throwable) {}
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
            latch.await(6, TimeUnit.SECONDS)
            val r = result
            if (r != null) {
                lastW = r.width
                lastH = r.height
                return r
            }
            Thread.sleep(1100)
        }
        return null
    }

    /** Root jendela aplikasi di bawah overlay (bukan overlay kita sendiri). */
    fun activeRoot(): AccessibilityNodeInfo? {
        val r = s.rootInActiveWindow
        if (r != null && r.packageName?.toString() != s.packageName) return r
        try {
            for (w in s.windows) {
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val rt = w.root
                    if (rt != null && rt.packageName?.toString() != s.packageName) return rt
                }
            }
        } catch (_: Throwable) {
        }
        return r
    }

    /** Daftar elemen UI bernomor: #id jenis "teks" (x,y) dalam piksel screenshot yang dikirim. */
    fun dump(scale: Float): String {
        nodes.clear()
        val root = activeRoot() ?: return "Aplikasi aktif: (tidak diketahui)\n(pohon UI tidak tersedia)"
        val sb = StringBuilder()
        sb.append("Aplikasi aktif: ").append(root.packageName).append("\nElemen UI (#id jenis \"teks\" (x,y)):\n")
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || nodes.size >= 160 || depth > 30) return
            if (n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.replace("\n", " ")?.take(80)
                val kind = when {
                    n.isEditable -> "isi"
                    n.isClickable -> "klik"
                    n.isScrollable -> "scroll"
                    else -> "teks"
                }
                val interesting = !t.isNullOrBlank() || n.isClickable || n.isEditable || n.isScrollable
                if (interesting) {
                    n.getBoundsInScreen(r)
                    if (r.width() > 0 && r.height() > 0) {
                        val cx = (r.centerX() / scale).toInt()
                        val cy = (r.centerY() / scale).toInt()
                        sb.append("#").append(nodes.size).append(" ").append(kind).append(" \"")
                            .append(t ?: "").append("\" (").append(cx).append(",").append(cy).append(")\n")
                        nodes.add(n)
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        if (nodes.isEmpty()) sb.append("(tidak ada elemen terbaca, pakai koordinat dari screenshot)\n")
        return sb.toString()
    }

    private fun clampX(x: Float): Float {
        val w = if (lastW > 0) lastW else s.resources.displayMetrics.widthPixels
        return x.coerceIn(0f, (w - 1).toFloat())
    }

    private fun clampY(y: Float): Float {
        val h = if (lastH > 0) lastH else s.resources.displayMetrics.heightPixels
        return y.coerceIn(0f, (h - 1).toFloat())
    }

    private fun gesture(path: Path, dur: Long): Boolean {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, dur))
            .build()
        val latch = CountDownLatch(1)
        var ok = false
        val cb = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }
        s.main.post {
            if (!s.dispatchGesture(g, cb, null)) latch.countDown()
        }
        latch.await(dur + 2500, TimeUnit.MILLISECONDS)
        return ok
    }

    fun tap(x: Float, y: Float, dur: Long = 60L): Boolean {
        val p = Path()
        p.moveTo(clampX(x), clampY(y))
        return gesture(p, dur)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, dur: Long = 350L): Boolean {
        val p = Path()
        p.moveTo(clampX(x1), clampY(y1))
        p.lineTo(clampX(x2), clampY(y2))
        return gesture(p, dur.coerceIn(80L, 3000L))
    }

    /** Geser layar: dir = down (isi naik, lihat bagian bawah) / up / left / right. */
    fun scroll(dir: String): Boolean {
        val w = (if (lastW > 0) lastW else s.resources.displayMetrics.widthPixels).toFloat()
        val h = (if (lastH > 0) lastH else s.resources.displayMetrics.heightPixels).toFloat()
        return when (dir) {
            "up" -> swipe(w / 2, h * 0.30f, w / 2, h * 0.70f, 400L)
            "left" -> swipe(w * 0.75f, h / 2, w * 0.25f, h / 2, 400L)
            "right" -> swipe(w * 0.25f, h / 2, w * 0.75f, h / 2, 400L)
            else -> swipe(w / 2, h * 0.70f, w / 2, h * 0.30f, 400L)
        }
    }

    private fun nodeOrNull(id: Int): AccessibilityNodeInfo? {
        val n = nodes.getOrNull(id) ?: return null
        return if (n.refresh()) n else null
    }

    /** Klik elemen bernomor lewat aksi aksesibilitas (akurat, tidak bergantung koordinat). */
    fun clickNode(id: Int): Boolean {
        val n = nodeOrNull(id) ?: return false
        var cur: AccessibilityNodeInfo? = n
        var hops = 0
        while (cur != null && hops < 6) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                break
            }
            cur = cur.parent
            hops++
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        return tap(r.centerX().toFloat(), r.centerY().toFloat())
    }

    fun longClickNode(id: Int): Boolean {
        val n = nodeOrNull(id) ?: return false
        if (n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        val r = Rect()
        n.getBoundsInScreen(r)
        return tap(r.centerX().toFloat(), r.centerY().toFloat(), 800L)
    }

    private fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) {
            val f = findEditable(n.getChild(i))
            if (f != null) return f
        }
        return null
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val root = activeRoot() ?: return null
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (f != null && f.isEditable) return f
        return findEditable(root)
    }

    /** Ketik ke elemen bernomor (id >= 0) atau ke kolom teks yang sedang fokus. */
    /** Teks, deskripsi, petunjuk, dan id elemen #id (untuk memeriksa aksi sensitif). */
    fun labelOf(id: Int): String {
        val n = nodes.getOrNull(id) ?: return ""
        return labelOfNode(n)
    }

    private fun labelOfNode(n: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        n.text?.let { sb.append(it).append(' ') }
        n.contentDescription?.let { sb.append(it).append(' ') }
        n.hintText?.let { sb.append(it).append(' ') }
        n.viewIdResourceName?.let { sb.append(it) }
        return sb.toString().trim()
    }

    /** Kolom tujuan ketikan adalah kolom rahasia (kata sandi, PIN, OTP, kartu)? */
    fun isSecretTarget(id: Int): Boolean {
        val n = (if (id >= 0) nodes.getOrNull(id) else null) ?: focusedEditable() ?: return false
        return n.isPassword || Confirm.isSecretLabel(labelOfNode(n))
    }

    fun typeText(text: String, id: Int = -1): Boolean {
        val node = (if (id >= 0) nodeOrNull(id) else null) ?: focusedEditable() ?: return false
        if (node.isPassword) return false
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        // Cadangan: tempel lewat clipboard
        val cm = s.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        s.onMain { cm.setPrimaryClip(ClipData.newPlainText("t", text)) }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun pressEnter(): Boolean {
        val node = focusedEditable() ?: return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun global(action: Int): Boolean = s.performGlobalAction(action)

    fun openApp(pkg: String): Boolean {
        val i = s.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            s.startActivity(i)
            true
        } catch (_: Exception) {
            false
        }
    }
}
