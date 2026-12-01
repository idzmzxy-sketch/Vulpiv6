package com.idzam.layarai

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Bar menu bawah yang mengambang: lima menu, yang aktif disorot dengan pil apricot. */
class NavBar(ctx: Context) : LinearLayout(ctx) {
    class Def(val key: String, val icon: Int, val label: String)

    private class Cell(val key: String, val box: LinearLayout, val icon: ImageView, val label: TextView)

    private val cells = ArrayList<Cell>()

    /** Dipanggil saat sebuah menu diketuk (kosong = hanya pratinjau). */
    var onSelect: ((String) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val bg = GradientDrawable()
        bg.setColor(Glass.c(0xFAFFFDF9))
        bg.cornerRadius = Glass.dp(ctx, 32).toFloat()
        bg.setStroke(Glass.dp(ctx, 1), Glass.BORDER)
        background = bg
        elevation = Glass.dp(ctx, 8).toFloat()
        setPadding(Glass.dp(ctx, 8), Glass.dp(ctx, 6), Glass.dp(ctx, 8), Glass.dp(ctx, 6))
    }

    fun setItems(items: List<Def>, selected: String?) {
        removeAllViews()
        cells.clear()
        for (d in items) {
            val box = LinearLayout(context)
            box.orientation = VERTICAL
            box.gravity = Gravity.CENTER
            val icon = Glass.icon(context, d.icon, 22, Glass.TEXT2)
            box.addView(icon, LayoutParams(Glass.dp(context, 22), Glass.dp(context, 22)))
            val label = TextView(context)
            label.text = d.label
            label.textSize = 10f
            label.gravity = Gravity.CENTER
            label.maxLines = 1
            label.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            lp.topMargin = Glass.dp(context, 2)
            box.addView(label, lp)
            box.setOnClickListener { onSelect?.invoke(d.key) }
            Glass.pressable(box)
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            cells.add(Cell(d.key, box, icon, label))
        }
        mark(selected)
    }

    fun mark(selected: String?) {
        for (c in cells) {
            val sel = c.key == selected
            val g = GradientDrawable()
            g.setColor(if (sel) Glass.ACCENT_SOFT else 0)
            g.cornerRadius = Glass.dp(context, 24).toFloat()
            c.box.background = g
            c.icon.setColorFilter(if (sel) Glass.ACCENT_DEEP else Glass.TEXT2)
            c.label.setTextColor(if (sel) Glass.TEXT else Glass.MUTED)
            c.icon.animate().scaleX(if (sel) 1.14f else 1f).scaleY(if (sel) 1.14f else 1f).setDuration(160).start()
        }
    }
}
