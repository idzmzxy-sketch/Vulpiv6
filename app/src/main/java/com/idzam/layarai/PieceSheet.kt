package com.idzam.layarai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Membaca papan dengan cara yang tahan beda tema:
 *  1. Posisi awal dikenali murni dari piksel (tanpa AI).
 *  2. Posisi di tengah partai: bidak dikelompokkan lewat kemiripan bentuk, lalu AI cukup menamai tiap kelompok
 *     dari satu gambar kecil berisi contoh bidak. Itu jauh lebih mudah daripada membaca seluruh papan.
 */
object PieceSheet {
    private const val S = 64
    private const val LINK = 0.65f
    private const val TILE = 110
    private const val LABEL = 26

    class Cluster(val white: Boolean, val members: IntArray, val rep: Int)

    class Sheet(val image: Bitmap, val clusters: List<Cluster>)

    // ---------- posisi awal ----------

    fun startPosition(g: ChessVision.Grid): Array<CharArray>? {
        var mismatch = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val shouldBeOccupied = r <= 1 || r >= 6
                if (g.occ[r][c] != shouldBeOccupied) mismatch++
            }
        }
        if (mismatch > 2) return null
        var topSum = 0f
        var topN = 0
        var botSum = 0f
        var botN = 0
        for (r in 0..7) {
            for (c in 0..7) {
                if (!g.occ[r][c]) continue
                if (r <= 1) {
                    topSum += g.dark[r][c]
                    topN++
                } else if (r >= 6) {
                    botSum += g.dark[r][c]
                    botN++
                }
            }
        }
        if (topN < 14 || botN < 14) return null
        val top = topSum / topN
        val bot = botSum / botN
        if (abs(top - bot) < 0.3f) return null
        val whiteBottom = bot < top
        val whiteBack = if (whiteBottom) "RNBQKBNR" else "RNBKQBNR"
        val blackBack = whiteBack.lowercase()
        val rows = Array(8) { CharArray(8) { '.' } }
        for (c in 0..7) {
            if (whiteBottom) {
                rows[0][c] = blackBack[c]
                rows[1][c] = 'p'
                rows[6][c] = 'P'
                rows[7][c] = whiteBack[c]
            } else {
                rows[0][c] = whiteBack[c]
                rows[1][c] = 'P'
                rows[6][c] = 'p'
                rows[7][c] = blackBack[c]
            }
        }
        return rows
    }

    // ---------- pengelompokan bentuk ----------

    private class Item(val idx: Int, val v: FloatArray, val col: Float)

    private fun median(a: IntArray): Int {
        val s = a.copyOf()
        s.sort()
        return s[s.size / 2]
    }

    private fun features(p: ChessVision.Pix, rect: Rect, r: Int, c: Int): Item {
        val sq = rect.width() / 8f
        val rr = IntArray(S * S)
        val gg = IntArray(S * S)
        val bb = IntArray(S * S)
        val gray = FloatArray(S * S)
        for (y in 0 until S) {
            for (x in 0 until S) {
                val px = (rect.left + c * sq + x * sq / S).toInt().coerceIn(0, p.w - 1)
                val py = (rect.top + r * sq + y * sq / S).toInt().coerceIn(0, p.h - 1)
                val q = p.px[py * p.w + px]
                val i = y * S + x
                rr[i] = (q shr 16) and 255
                gg[i] = (q shr 8) and 255
                bb[i] = q and 255
                gray[i] = (rr[i] + gg[i] + bb[i]) / 3f
            }
        }
        // warna latar kotak: median tiap kanal di cincin tepi
        val ringIdx = ArrayList<Int>()
        for (y in 0 until S) {
            for (x in 0 until S) {
                if (y < 4 || y >= S - 4 || x < 4 || x >= S - 4) ringIdx.add(y * S + x)
            }
        }
        val bgR = median(IntArray(ringIdx.size) { rr[ringIdx[it]] })
        val bgG = median(IntArray(ringIdx.size) { gg[ringIdx[it]] })
        val bgB = median(IntArray(ringIdx.size) { bb[ringIdx[it]] })
        // peta tepi: kontur bidak, tidak bergantung warna kotak
        val edge = FloatArray(S * S)
        for (y in 0 until S - 1) {
            for (x in 0 until S - 1) {
                val i = y * S + x
                val e = (abs(gray[i + 1] - gray[i]) + abs(gray[i + S] - gray[i])) / 80f
                edge[i] = if (e > 1f) 1f else e
            }
        }
        // vektor ciri: bagian tengah (baris 6..59, kolom 9..52) dirata-rata per blok 6x4 -> 9x11
        val v = FloatArray(9 * 11)
        for (by in 0 until 9) {
            for (bx in 0 until 11) {
                var sum = 0f
                for (dy in 0 until 6) {
                    for (dx in 0 until 4) {
                        sum += edge[(6 + by * 6 + dy) * S + (9 + bx * 4 + dx)]
                    }
                }
                v[by * 11 + bx] = sum / 24f
            }
        }
        var mean = 0f
        for (x in v) mean += x
        mean /= v.size
        var norm = 0f
        for (i in v.indices) {
            v[i] -= mean
            norm += v[i] * v[i]
        }
        norm = sqrt(norm) + 1e-9f
        for (i in v.indices) v[i] /= norm
        // kecerahan bidak: persentil 70 luminansi piksel yang berbeda dari latar (di bagian tengah)
        val vals = ArrayList<Float>()
        for (y in 14 until 50) {
            for (x in 16 until 48) {
                val i = y * S + x
                val d = abs(rr[i] - bgR) + abs(gg[i] - bgG) + abs(bb[i] - bgB)
                if (d > 60) vals.add(gray[i])
            }
        }
        var col = 0f
        if (vals.size > 15) {
            vals.sort()
            col = vals[(vals.size * 7) / 10]
        }
        return Item(r * 8 + c, v, col)
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Kelompokkan dengan rata-rata keterkaitan: gabungkan dua kelompok yang paling mirip selama kemiripan >= LINK. */
    private fun cluster(items: List<Item>): List<List<Int>> {
        val n = items.size
        val sim = Array(n) { i -> FloatArray(n) { j -> dot(items[i].v, items[j].v) } }
        val cl = ArrayList<MutableList<Int>>()
        for (i in 0 until n) cl.add(mutableListOf(i))
        while (cl.size > 1) {
            var best = -2f
            var bi = -1
            var bj = -1
            for (i in 0 until cl.size) {
                for (j in i + 1 until cl.size) {
                    var s = 0f
                    for (a in cl[i]) for (b in cl[j]) s += sim[a][b]
                    s /= (cl[i].size * cl[j].size)
                    if (s > best) {
                        best = s
                        bi = i
                        bj = j
                    }
                }
            }
            if (best < LINK || bi < 0) break
            cl[bi].addAll(cl[bj])
            cl.removeAt(bj)
        }
        return cl
    }

    /** Buat gambar contoh bidak per kelompok. Null kalau papan kosong atau terlalu terpecah. */
    fun build(p: ChessVision.Pix, bmp: Bitmap, rect: Rect, g: ChessVision.Grid): Sheet? {
        val items = ArrayList<Item>()
        for (r in 0..7) {
            for (c in 0..7) {
                if (g.occ[r][c]) items.add(features(p, rect, r, c))
            }
        }
        if (items.size < 4) return null

        // pisahkan bidak terang dan gelap (2-means 1D pada kecerahan)
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (it in items) {
            lo = min(lo, it.col)
            hi = max(hi, it.col)
        }
        val white = BooleanArray(items.size)
        if (hi - lo < 25f) {
            for (i in items.indices) {
                val sq = items[i].idx
                white[i] = g.dark[sq / 8][sq % 8] < 0.7f
            }
        } else {
            var thr = (lo + hi) / 2f
            repeat(10) {
                var a = 0f
                var an = 0
                var b = 0f
                var bn = 0
                for (it2 in items) {
                    if (it2.col < thr) {
                        a += it2.col
                        an++
                    } else {
                        b += it2.col
                        bn++
                    }
                }
                if (an > 0 && bn > 0) thr = (a / an + b / bn) / 2f
            }
            for (i in items.indices) white[i] = items[i].col >= thr
        }

        val clusters = ArrayList<Cluster>()
        for (isWhite in booleanArrayOf(true, false)) {
            val idx = ArrayList<Int>()
            for (i in items.indices) if (white[i] == isWhite) idx.add(i)
            if (idx.isEmpty()) continue
            val sub = idx.map { items[it] }
            val groups = cluster(sub).sortedByDescending { it.size }
            for (gr in groups) {
                var rep = gr[0]
                var bestSum = -1e9f
                for (a in gr) {
                    var s = 0f
                    for (b in gr) s += dot(sub[a].v, sub[b].v)
                    if (s > bestSum) {
                        bestSum = s
                        rep = a
                    }
                }
                clusters.add(Cluster(isWhite, IntArray(gr.size) { sub[gr[it]].idx }, sub[rep].idx))
            }
        }
        if (clusters.isEmpty() || clusters.size > 26) return null

        // gambar contoh
        val n = clusters.size
        val cols = min(6, n)
        val rowsN = (n + cols - 1) / cols
        val cellW = TILE + 8
        val cellH = TILE + LABEL + 8
        val out = Bitmap.createBitmap(cols * cellW + 8, rowsN * cellH + 8, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val txt = Paint(Paint.ANTI_ALIAS_FLAG)
        txt.color = Color.BLACK
        txt.textSize = 17f
        txt.isFakeBoldText = true
        val sq = rect.width() / 8f
        for ((i, cl) in clusters.withIndex()) {
            val x = 8 + (i % cols) * cellW
            val y = 8 + (i / cols) * cellH
            val r = cl.rep / 8
            val c = cl.rep % 8
            val sx = (rect.left + c * sq).toInt().coerceIn(0, bmp.width - 2)
            val sy = (rect.top + r * sq).toInt().coerceIn(0, bmp.height - 2)
            val ex = (rect.left + (c + 1) * sq).toInt().coerceIn(sx + 1, bmp.width)
            val ey = (rect.top + (r + 1) * sq).toInt().coerceIn(sy + 1, bmp.height)
            cv.drawBitmap(bmp, Rect(sx, sy, ex, ey), RectF(x.toFloat(), (y + LABEL).toFloat(), (x + TILE).toFloat(), (y + LABEL + TILE).toFloat()), paint)
            val letter = ('A' + i).toString()
            cv.drawText(letter + "  " + (if (cl.white) "putih" else "hitam") + "  x" + cl.members.size, x.toFloat(), (y + 19).toFloat(), txt)
        }
        return Sheet(out, clusters)
    }

    fun prompt(sheet: Sheet): String =
        "Gambar ini berisi " + sheet.clusters.size + " ubin bidak catur. Di atas tiap ubin ada label berisi huruf, warna bidak (putih atau hitam), " +
            "dan jumlah bidak identik yang diwakili ubin itu (misalnya \"C  hitam  x8\"). Tentukan jenis bidak di tiap ubin: " +
            "K = raja, Q = menteri, R = benteng, B = gajah, N = kuda, P = pion. " +
            "Satu ubin hanya satu jenis. Balas HANYA JSON seperti {\"A\":\"P\",\"B\":\"R\"} tanpa teks lain."

    /** Susun posisi (sesuai layar) dari jawaban AI. Null kalau ada ubin yang belum terjawab atau jawabannya aneh. */
    fun assemble(sheet: Sheet, answer: Map<String, Char>): Array<CharArray>? {
        val rows = Array(8) { CharArray(8) { '.' } }
        for ((i, cl) in sheet.clusters.withIndex()) {
            val letter = ('A' + i).toString()
            val ch = answer[letter] ?: return null
            val up = ch.uppercaseChar()
            if ("KQRBNP".indexOf(up) < 0) return null
            for (m in cl.members) rows[m / 8][m % 8] = if (cl.white) up else up.lowercaseChar()
        }
        return rows
    }
}
