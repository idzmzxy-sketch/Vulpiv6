package com.idzam.layarai

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Sistem desain Vulpi: tema terang hangat, permukaan datar dengan border tipis, sudut membulat.
 */
object Glass {
    // Warna: tema terang hangat Vulpi (krem + apricot lembut)
    val BG = c(0xFFFFF8F0)
    val SURFACE = c(0xFFFFFDF9)
    val SURFACE2 = c(0xFFFCEFE0)
    val BORDER = c(0xFFEBDDCB)
    val BORDER_STRONG = c(0xFFD9C5AE)
    val TEXT = c(0xFF3D2C23)
    val TEXT2 = c(0xFF6E5B4E)
    val MUTED = c(0xFF9A8778)
    val ACCENT = c(0xFFF4A261)
    val ACCENT_DEEP = c(0xFFC96A25)
    val ACCENT_SOFT = c(0x33F4A261)
    val ON_ACCENT = c(0xFF3D2C23)
    val OK = c(0xFF6FA287)
    val WARN = c(0xFFE0A63E)
    val DANGER = c(0xFFC4584A)

    /** Konversi literal ARGB (Long) ke Int. */
    fun c(argb: Long): Int = argb.toInt()

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    /** Permukaan datar dengan border tipis. */
    fun surface(ctx: Context, radius: Int = 12, fill: Int = SURFACE, stroke: Int = BORDER): Drawable {
        val g = GradientDrawable()
        g.setColor(fill)
        g.cornerRadius = dpf(ctx, radius.toFloat())
        g.setStroke(dp(ctx, 1), stroke)
        return g
    }

    fun card(ctx: Context, radius: Int = 12): Drawable = surface(ctx, radius)

    /** Panel krem hangat (hampir solid) untuk yang melayang di atas aplikasi lain. */
    fun darkCard(ctx: Context, radius: Int = 18): Drawable {
        val g = GradientDrawable()
        g.setColor(c(0xF5FFF8F0))
        g.cornerRadius = dpf(ctx, radius.toFloat())
        g.setStroke(dp(ctx, 1), BORDER_STRONG)
        return g
    }

    fun accent(ctx: Context, radius: Int = 10): Drawable {
        val g = GradientDrawable()
        g.setColor(ACCENT)
        g.cornerRadius = dpf(ctx, radius.toFloat())
        return g
    }

    /** Pilihan terpilih: isi aksen lembut + border aksen. Tidak terpilih: permukaan biasa. */
    fun tile(ctx: Context, selected: Boolean, radius: Int = 10): Drawable {
        if (!selected) return surface(ctx, radius)
        return surface(ctx, radius, ACCENT_SOFT, ACCENT)
    }

    fun circle(color: Int, strokeColor: Int, strokePx: Int): Drawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(color)
        g.setStroke(strokePx, strokeColor)
        return g
    }

    fun icon(ctx: Context, res: Int, sizeDp: Int, tint: Int = TEXT2): ImageView {
        val v = ImageView(ctx)
        v.setImageResource(res)
        v.setColorFilter(tint)
        v.scaleType = ImageView.ScaleType.FIT_CENTER
        val s = dp(ctx, sizeDp)
        v.layoutParams = LinearLayout.LayoutParams(s, s)
        return v
    }

    /** Umpan balik tekan: sedikit memudar. Tidak menelan klik. */
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().alpha(0.65f).setDuration(70).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().alpha(1f).setDuration(140).start()
            }
            false
        }
    }

    /** Kolom isian dengan border yang berubah saat fokus. */
    fun styleField(ctx: Context, e: EditText) {
        e.setTextColor(TEXT)
        e.setHintTextColor(MUTED)
        e.textSize = 14f
        e.setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11))
        e.background = surface(ctx, 10, SURFACE, BORDER)
        e.setOnFocusChangeListener { v, focused ->
            v.background = surface(ctx, 10, SURFACE, if (focused) ACCENT else BORDER)
        }
    }

    /** Muncul halus: memudar masuk sambil naik sedikit, berurutan tipis. */
    fun enter(ctx: Context, views: List<View>) {
        val dy = dpf(ctx, 6f)
        for ((i, v) in views.withIndex()) {
            v.alpha = 0f
            v.translationY = dy
            v.animate().alpha(1f).translationY(0f).setStartDelay(28L * i).setDuration(220)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }

    fun white(): Int = Color.WHITE
}
