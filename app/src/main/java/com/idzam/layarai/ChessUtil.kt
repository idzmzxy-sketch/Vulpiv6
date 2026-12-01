package com.idzam.layarai

import kotlin.math.abs
import kotlin.math.max

/**
 * Papan = Array(8) { CharArray(8) }. Baris 0 = rank 8 (atas), baris 7 = rank 1.
 * Kolom 0 = file a. Kosong = '.', putih huruf besar, hitam huruf kecil.
 */
object ChessUtil {
    private val KN = arrayOf(
        intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(-1, 2), intArrayOf(-2, 1),
        intArrayOf(1, -2), intArrayOf(2, -1), intArrayOf(-1, -2), intArrayOf(-2, -1)
    )
    private val DIRS = arrayOf(
        intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1),
        intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1)
    )

    fun copy(b: Array<CharArray>): Array<CharArray> = Array(8) { b[it].copyOf() }

    fun rotate(b: Array<CharArray>): Array<CharArray> = Array(8) { r -> CharArray(8) { c -> b[7 - r][7 - c] } }

    /** Tebak apakah putih ada di bawah layar: rata-rata posisi baris bidak putih lebih besar (lebih ke bawah). */
    fun guessWhiteBottom(b: Array<CharArray>): Boolean {
        var sw = 0
        var nw = 0
        var sb = 0
        var nb = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c]
                if (p == '.') continue
                if (p.isUpperCase()) {
                    sw += r
                    nw++
                } else {
                    sb += r
                    nb++
                }
            }
        }
        if (nw == 0 || nb == 0) return true
        return sw.toFloat() / nw >= sb.toFloat() / nb
    }

    /** Parse bagian penempatan FEN ("rnbqkbnr/pppppppp/8/..."). Null jika tidak valid. */
    fun parsePlacement(s: String): Array<CharArray>? {
        val ranks = s.trim().split("/")
        if (ranks.size != 8) return null
        val b = Array(8) { CharArray(8) { '.' } }
        for (r in 0..7) {
            var c = 0
            for (ch in ranks[r]) {
                if (ch in '1'..'8') {
                    c += ch - '0'
                } else if ("pnbrqkPNBRQK".indexOf(ch) >= 0) {
                    if (c > 7) return null
                    b[r][c] = ch
                    c++
                } else {
                    return null
                }
            }
            if (c != 8) return null
        }
        return b
    }

    /** Hak rokade yang masuk akal dari posisi bidak (raja dan benteng masih di kotak awal). */
    fun inferCastle(b: Array<CharArray>): String {
        var cs = ""
        if (b[7][4] == 'K') {
            if (b[7][7] == 'R') cs += "K"
            if (b[7][0] == 'R') cs += "Q"
        }
        if (b[0][4] == 'k') {
            if (b[0][7] == 'r') cs += "k"
            if (b[0][0] == 'r') cs += "q"
        }
        return cs
    }

    fun toFen(b: Array<CharArray>, whiteToMove: Boolean, castle: String, ep: String = "-"): String {
        val sb = StringBuilder()
        for (r in 0..7) {
            var e = 0
            for (c in 0..7) {
                val p = b[r][c]
                if (p == '.') {
                    e++
                } else {
                    if (e > 0) {
                        sb.append(e)
                        e = 0
                    }
                    sb.append(p)
                }
            }
            if (e > 0) sb.append(e)
            if (r < 7) sb.append('/')
        }
        val cs = if (castle.isEmpty()) "-" else castle
        return sb.toString() + " " + (if (whiteToMove) "w" else "b") + " " + cs + " " + ep + " 0 1"
    }

    /** Jumlah kotak yang isinya berbeda antara dua papan. */
    fun diffCount(a: Array<CharArray>, b: Array<CharArray>): Int {
        var n = 0
        for (r in 0..7) for (c in 0..7) if (a[r][c] != b[r][c]) n++
        return n
    }

    fun same(a: Array<CharArray>, b: Array<CharArray>): Boolean = diffCount(a, b) == 0

    /** Titik tengah kotak di layar (piksel). file 0..7 = a..h, rank 1..8. */
    fun squareCenter(left: Int, top: Int, side: Int, file: Int, rank: Int, whiteBottom: Boolean): FloatArray {
        val n = side / 8f
        val col = if (whiteBottom) file else 7 - file
        val row = if (whiteBottom) 8 - rank else rank - 1
        return floatArrayOf(left + (col + 0.5f) * n, top + (row + 0.5f) * n)
    }

    private fun inb(r: Int, c: Int): Boolean = r in 0..7 && c in 0..7

    /** Apakah kotak (r,c) diserang oleh bidak warna tertentu. */
    fun attacked(b: Array<CharArray>, r: Int, c: Int, byWhite: Boolean): Boolean {
        fun pc(ch: Char): Char = if (byWhite) ch.uppercaseChar() else ch.lowercaseChar()
        val pr = if (byWhite) r + 1 else r - 1
        for (dc in intArrayOf(-1, 1)) {
            if (inb(pr, c + dc) && b[pr][c + dc] == pc('p')) return true
        }
        for (m in KN) {
            val rr = r + m[0]
            val cc = c + m[1]
            if (inb(rr, cc) && b[rr][cc] == pc('n')) return true
        }
        for (dr in -1..1) {
            for (dc in -1..1) {
                if (dr == 0 && dc == 0) continue
                val rr = r + dr
                val cc = c + dc
                if (inb(rr, cc) && b[rr][cc] == pc('k')) return true
            }
        }
        for (d in DIRS) {
            var rr = r + d[0]
            var cc = c + d[1]
            val diag = d[0] != 0 && d[1] != 0
            while (inb(rr, cc)) {
                val x = b[rr][cc]
                if (x != '.') {
                    if (x == pc('q') || (diag && x == pc('b')) || (!diag && x == pc('r'))) return true
                    break
                }
                rr += d[0]
                cc += d[1]
            }
        }
        return false
    }

    /** Bidak "ekstra" melebihi susunan awal (hanya mungkin lewat promosi pion). */
    private fun promoExcess(b: Array<CharArray>, white: Boolean): Int {
        var q = 0
        var r = 0
        var bi = 0
        var n = 0
        for (row in 0..7) {
            for (c in 0..7) {
                val p = b[row][c]
                if (p == '.' || p.isUpperCase() != white) continue
                when (p.lowercaseChar()) {
                    'q' -> q++
                    'r' -> r++
                    'b' -> bi++
                    'n' -> n++
                }
            }
        }
        return max(0, q - 1) + max(0, r - 2) + max(0, bi - 2) + max(0, n - 2)
    }

    /**
     * Cari satu langkah (UCI) oleh pihak moverWhite yang mengubah papan before menjadi after.
     * Null jika perubahan tidak cocok dengan satu langkah apa pun (berarti salah baca atau posisi aneh).
     */
    fun findMove(before: Array<CharArray>, after: Array<CharArray>, moverWhite: Boolean): String? {
        val diffs = ArrayList<IntArray>()
        for (r in 0..7) for (c in 0..7) if (before[r][c] != after[r][c]) diffs.add(intArrayOf(r, c))
        if (diffs.isEmpty() || diffs.size > 4) return null
        for (f in diffs) {
            val p = before[f[0]][f[1]]
            if (p == '.' || p.isUpperCase() != moverWhite) continue
            for (t in diffs) {
                if (t === f) continue
                val tgt = before[t[0]][t[1]]
                if (tgt != '.' && tgt.isUpperCase() == moverWhite) continue
                val base = "" + ('a' + f[1]) + (8 - f[0]) + ('a' + t[1]) + (8 - t[0])
                val cands = if (p.lowercaseChar() == 'p' && (t[0] == 0 || t[0] == 7)) {
                    listOf(base + "q", base + "r", base + "b", base + "n")
                } else {
                    listOf(base)
                }
                for (u in cands) {
                    val b = copy(before)
                    apply(b, u)
                    if (diffCount(b, after) == 0) return u
                }
            }
        }
        return null
    }

    /** Pemeriksaan kewajaran posisi. Mengembalikan alasan jika tidak valid, null jika OK. */
    fun problem(b: Array<CharArray>, whiteToMove: Boolean?): String? {
        var wk = 0
        var bk = 0
        var wp = 0
        var bp = 0
        var wn = 0
        var bn = 0
        var wkr = 0
        var wkc = 0
        var bkr = 0
        var bkc = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c]
                if (p == '.') continue
                if (p.isUpperCase()) wn++ else bn++
                when (p) {
                    'K' -> { wk++; wkr = r; wkc = c }
                    'k' -> { bk++; bkr = r; bkc = c }
                    'P' -> { wp++; if (r == 0 || r == 7) return "ada pion di baris pertama/terakhir" }
                    'p' -> { bp++; if (r == 0 || r == 7) return "ada pion di baris pertama/terakhir" }
                }
            }
        }
        if (wk != 1 || bk != 1) return "jumlah raja salah ($wk putih, $bk hitam)"
        if (wp > 8 || bp > 8) return "pion terlalu banyak"
        if (promoExcess(b, true) > 8 - wp || promoExcess(b, false) > 8 - bp) return "jumlah menteri/benteng/gajah/kuda tidak masuk akal"
        if (wn > 16 || bn > 16) return "bidak terlalu banyak"
        if (whiteToMove == true) {
            if (attacked(b, bkr, bkc, true)) return "raja hitam sedang diskak padahal giliran putih (kemungkinan salah baca)"
        } else if (whiteToMove == false) {
            if (attacked(b, wkr, wkc, false)) return "raja putih sedang diskak padahal giliran hitam (kemungkinan salah baca)"
        }
        return null
    }

    fun pieceName(c: Char): String = when (c.lowercaseChar()) {
        'k' -> "Raja"
        'q' -> "Menteri"
        'r' -> "Benteng"
        'b' -> "Gajah"
        'n' -> "Kuda"
        'p' -> "Pion"
        else -> "?"
    }

    /** Deskripsi langkah UCI (mis. g1f3) berdasarkan papan SEBELUM langkah. */
    fun describe(b: Array<CharArray>, uci: String): String {
        try {
            if (uci.length < 4) return uci
            val fc = uci[0] - 'a'
            val fr = 8 - (uci[1] - '0')
            val tc = uci[2] - 'a'
            val tr = 8 - (uci[3] - '0')
            val p = b[fr][fc]
            if (p == '.') return uci
            if (p.lowercaseChar() == 'k' && abs(tc - fc) == 2) {
                return if (tc > fc) "Rokade pendek (O-O)" else "Rokade panjang (O-O-O)"
            }
            val cap = b[tr][tc] != '.' || (p.lowercaseChar() == 'p' && fc != tc)
            val promo = if (uci.length > 4) " jadi " + pieceName(uci[4]) else ""
            return pieceName(p) + " " + uci.substring(0, 2) + (if (cap) " x " else " → ") + uci.substring(2, 4) + promo
        } catch (_: Exception) {
            return uci
        }
    }

    /** Terapkan langkah UCI ke papan (termasuk en passant, rokade, promosi). */
    fun apply(b: Array<CharArray>, uci: String) {
        try {
            if (uci.length < 4) return
            val fc = uci[0] - 'a'
            val fr = 8 - (uci[1] - '0')
            val tc = uci[2] - 'a'
            val tr = 8 - (uci[3] - '0')
            var p = b[fr][fc]
            if (p == '.') return
            if (p.lowercaseChar() == 'p' && fc != tc && b[tr][tc] == '.') b[fr][tc] = '.'
            if (p.lowercaseChar() == 'k' && abs(tc - fc) == 2) {
                if (tc > fc) {
                    b[fr][5] = b[fr][7]
                    b[fr][7] = '.'
                } else {
                    b[fr][3] = b[fr][0]
                    b[fr][0] = '.'
                }
            }
            if (uci.length > 4) p = if (p.isUpperCase()) uci[4].uppercaseChar() else uci[4].lowercaseChar()
            b[tr][tc] = p
            b[fr][fc] = '.'
        } catch (_: Exception) {
        }
    }
}
