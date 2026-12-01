package com.idzam.layarai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Suasana hati Vulpi. */
enum class Mood { IDLE, LISTENING, THINKING, SPEAKING, HAPPY, CONFUSED, SLEEPY }

/**
 * Maskot Vulpi: rubah mungil yang digambar dengan Canvas (vektor, ringan, tanpa berkas gambar).
 * Semua koordinat memakai kotak 0..100 lalu diskalakan ke ukuran view.
 * Dasarnya (base) diatur lewat setBase(); ekspresi sementara lewat flash().
 * Mode interaktif (Home): mata mengikuti jari, loncat dan hati saat dicolek, bayangan di tanah.
 */
class VulpiView(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val r = RectF()

    private val tail = Path()
    private val earL = Path()
    private val earLIn = Path()
    private val earR = Path()
    private val earRIn = Path()
    private val head = Path()
    private val face = Path()
    private val tmp = Path()

    private var base = Mood.IDLE
    private var flashMood = Mood.IDLE
    private var flashUntil = 0L
    private var lastActive = SystemClock.uptimeMillis()
    private val t0 = SystemClock.uptimeMillis()
    private var running = false

    /** Mode Home: mengikuti sentuhan dan bisa dicolek. */
    var interactive: Boolean = false
        set(v) {
            field = v
            isClickable = v
        }

    /** Gambar bayangan lembut di tanah (untuk Home). */
    var showGround: Boolean = false

    private var targetLX = 0f
    private var targetLY = 0f
    private var touching = false
    private var curLX = 0f
    private var curLY = 0f
    private var jumpStart = 0L
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false

    // level suara asli (0..1) dari Piper; negatif = pakai simulasi
    private var talk = -1f
    private var talkSm = 0f

    private class Heart(val t0: Long, val dx: Float)

    private val hearts = ArrayList<Heart>()

    companion object {
        val INK = Glass.c(0xFF3D2C23)
        val BLUSH = Glass.c(0xFFF6A895)
        val MOUTH = Glass.c(0xFF7A2E2E)
        val TONGUE = Glass.c(0xFFE87F7F)
        val WHITE = Glass.c(0xFFFFFFFF)
        val CREAM_BASE = Glass.c(0xFFFFF1DC)
        val HEART = Glass.c(0xFFF07A8C)
        val SHADOW = Glass.c(0xFF3D2C23)
        val HAT_BLUE = Glass.c(0xFF7FB3E6)
        val HAT_BLUE_DARK = Glass.c(0xFF5C93CC)
        val GOLD = Glass.c(0xFFE7B84B)
        val GOLD_DARK = Glass.c(0xFFC98F2B)
        val GOLD_LIGHT = Glass.c(0xFFF5D27A)
        val RUBY = Glass.c(0xFFD9534F)
        val SAPPHIRE = Glass.c(0xFF4F8FD9)
        val BOW_PINK = Glass.c(0xFFF28FA3)
        val BOW_KNOT = Glass.c(0xFFE8708A)
        val FRAME = Glass.c(0xFF4A3A30)
        val SHADES = Glass.c(0xFF2B2320)
        val SCARF = Glass.c(0xFFC4584A)
        val SCARF_LINE = Glass.c(0xFFF1C6B8)
        val NAVY = Glass.c(0xFF2F4A6D)
        val NAVY_LIGHT = Glass.c(0xFF3F618C)
        val SAGE = Glass.c(0xFF6FA287)
        val BELL_DARK = Glass.c(0xFF8A5A12)
        const val IDLE_SLEEP_MS = 90_000L
    }

    init {
        tail.moveTo(60f, 92f)
        tail.cubicTo(90f, 102f, 108f, 80f, 95f, 38f)
        tail.cubicTo(80f, 52f, 72f, 68f, 60f, 74f)
        tail.close()

        earL.moveTo(24f, 40f)
        earL.quadTo(18f, 20f, 22f, 6f)
        earL.quadTo(40f, 12f, 47f, 27f)
        earL.close()
        earLIn.moveTo(29f, 32f)
        earLIn.quadTo(25f, 20f, 27f, 13f)
        earLIn.quadTo(37f, 17f, 41f, 26f)
        earLIn.close()
        val mir = Matrix()
        mir.setScale(-1f, 1f, 50f, 0f)
        earL.transform(mir, earR)
        earLIn.transform(mir, earRIn)

        head.moveTo(50f, 22f)
        head.cubicTo(70f, 22f, 84f, 34f, 84f, 48f)
        head.cubicTo(84f, 55f, 82f, 59f, 87f, 63f)
        head.cubicTo(77f, 67f, 64f, 70f, 50f, 70f)
        head.cubicTo(36f, 70f, 23f, 67f, 13f, 63f)
        head.cubicTo(18f, 59f, 16f, 55f, 16f, 48f)
        head.cubicTo(16f, 34f, 30f, 22f, 50f, 22f)
        head.close()

        face.moveTo(50f, 50f)
        face.cubicTo(60f, 50f, 70f, 54f, 80f, 63f)
        face.cubicTo(70f, 69f, 60f, 70f, 50f, 70f)
        face.cubicTo(40f, 70f, 30f, 69f, 20f, 63f)
        face.cubicTo(30f, 54f, 40f, 50f, 50f, 50f)
        face.close()
    }

    /** Suasana dasar yang bertahan (mis. berpikir selama AI bekerja). */
    fun setBase(m: Mood) {
        base = m
        lastActive = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Ekspresi sementara; setelah [ms] kembali ke suasana dasar. */
    fun flash(m: Mood, ms: Long) {
        flashMood = m
        flashUntil = SystemClock.uptimeMillis() + ms
        lastActive = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Level suara asli untuk menggerakkan mulut. Nilai negatif mengembalikan ke gerakan simulasi. */
    fun setTalk(v: Float) {
        talk = v
        invalidate()
    }

    /** Akhiri ekspresi sementara sekarang juga (mis. suara selesai). */
    fun endFlash() {
        flashUntil = 0L
        invalidate()
    }

    /** Tandai ada aktivitas (supaya tidak keburu mengantuk). */
    fun poke() {
        lastActive = SystemClock.uptimeMillis()
    }

    private fun current(now: Long): Mood {
        var m = if (now < flashUntil) flashMood else base
        if (m == Mood.IDLE && now - lastActive > IDLE_SLEEP_MS) m = Mood.SLEEPY
        return m
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        invalidate()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE && isAttachedToWindow
        if (running) invalidate()
    }

    // ---------- sentuhan (hanya mode interaktif) ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                downAt = SystemClock.uptimeMillis()
                moved = false
                touching = true
                parent?.requestDisallowInterceptTouchEvent(true)
                aim(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > 18f || abs(e.y - downY) > 18f) moved = true
                aim(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val now = SystemClock.uptimeMillis()
                touching = false
                parent?.requestDisallowInterceptTouchEvent(false)
                targetLX = 0f
                targetLY = 0f
                if (!moved && now - downAt < 400L) cuddle()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                touching = false
                parent?.requestDisallowInterceptTouchEvent(false)
                targetLX = 0f
                targetLY = 0f
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun aim(x: Float, y: Float) {
        val w = max(1f, width.toFloat())
        val h = max(1f, height.toFloat())
        targetLX = ((x - w / 2f) / (w / 2f)).coerceIn(-1f, 1f)
        targetLY = ((y - h / 2f) / (h / 2f)).coerceIn(-1f, 1f)
        lastActive = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun cuddle() {
        val now = SystemClock.uptimeMillis()
        jumpStart = now
        hearts.add(Heart(now, -7f))
        hearts.add(Heart(now + 130L, 3f))
        hearts.add(Heart(now + 260L, 12f))
        flash(Mood.HAPPY, 1900L)
    }

    // ---------- gambar ----------

    private fun oval(cx: Float, cy: Float, rx: Float, ry: Float): RectF {
        r.set(cx - rx, cy - ry, cx + rx, cy + ry)
        return r
    }

    private fun drawHeart(canvas: Canvas, cx: Float, cy: Float, s: Float, alpha: Int) {
        tmp.reset()
        tmp.moveTo(cx, cy + s * 0.9f)
        tmp.cubicTo(cx - s * 1.6f, cy - s * 0.2f, cx - s * 0.6f, cy - s * 1.4f, cx, cy - s * 0.4f)
        tmp.cubicTo(cx + s * 0.6f, cy - s * 1.4f, cx + s * 1.6f, cy - s * 0.2f, cx, cy + s * 0.9f)
        tmp.close()
        fill.color = HEART
        fill.alpha = alpha.coerceIn(0, 255)
        canvas.drawPath(tmp, fill)
        fill.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = (now - t0) / 1000f
        val m = current(now)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 100f
        val pal = Outfit.palette(Outfit.fur)

        // ---- perilaku iseng saat diam (siklus 24 detik) ----
        val cyc = t % 24f
        var idleLX = 0f
        var yawn = 0f
        var spin = 0f
        var shake = 0f
        if (m == Mood.IDLE && !touching) {
            if (cyc in 3f..6.5f) {
                val p = (cyc - 3f) / 3.5f
                idleLX = sin(p * 2f * PI.toFloat())
            }
            if (cyc in 9f..10.6f) yawn = sin(((cyc - 9f) / 1.6f) * PI.toFloat())
            if (cyc in 14f..15.4f) spin = 1f
            if (cyc in 18f..19.4f) shake = 1f
        }
        // arah pandang: sentuhan > perilaku iseng
        val tx = if (touching) targetLX else idleLX
        val ty = if (touching) targetLY else 0f
        curLX += (tx - curLX) * 0.18f
        curLY += (ty - curLY) * 0.18f

        // ---- parameter animasi ----
        val breath = 1f + 0.012f * sin(t * 2f)
        val tailAmp = when {
            spin > 0f -> 38f
            else -> when (m) {
                Mood.IDLE -> 7f
                Mood.LISTENING -> 4f
                Mood.THINKING -> 3f
                Mood.SPEAKING -> 14f
                Mood.HAPPY -> 22f
                Mood.CONFUSED -> 2f
                Mood.SLEEPY -> 2f
            }
        }
        val tailSpeed = if (spin > 0f) 11f else if (m == Mood.SPEAKING || m == Mood.HAPPY) 7f else 2.2f
        val tailRot = tailAmp * sin(t * tailSpeed)
        var headRot = when (m) {
            Mood.LISTENING -> 7f
            Mood.THINKING -> -6f
            Mood.CONFUSED -> 9f
            else -> 0f
        }
        headRot += curLX * 4f - 3f * yawn + 5f * shake * sin(t * 16f)
        val headDy = (if (m == Mood.SLEEPY) 3f else 0f) + 0.6f * sin(t * 2f) - 1.2f * yawn
        var earLRot = 0f
        var earRRot = 0f
        when (m) {
            Mood.LISTENING -> { earLRot = -6f; earRRot = 6f }
            Mood.CONFUSED -> { earLRot = 18f; earRRot = -4f }
            Mood.SLEEPY -> { earLRot = 14f; earRRot = -14f }
            Mood.IDLE -> earLRot = -5f * max(0f, sin(t * 0.9f)).pow(8)
            else -> {}
        }
        val blink = (m == Mood.IDLE || m == Mood.LISTENING) && sin(t * 1.3f) > 0.992f
        if (talk >= 0f) talkSm += (talk - talkSm) * 0.55f else talkSm = 0f
        val speakMouth = if (m == Mood.SPEAKING) {
            if (talk >= 0f) talkSm.coerceIn(0f, 1f) else (0.25f + 0.75f * abs(sin(t * 11f))) * (0.55f + 0.45f * abs(sin(t * 3.1f)))
        } else {
            0f
        }
        val mouth = max(speakMouth, yawn * 0.95f)
        val eyeMood = if (yawn > 0.25f) Mood.SLEEPY else m

        // loncat saat dicolek
        var jumpY = 0f
        var jumpK = 0f
        if (jumpStart != 0L) {
            val jp = (now - jumpStart) / 650f
            if (jp in 0f..1f) {
                jumpK = sin(jp * PI.toFloat())
                jumpY = -16f * jumpK
            } else {
                jumpStart = 0L
            }
        }

        canvas.save()
        canvas.translate((w - 100f * s) / 2f, (h - 100f * s) / 2f)
        canvas.scale(s, s)
        // seluruh rubah diperkecil sedikit supaya ekor yang bergoyang tetap muat
        canvas.translate(50f, 50f)
        canvas.scale(0.78f, 0.78f)
        canvas.translate(-46f, -58f)

        // ---- bayangan di tanah ----
        if (showGround) {
            fill.color = SHADOW
            fill.alpha = (34f * (1f - 0.35f * jumpK)).toInt()
            canvas.drawOval(oval(48f, 98f, 28f * (1f - 0.18f * jumpK), 4.6f * (1f - 0.18f * jumpK)), fill)
            fill.alpha = 255
        }

        canvas.save()
        canvas.translate(0f, jumpY)

        // ---- ekor ----
        canvas.save()
        canvas.rotate(tailRot, 62f, 84f)
        fill.color = pal.fur
        canvas.drawPath(tail, fill)
        canvas.save()
        canvas.clipPath(tail)
        canvas.rotate(-55f, 96f, 42f)
        fill.color = pal.cream
        canvas.drawOval(oval(96f, 42f, 14f, 11f), fill)
        canvas.restore()
        canvas.restore()

        // ---- badan ----
        canvas.save()
        canvas.scale(1f, breath, 50f, 99f)
        fill.color = pal.fur
        canvas.drawOval(oval(50f, 80f, 21f, 19f), fill)
        fill.color = pal.cream
        canvas.drawOval(oval(50f, 84f, 11.5f, 13f), fill)
        canvas.restore()
        fill.color = pal.cream
        canvas.drawOval(oval(41f, 95f, 6f, 3.6f), fill)
        canvas.drawOval(oval(59f, 95f, 6f, 3.6f), fill)

        // ---- aksesoris leher (di belakang kepala) ----
        drawNeck(canvas, Outfit.neck)

        // ---- kepala (satu grup yang bisa miring) ----
        canvas.save()
        canvas.translate(0f, headDy)
        canvas.rotate(headRot, 50f, 68f)

        canvas.save()
        canvas.rotate(earLRot, 36f, 36f)
        fill.color = pal.fur
        canvas.drawPath(earL, fill)
        fill.color = pal.earIn
        canvas.drawPath(earLIn, fill)
        canvas.restore()
        canvas.save()
        canvas.rotate(earRRot, 64f, 36f)
        fill.color = pal.fur
        canvas.drawPath(earR, fill)
        fill.color = pal.earIn
        canvas.drawPath(earRIn, fill)
        canvas.restore()

        fill.color = pal.fur
        canvas.drawPath(head, fill)
        fill.color = pal.cream
        canvas.drawPath(face, fill)

        fill.color = BLUSH
        fill.alpha = 190
        canvas.drawOval(oval(29f, 56f, 4.2f, 2.6f), fill)
        canvas.drawOval(oval(71f, 56f, 4.2f, 2.6f), fill)
        fill.alpha = 255

        // mata
        for (cx in floatArrayOf(37.5f, 62.5f)) drawEye(canvas, cx, 47f, eyeMood, blink)
        if (m == Mood.CONFUSED) {
            line.color = INK
            line.strokeWidth = 1.5f
            canvas.drawLine(32f, 38f, 43f, 40f, line)
            canvas.drawLine(68f, 36f, 57f, 40f, line)
        }

        // hidung dan mulut
        fill.color = INK
        canvas.drawOval(oval(50f, 55.5f, 2.7f, 2.1f), fill)
        if (mouth > 0.05f) {
            fill.color = MOUTH
            canvas.drawOval(oval(50f, 61.5f, 3.2f + 1.2f * mouth, 1.2f + 3.6f * mouth), fill)
            fill.color = TONGUE
            canvas.drawOval(oval(50f, 63f + 1.2f * mouth, 2.2f + 0.6f * mouth, 0.9f + 1.2f * mouth), fill)
        } else {
            line.color = INK
            line.strokeWidth = 1.3f
            canvas.drawLine(50f, 57.6f, 50f, 59.4f, line)
            tmp.reset()
            tmp.moveTo(44.5f, 59.8f)
            tmp.quadTo(47.3f, 62.6f, 50f, 59.4f)
            tmp.quadTo(52.7f, 62.6f, 55.5f, 59.8f)
            canvas.drawPath(tmp, line)
        }

        // aksesoris kepala dan wajah
        drawHeadItem(canvas, Outfit.head)
        drawFaceItem(canvas, Outfit.face)
        canvas.restore() // kepala

        // ---- tanda kecil (z, titik, tanda tanya) ----
        drawExtras(canvas, m, t)
        canvas.restore() // loncat

        // ---- hati melayang ----
        if (hearts.isNotEmpty()) {
            hearts.removeAll { now - it.t0 > 1400L }
            for (hh in hearts) {
                val age = (now - hh.t0) / 1300f
                if (age < 0f || age > 1f) continue
                drawHeart(canvas, 50f + hh.dx, 22f - 36f * age, 3.2f + 1.4f * age, ((1f - age) * 255f).toInt())
            }
        }
        canvas.restore()

        if (running) {
            val calm = (m == Mood.IDLE || m == Mood.SLEEPY) && jumpStart == 0L && hearts.isEmpty() && !touching
            if (calm && !(showGround || interactive)) postInvalidateDelayed(40) else postInvalidateOnAnimation()
        }
    }

    private fun drawEye(canvas: Canvas, cx: Float, cy: Float, m: Mood, blink: Boolean) {
        if (m == Mood.HAPPY) {
            line.color = INK
            line.strokeWidth = 2.2f
            tmp.reset()
            tmp.moveTo(cx - 4.5f, cy + 1.5f)
            tmp.quadTo(cx, cy - 5.5f, cx + 4.5f, cy + 1.5f)
            canvas.drawPath(tmp, line)
            return
        }
        if (m == Mood.SLEEPY) {
            line.color = INK
            line.strokeWidth = 2.2f
            tmp.reset()
            tmp.moveTo(cx - 4.5f, cy)
            tmp.quadTo(cx, cy + 4.5f, cx + 4.5f, cy)
            canvas.drawPath(tmp, line)
            return
        }
        val dy = (if (m == Mood.THINKING) -1.6f else 0f) + curLY * 1.3f
        val dx = (if (m == Mood.THINKING) 1.2f else 0f) + curLX * 1.7f
        val ry = if (blink) 5.4f * 0.12f else 5.4f
        fill.color = INK
        canvas.drawOval(oval(cx + dx, cy + dy, 3.9f, ry), fill)
        if (!blink) {
            fill.color = WHITE
            canvas.drawCircle(cx + dx + 1.3f, cy + dy - 1.9f, 1.5f, fill)
        }
    }

    private fun drawExtras(canvas: Canvas, m: Mood, t: Float) {
        when (m) {
            Mood.SLEEPY -> {
                for (i in 0..1) {
                    val ph = (t * 0.5f + i * 0.5f) % 1f
                    txt.color = INK
                    txt.alpha = ((1f - ph) * 200f).toInt().coerceIn(0, 255)
                    txt.textSize = 9f + i * 4f
                    canvas.drawText("z", 88f + ph * 6f, 30f - ph * 16f, txt)
                }
            }
            Mood.THINKING -> {
                for (i in 0..2) {
                    val a = (0.35f + 0.65f * max(0f, sin(t * 4f - i * 0.9f))) * 255f
                    fill.color = Glass.ACCENT_DEEP
                    fill.alpha = a.toInt().coerceIn(0, 255)
                    canvas.drawCircle(88f + i * 5.5f, 14f, 1.9f, fill)
                }
                fill.alpha = 255
            }
            Mood.CONFUSED -> {
                txt.color = Glass.ACCENT_DEEP
                txt.alpha = 255
                txt.textSize = 15f
                canvas.drawText("?", 88f, 24f + 1.2f * sin(t * 5f), txt)
            }
            else -> {}
        }
    }

    // ---------- aksesoris ----------

    private fun drawNeck(canvas: Canvas, id: String) {
        when (id) {
            "scarf" -> {
                tmp.reset()
                tmp.moveTo(27f, 66f)
                tmp.quadTo(50f, 82f, 73f, 66f)
                tmp.lineTo(75f, 73f)
                tmp.quadTo(50f, 90f, 25f, 73f)
                tmp.close()
                fill.color = SCARF
                canvas.drawPath(tmp, fill)
                line.color = SCARF_LINE
                line.strokeWidth = 1.4f
                for (x in floatArrayOf(36f, 46f, 56f, 64f)) {
                    val a = (x - 27f) / 46f
                    val top = 66f + 32f * a * (1f - a)
                    val b = (x - 25f) / 50f
                    val bot = 73f + 34f * b * (1f - b)
                    canvas.drawLine(x, top + 1.2f, x, bot - 1.2f, line)
                }
                tmp.reset()
                tmp.moveTo(60f, 78f)
                tmp.lineTo(70f, 76f)
                tmp.lineTo(72f, 92f)
                tmp.lineTo(62f, 94f)
                tmp.close()
                fill.color = SCARF
                canvas.drawPath(tmp, fill)
                canvas.drawLine(61f, 86f, 71f, 84f, line)
            }
            "bowtie" -> {
                fill.color = NAVY
                tmp.reset()
                tmp.moveTo(50f, 74f)
                tmp.lineTo(37f, 67f)
                tmp.lineTo(37f, 81f)
                tmp.close()
                canvas.drawPath(tmp, fill)
                tmp.reset()
                tmp.moveTo(50f, 74f)
                tmp.lineTo(63f, 67f)
                tmp.lineTo(63f, 81f)
                tmp.close()
                canvas.drawPath(tmp, fill)
                fill.color = NAVY_LIGHT
                canvas.drawOval(oval(50f, 74f, 3.4f, 4.2f), fill)
            }
            "bell" -> {
                tmp.reset()
                tmp.moveTo(30f, 70f)
                tmp.quadTo(50f, 80f, 70f, 70f)
                tmp.lineTo(70f, 73.5f)
                tmp.quadTo(50f, 83.5f, 30f, 73.5f)
                tmp.close()
                fill.color = SAGE
                canvas.drawPath(tmp, fill)
                fill.color = GOLD
                canvas.drawCircle(50f, 80.5f, 4f, fill)
                line.color = BELL_DARK
                line.strokeWidth = 0.9f
                canvas.drawLine(47.2f, 80.2f, 52.8f, 80.2f, line)
                fill.color = BELL_DARK
                canvas.drawCircle(50f, 83f, 0.9f, fill)
            }
            else -> {}
        }
    }

    private fun drawHeadItem(canvas: Canvas, id: String) {
        when (id) {
            "partyhat" -> {
                canvas.save()
                canvas.rotate(-8f, 50f, 26f)
                tmp.reset()
                tmp.moveTo(39f, 27f)
                tmp.lineTo(61f, 27f)
                tmp.lineTo(50f, 2f)
                tmp.close()
                fill.color = HAT_BLUE
                canvas.drawPath(tmp, fill)
                fill.color = WHITE
                canvas.drawCircle(47f, 21f, 1.3f, fill)
                canvas.drawCircle(53f, 16.5f, 1.3f, fill)
                canvas.drawCircle(49.5f, 11f, 1.2f, fill)
                fill.color = HAT_BLUE_DARK
                canvas.drawOval(oval(50f, 26.8f, 12.5f, 2.6f), fill)
                fill.color = CREAM_BASE
                canvas.drawCircle(50f, 2.5f, 3.2f, fill)
                canvas.restore()
            }
            "crown" -> {
                tmp.reset()
                tmp.moveTo(37f, 27f)
                tmp.lineTo(37f, 15f)
                tmp.lineTo(43.5f, 21f)
                tmp.lineTo(50f, 11f)
                tmp.lineTo(56.5f, 21f)
                tmp.lineTo(63f, 15f)
                tmp.lineTo(63f, 27f)
                tmp.close()
                fill.color = GOLD
                canvas.drawPath(tmp, fill)
                line.color = GOLD_DARK
                line.strokeWidth = 1f
                canvas.drawPath(tmp, line)
                fill.color = RUBY
                canvas.drawCircle(50f, 22.5f, 1.8f, fill)
                fill.color = SAPPHIRE
                canvas.drawCircle(42f, 24f, 1.3f, fill)
                canvas.drawCircle(58f, 24f, 1.3f, fill)
                fill.color = GOLD_LIGHT
                canvas.drawCircle(37f, 14.2f, 1.5f, fill)
                canvas.drawCircle(50f, 10.2f, 1.5f, fill)
                canvas.drawCircle(63f, 14.2f, 1.5f, fill)
            }
            "bow" -> {
                fill.color = BOW_PINK
                tmp.reset()
                tmp.moveTo(31f, 28f)
                tmp.lineTo(21f, 22f)
                tmp.lineTo(21f, 34f)
                tmp.close()
                canvas.drawPath(tmp, fill)
                tmp.reset()
                tmp.moveTo(31f, 28f)
                tmp.lineTo(41f, 22f)
                tmp.lineTo(41f, 34f)
                tmp.close()
                canvas.drawPath(tmp, fill)
                fill.color = BOW_KNOT
                canvas.drawCircle(31f, 28f, 2.9f, fill)
            }
            else -> {}
        }
    }

    private fun drawFaceItem(canvas: Canvas, id: String) {
        when (id) {
            "glasses" -> {
                for (cx in floatArrayOf(37.5f, 62.5f)) {
                    fill.color = WHITE
                    fill.alpha = 50
                    canvas.drawCircle(cx, 47f, 7f, fill)
                    fill.alpha = 255
                    line.color = FRAME
                    line.strokeWidth = 1.7f
                    canvas.drawCircle(cx, 47f, 7f, line)
                }
                line.color = FRAME
                line.strokeWidth = 1.5f
                tmp.reset()
                tmp.moveTo(44.5f, 46.5f)
                tmp.quadTo(50f, 43.5f, 55.5f, 46.5f)
                canvas.drawPath(tmp, line)
                canvas.drawLine(30.5f, 46f, 24.5f, 44.5f, line)
                canvas.drawLine(69.5f, 46f, 75.5f, 44.5f, line)
            }
            "shades" -> {
                for (cx in floatArrayOf(37.5f, 62.5f)) {
                    tmp.reset()
                    tmp.moveTo(cx - 7.5f, 43f)
                    tmp.lineTo(cx + 7.5f, 43f)
                    tmp.quadTo(cx + 8.5f, 51f, cx + 3f, 53f)
                    tmp.lineTo(cx - 3f, 53f)
                    tmp.quadTo(cx - 8.5f, 51f, cx - 7.5f, 43f)
                    tmp.close()
                    fill.color = SHADES
                    fill.alpha = 240
                    canvas.drawPath(tmp, fill)
                    fill.alpha = 255
                    line.color = WHITE
                    line.strokeWidth = 1.1f
                    canvas.drawLine(cx - 4.5f, 45f, cx - 1.5f, 45f, line)
                }
                line.color = SHADES
                line.strokeWidth = 1.6f
                canvas.drawLine(45f, 44.5f, 55f, 44.5f, line)
                canvas.drawLine(30f, 44f, 24.5f, 43f, line)
                canvas.drawLine(70f, 44f, 75.5f, 43f, line)
            }
            else -> {}
        }
    }
}

/** Animasi batang suara di samping Vulpi saat berbicara. Gerakannya simulasi (teks-ke-suara sistem tidak memberi level audio). */
class WaveView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Glass.ACCENT }
    private val r = RectF()
    private val t0 = SystemClock.uptimeMillis()
    private var level = 0f

    var active: Boolean = false
        set(v) {
            field = v
            invalidate()
        }

    private var ext = -1f

    /** Level suara asli (0..1). Nilai negatif = gerakan simulasi. */
    fun setExternal(v: Float) {
        ext = v
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val n = 7
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        level += ((if (active) 1f else 0f) - level) * 0.18f
        val bar = w / (n * 2f - 1f)
        p.alpha = (90 + 165 * level).toInt().coerceIn(0, 255)
        for (i in 0 until n) {
            val ph = i * 0.9f
            val amp = if (ext >= 0f) {
                ext.coerceIn(0f, 1f) * (0.6f + 0.4f * abs(sin(t * 9f + ph)))
            } else {
                abs(sin(t * 9f + ph)) * (0.55f + 0.45f * abs(sin(t * 3.1f + ph * 1.7f)))
            }
            val bh = bar + (h - bar) * level * amp
            val x = i * bar * 2f
            r.set(x, (h - bh) / 2f, x + bar, (h + bh) / 2f)
            canvas.drawRoundRect(r, bar / 2f, bar / 2f, p)
        }
        if (active || level > 0.01f) postInvalidateOnAnimation()
    }
}
