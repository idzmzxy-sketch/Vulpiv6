package com.idzam.layarai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Memotong papan dari screenshot, memperbesarnya, dan memberi label baris/kolom supaya mudah dibaca AI. */
object BoardImage {
    /** Hasil: JPEG base64 papan 8x8. Angka 1-8 di atas = kolom (kiri ke kanan), huruf A-H di kiri = baris (atas ke bawah). */
    fun encode(src: Bitmap, rect: Rect): String {
        val boardPx = 880
        val margin = 44
        val out = Bitmap.createBitmap(boardPx + 2 * margin, boardPx + 2 * margin, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(Color.rgb(24, 24, 24))
        val l = max(0, rect.left)
        val t = max(0, rect.top)
        val r = min(src.width, rect.right)
        val b = min(src.height, rect.bottom)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        cv.drawBitmap(src, Rect(l, t, r, b), Rect(margin, margin, margin + boardPx, margin + boardPx), paint)
        val txt = Paint(Paint.ANTI_ALIAS_FLAG)
        txt.color = Color.WHITE
        txt.textSize = 30f
        txt.isFakeBoldText = true
        txt.textAlign = Paint.Align.CENTER
        val cell = boardPx / 8f
        for (i in 0 until 8) {
            val c = margin + (i + 0.5f) * cell
            cv.drawText((i + 1).toString(), c, margin - 10f, txt)
            cv.drawText(('A' + i).toString(), margin / 2f, c + 10f, txt)
        }
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 90, bos)
        out.recycle()
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }
}
