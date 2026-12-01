package com.idzam.layarai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pembaca papan catur dari screenshot tanpa AI:
 *  1. Deteksi papan lewat POLA kotak terang-gelap berselang-seling (tahan tekstur kayu, tema apa pun).
 *  2. Tiap kotak diubah jadi peta 16x16 (0 = latar, 1 = gelap, 2 = putih) dengan kelas piksel absolut.
 *  3. Posisi dibaca AI; piksel hanya dipakai untuk cek silang (ada/tidak ada bidak, warna) dan melacak langkah.
 */
object ChessVision {
    private const val G = 16

    /** Alasan singkat hasil deteksi terakhir (untuk ditampilkan kalau gagal). */
    @Volatile var diag: String = ""

    class Pix(bmp: Bitmap) {
        val w: Int = bmp.width
        val h: Int = bmp.height
        val px: IntArray = IntArray(bmp.width * bmp.height).also {
            bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        }

        /** Luminansi tiap piksel. */
        val lum: IntArray by lazy {
            val a = IntArray(w * h)
            for (i in a.indices) {
                val q = px[i]
                a[i] = (299 * ((q shr 16) and 255) + 587 * ((q shr 8) and 255) + 114 * (q and 255)) / 1000
            }
            a
        }

        /** Gambar integral luminansi (ukuran (w+1)*(h+1)) untuk rata-rata kotak yang cepat. */
        val integ: IntArray by lazy {
            val iw = w + 1
            val a = IntArray(iw * (h + 1))
            val l = lum
            for (y in 0 until h) {
                var row = 0
                for (x in 0 until w) {
                    row += l[y * w + x]
                    a[(y + 1) * iw + (x + 1)] = a[y * iw + (x + 1)] + row
                }
            }
            a
        }

        /** Rata-rata luminansi pada [x0,x1) x [y0,y1). */
        fun mean(x0: Int, y0: Int, x1: Int, y1: Int): Int {
            val xa = x0.coerceIn(0, w)
            val xb = x1.coerceIn(0, w)
            val ya = y0.coerceIn(0, h)
            val yb = y1.coerceIn(0, h)
            val area = (xb - xa) * (yb - ya)
            if (area <= 0) return 0
            val iw = w + 1
            val sum = integ[yb * iw + xb] - integ[ya * iw + xb] - integ[yb * iw + xa] + integ[ya * iw + xa]
            return sum / area
        }
    }

    class Grid(val maps: Array<Array<ByteArray>>, val occ: Array<BooleanArray>, val dark: Array<FloatArray>)

    /** Papan terdeteksi: kotak persegi di layar + kontras pola saat terdeteksi. */
    class Board(val rect: Rect, val contrast: Int)


    // ---------- deteksi papan lewat pola kotak ----------

    private val means = IntArray(64)
    private var lastEv = 0
    private var lastOd = 0

    /**
     * Kontras pola papan untuk persegi sisi s di (x0,y0): rata-rata luminansi kotak "genap" dikurangi "ganjil".
     * Sampel diambil di pojok kanan-atas tiap kotak (jarang tertutup bidak). Mengembalikan [kontras, jumlahKotakSesuai].
     */
    private fun checker(p: Pix, x0: Int, y0: Int, s: Int, fullRows: Boolean): IntArray {
        val n = s / 8f
        val rs = if (fullRows) 1 else 2 // pencarian kasar: cukup baris genap (dua kali lebih cepat)
        var even = 0L
        var odd = 0L
        var ne = 0
        var no = 0
        var r = 0
        while (r < 8) {
            for (c in 0 until 8) {
                val cx = x0 + c * n
                val cy = y0 + r * n
                val m = p.mean((cx + n * 0.70f).toInt(), (cy + n * 0.08f).toInt(), (cx + n * 0.92f).toInt(), (cy + n * 0.30f).toInt())
                means[r * 8 + c] = m
                if ((r + c) % 2 == 0) {
                    even += m
                    ne++
                } else {
                    odd += m
                    no++
                }
            }
            r += rs
        }
        val ev = (even / ne).toInt()
        val od = (odd / no).toInt()
        lastEv = ev
        lastOd = od
        val contrast = abs(ev - od)
        val mid = (ev + od) / 2
        val sign = if (ev > od) 1 else -1
        var agree = 0
        var sampled = 0
        r = 0
        while (r < 8) {
            for (c in 0 until 8) {
                val d = (means[r * 8 + c] - mid) * sign
                val isEven = (r + c) % 2 == 0
                sampled++
                if ((isEven && d > 0) || (!isEven && d < 0)) agree++
            }
            r += rs
        }
        return intArrayOf(contrast, agree, sampled)
    }

    /** Apakah pola papan berlanjut satu baris/kolom di luar kotak (side: 0 atas, 1 bawah, 2 kiri, 3 kanan)? */
    private fun continues(p: Pix, x0: Int, y0: Int, s: Int, side: Int): Boolean {
        checker(p, x0, y0, s, true)
        val mid = (lastEv + lastOd) / 2
        val sign = if (lastEv > lastOd) 1 else -1
        val n = s / 8f
        var cnt = 0
        for (k in 0 until 8) {
            val r: Int
            val c: Int
            when (side) {
                0 -> { r = -1; c = k }
                1 -> { r = 8; c = k }
                2 -> { r = k; c = -1 }
                else -> { r = k; c = 8 }
            }
            val cx = x0 + c * n
            val cy = y0 + r * n
            val px0 = (cx + n * 0.70f).toInt()
            val px1 = (cx + n * 0.92f).toInt()
            val py0 = (cy + n * 0.08f).toInt()
            val py1 = (cy + n * 0.30f).toInt()
            if (px0 < 0 || py0 < 0 || px1 > p.w || py1 > p.h) return false
            val d = (p.mean(px0, py0, px1, py1) - mid) * sign
            val even = ((r + c) and 1) == 0
            if ((even && d > 0) || (!even && d < 0)) cnt++
        }
        return cnt >= 6
    }

    /** Haluskan posisi dan ukuran kotak memakai garis-garis kotak (tepi terang-gelap). Hasil: [x0, y0, sisi]. */
    private fun refineEdges(p: Pix, x0c: Int, y0c: Int, sc: Int): IntArray {
        val w = p.w
        val h = p.h
        val l = p.lum
        val n0 = sc / 8f
        val pad = (n0 * 1.5f).toInt()
        val xa = max(3, x0c - pad)
        val xb = min(w - 4, x0c + sc + pad)
        val ya = max(3, y0c - pad)
        val yb = min(h - 4, y0c + sc + pad)
        val ry0 = max(0, (y0c + n0 * 0.15f).toInt())
        val ry1 = min(h, (y0c + sc - n0 * 0.15f).toInt())
        val rx0 = max(0, (x0c + n0 * 0.15f).toInt())
        val rx1 = min(w, (x0c + sc - n0 * 0.15f).toInt())
        val vp = IntArray(w)
        val hp = IntArray(h)
        for (x in xa..xb) {
            var cnt = 0
            var y = ry0
            while (y < ry1) {
                if (abs(l[y * w + x + 3] - l[y * w + x - 3]) > 25) cnt++
                y += 2
            }
            vp[x] = cnt
        }
        for (y in ya..yb) {
            var cnt = 0
            var x = rx0
            while (x < rx1) {
                if (abs(l[(y + 3) * w + x] - l[(y - 3) * w + x]) > 25) cnt++
                x += 2
            }
            hp[y] = cnt
        }
        var bestTot = -1
        var bx = x0c
        var by = y0c
        var bn = n0
        var nn = n0 - 4f
        while (nn <= n0 + 4f) {
            var sx = -1
            var xBest = x0c
            for (x0 in (x0c - (n0 * 0.6f).toInt())..(x0c + (n0 * 0.6f).toInt())) {
                var sum = 0
                for (k in 0..8) {
                    val xx = Math.round(x0 + k * nn)
                    if (xx in 0 until w) sum += vp[xx]
                }
                if (sum > sx) {
                    sx = sum
                    xBest = x0
                }
            }
            var sy = -1
            var yBest = y0c
            for (y0 in (y0c - (n0 * 0.6f).toInt())..(y0c + (n0 * 0.6f).toInt())) {
                var sum = 0
                for (k in 0..8) {
                    val yy = Math.round(y0 + k * nn)
                    if (yy in 0 until h) sum += hp[yy]
                }
                if (sum > sy) {
                    sy = sum
                    yBest = y0
                }
            }
            if (sx + sy > bestTot) {
                bestTot = sx + sy
                bx = xBest
                by = yBest
                bn = nn
            }
            nn += 0.1f
        }
        return intArrayOf(bx, by, Math.round(bn * 8))
    }

    fun detectBoard(p: Pix): Board? {
        val w = p.w
        val h = p.h
        val m = min(w, h)
        val step = max(8, m / 90)
        var bestC = 0
        var bx = 0
        var by = 0
        var bs = 0
        var s = (m * 0.32f).toInt()
        while (s <= m) {
            var y = 0
            while (y + s <= h) {
                var x = 0
                while (x + s <= w) {
                    val ch = checker(p, x, y, s, false)
                    // Hanya hitung kandidat yang polanya benar-benar berselang-seling (>= 90% kotak sesuai).
                    val c = if (ch[1] * 10 >= ch[2] * 9) ch[0] else 0
                    if (c > bestC) {
                        bestC = c
                        bx = x
                        by = y
                        bs = s
                    }
                    x += step
                }
                y += step
            }
            s += step
        }
        if (bs == 0) {
            diag = "tidak ada pola kotak yang terlihat"
            return null
        }
        // Haluskan di sekitar kandidat terbaik (langkah 1 piksel)
        var fc = 0
        var fx = bx
        var fy = by
        var fs = bs
        for (ds in -step..step) {
            val ss = bs + ds
            if (ss < 80 || ss > m) continue
            for (dy in -step..step) {
                val yy = by + dy
                if (yy < 0 || yy + ss > h) continue
                for (dx in -step..step) {
                    val xx = bx + dx
                    if (xx < 0 || xx + ss > w) continue
                    val ch = checker(p, xx, yy, ss, false)
                    val c = if (ch[1] * 10 >= ch[2] * 9) ch[0] else 0
                    if (c > fc) {
                        fc = c
                        fx = xx
                        fy = yy
                        fs = ss
                    }
                }
            }
        }
        // Koreksi geser satu kotak: kalau pola masih berlanjut di luar kotak, geser ke arah itu.
        for (iter in 0 until 4) {
            val n = Math.round(fs / 8f)
            val up = continues(p, fx, fy, fs, 0)
            val dn = continues(p, fx, fy, fs, 1)
            val lf = continues(p, fx, fy, fs, 2)
            val rt = continues(p, fx, fy, fs, 3)
            var nx = fx
            var ny = fy
            if (up && !dn) ny -= n else if (dn && !up) ny += n
            if (lf && !rt) nx -= n else if (rt && !lf) nx += n
            if (nx == fx && ny == fy) break
            if (nx < 0 || ny < 0 || nx + fs > w || ny + fs > h) break
            fx = nx
            fy = ny
        }
        // Penyelarasan halus ke garis kotak
        val ref = refineEdges(p, fx, fy, fs)
        if (ref[0] >= 0 && ref[1] >= 0 && ref[2] in 80..m && ref[0] + ref[2] <= w && ref[1] + ref[2] <= h) {
            fx = ref[0]
            fy = ref[1]
            fs = ref[2]
        }
        val fin = checker(p, fx, fy, fs, true)
        diag = "pola terbaik: kontras ${fin[0]}, kotak cocok ${fin[1]}/64, ukuran $fs px"
        if (fin[0] < 14 || fin[1] < 52) return null
        return Board(Rect(fx, fy, min(w, fx + fs), min(h, fy + fs)), fin[0])
    }

    /** Cek cepat bahwa papan masih ada di tempat yang sama (tanpa deteksi ulang). */
    fun verify(p: Pix, b: Board): Boolean {
        val r = b.rect
        if (r.left < 0 || r.top < 0 || r.right > p.w || r.bottom > p.h) return false
        val s = (r.width() + r.height()) / 2
        val f = checker(p, r.left, r.top, s, true)
        return f[0] >= b.contrast * 6 / 10 && f[1] >= 50
    }

    // ---------- ekstraksi kotak ----------

    private fun bgColor(p: Pix, x0: Float, y0: Float, n: Float): IntArray {
        val rs = IntArray(4)
        val gs = IntArray(4)
        val bs = IntArray(4)
        val offs = floatArrayOf(0.07f, 0.93f)
        var i = 0
        for (oy in offs) {
            for (ox in offs) {
                val cx = (x0 + n * ox).toInt()
                val cy = (y0 + n * oy).toInt()
                var sr = 0
                var sg = 0
                var sb = 0
                var cnt = 0
                for (yy in (cy - 1)..(cy + 1)) {
                    for (xx in (cx - 1)..(cx + 1)) {
                        val q = p.px[yy.coerceIn(0, p.h - 1) * p.w + xx.coerceIn(0, p.w - 1)]
                        sr += (q shr 16) and 255
                        sg += (q shr 8) and 255
                        sb += q and 255
                        cnt++
                    }
                }
                rs[i] = sr / cnt
                gs[i] = sg / cnt
                bs[i] = sb / cnt
                i++
            }
        }
        rs.sort()
        gs.sort()
        bs.sort()
        return intArrayOf((rs[1] + rs[2]) / 2, (gs[1] + gs[2]) / 2, (bs[1] + bs[2]) / 2)
    }

    fun extract(p: Pix, rect: Rect): Grid {
        val n = (rect.width() + rect.height()) / 16f
        val maps = Array(8) { Array(8) { ByteArray(G * G) } }
        val occ = Array(8) { BooleanArray(8) }
        val dark = Array(8) { FloatArray(8) }
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val x0 = rect.left + c * n
                val y0 = rect.top + r * n
                val bg = bgColor(p, x0, y0, n)
                val m = maps[r][c]
                val bsz = n * 0.8f / G
                var non = 0
                var dk = 0
                for (gy in 0 until G) {
                    for (gx in 0 until G) {
                        val bx = x0 + n * 0.1f + gx * bsz
                        val by = y0 + n * 0.1f + gy * bsz
                        val xa = bx.toInt()
                        val ya = by.toInt()
                        val xb = max(xa + 1, (bx + bsz).toInt())
                        val yb = max(ya + 1, (by + bsz).toInt())
                        var sr = 0
                        var sg = 0
                        var sb = 0
                        var cnt = 0
                        for (yy in ya until yb) {
                            for (xx in xa until xb) {
                                val q = p.px[min(yy, p.h - 1) * p.w + min(xx, p.w - 1)]
                                sr += (q shr 16) and 255
                                sg += (q shr 8) and 255
                                sb += q and 255
                                cnt++
                            }
                        }
                        val rr = sr / cnt
                        val gg = sg / cnt
                        val bb = sb / cnt
                        val dr = rr - bg[0]
                        val dg = gg - bg[1]
                        val db = bb - bg[2]
                        // Kelas piksel ABSOLUT: 1 = gelap (garis/isi bidak hitam), 2 = putih (isi bidak putih), 0 = lainnya/latar.
                        // Tidak bergantung warna kotak, jadi bidak yang sama terbaca sama di kotak terang maupun gelap.
                        val v: Int = if (dr * dr + dg * dg + db * db < 900) {
                            0
                        } else {
                            val lum = (299 * rr + 587 * gg + 114 * bb) / 1000
                            val minc = min(rr, min(gg, bb))
                            if (lum < 90) 1 else if (minc >= 225) 2 else 0
                        }
                        m[gy * G + gx] = v.toByte()
                        if (v != 0) non++
                        if (v == 1) dk++
                    }
                }
                occ[r][c] = non > (G * G * 0.10f)
                dark[r][c] = if (non > 0) dk.toFloat() / non else 0f
            }
        }
        return Grid(maps, occ, dark)
    }
}
