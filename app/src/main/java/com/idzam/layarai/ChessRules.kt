package com.idzam.layarai

/**
 * Aturan catur untuk melacak permainan tanpa mengenali bentuk bidak:
 * dari posisi yang diketahui, kotak-kotak yang berubah di layar dicocokkan dengan satu langkah legal.
 * Papan: Array(8) { CharArray(8) }, baris 0 = rank 8, kolom 0 = file a, kosong = '.'.
 */
object ChessRules {
    private val KN = arrayOf(
        intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(-1, 2), intArrayOf(-2, 1),
        intArrayOf(1, -2), intArrayOf(2, -1), intArrayOf(-1, -2), intArrayOf(-2, -1)
    )
    private val ORTHO = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
    private val DIAG = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))

    private fun inb(r: Int, c: Int): Boolean = r in 0..7 && c in 0..7

    private fun sq(r: Int, c: Int): String = "" + ('a' + c) + (8 - r)

    private fun add(out: MutableList<String>, fr: Int, fc: Int, tr: Int, tc: Int) {
        out.add(sq(fr, fc) + sq(tr, tc))
    }

    private fun addPawn(out: MutableList<String>, fr: Int, fc: Int, tr: Int, tc: Int, promo: Boolean) {
        val base = sq(fr, fc) + sq(tr, tc)
        if (promo) {
            out.add(base + "q")
            out.add(base + "r")
            out.add(base + "b")
            out.add(base + "n")
        } else {
            out.add(base)
        }
    }

    private fun slide(b: Array<CharArray>, r: Int, c: Int, white: Boolean, dirs: Array<IntArray>, out: MutableList<String>) {
        for (d in dirs) {
            var rr = r + d[0]
            var cc = c + d[1]
            while (inb(rr, cc)) {
                val t = b[rr][cc]
                if (t == '.') {
                    add(out, r, c, rr, cc)
                } else {
                    if (t.isUpperCase() != white) add(out, r, c, rr, cc)
                    break
                }
                rr += d[0]
                cc += d[1]
            }
        }
    }

    private fun gen(b: Array<CharArray>, r: Int, c: Int, p: Char, white: Boolean, castle: String, ep: IntArray?, out: MutableList<String>) {
        when (p.lowercaseChar()) {
            'p' -> {
                val dir = if (white) -1 else 1
                val start = if (white) 6 else 1
                val last = if (white) 0 else 7
                val r1 = r + dir
                if (inb(r1, c) && b[r1][c] == '.') {
                    addPawn(out, r, c, r1, c, r1 == last)
                    if (r == start && b[r + 2 * dir][c] == '.') add(out, r, c, r + 2 * dir, c)
                }
                for (dc in intArrayOf(-1, 1)) {
                    val cc = c + dc
                    if (!inb(r1, cc)) continue
                    val t = b[r1][cc]
                    if (t != '.' && t.isUpperCase() != white) {
                        addPawn(out, r, c, r1, cc, r1 == last)
                    } else if (t == '.' && ep != null && ep[0] == r1 && ep[1] == cc) {
                        add(out, r, c, r1, cc)
                    }
                }
            }
            'n' -> for (m in KN) {
                val rr = r + m[0]
                val cc = c + m[1]
                if (inb(rr, cc) && (b[rr][cc] == '.' || b[rr][cc].isUpperCase() != white)) add(out, r, c, rr, cc)
            }
            'b' -> slide(b, r, c, white, DIAG, out)
            'r' -> slide(b, r, c, white, ORTHO, out)
            'q' -> {
                slide(b, r, c, white, DIAG, out)
                slide(b, r, c, white, ORTHO, out)
            }
            'k' -> {
                for (dr in -1..1) {
                    for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val rr = r + dr
                        val cc = c + dc
                        if (inb(rr, cc) && (b[rr][cc] == '.' || b[rr][cc].isUpperCase() != white)) add(out, r, c, rr, cc)
                    }
                }
                val hr = if (white) 7 else 0
                if (r == hr && c == 4 && !ChessUtil.attacked(b, hr, 4, !white)) {
                    val rook = if (white) 'R' else 'r'
                    val ks = if (white) 'K' else 'k'
                    val qs = if (white) 'Q' else 'q'
                    if (castle.indexOf(ks) >= 0 && b[hr][7] == rook && b[hr][5] == '.' && b[hr][6] == '.' &&
                        !ChessUtil.attacked(b, hr, 5, !white) && !ChessUtil.attacked(b, hr, 6, !white)
                    ) add(out, hr, 4, hr, 6)
                    if (castle.indexOf(qs) >= 0 && b[hr][0] == rook && b[hr][1] == '.' && b[hr][2] == '.' && b[hr][3] == '.' &&
                        !ChessUtil.attacked(b, hr, 3, !white) && !ChessUtil.attacked(b, hr, 2, !white)
                    ) add(out, hr, 4, hr, 2)
                }
            }
        }
    }

    /** Semua langkah legal pihak yang jalan (UCI). castle = hak rokade (KQkq), ep = kotak tujuan en passant [baris, kolom]. */
    fun legalMoves(b: Array<CharArray>, white: Boolean, castle: String, ep: IntArray?): List<String> {
        val pseudo = ArrayList<String>()
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c]
                if (p == '.' || p.isUpperCase() != white) continue
                gen(b, r, c, p, white, castle, ep, pseudo)
            }
        }
        val kingChar = if (white) 'K' else 'k'
        val legal = ArrayList<String>()
        for (u in pseudo) {
            val nb = ChessUtil.copy(b)
            ChessUtil.apply(nb, u)
            var kr = -1
            var kc = -1
            for (r in 0..7) for (c in 0..7) if (nb[r][c] == kingChar) {
                kr = r
                kc = c
            }
            if (kr >= 0 && !ChessUtil.attacked(nb, kr, kc, !white)) legal.add(u)
        }
        return legal
    }

    /** Jumlah entri peta kelas piksel yang berbeda untuk tiap kotak (indeks baris*8+kolom). */
    fun diffMags(a: Array<Array<ByteArray>>, b: Array<Array<ByteArray>>): IntArray {
        val out = IntArray(64)
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val x = a[r][c]
                val y = b[r][c]
                var d = 0
                for (i in x.indices) if (x[i] != y[i]) d++
                out[r * 8 + c] = d
            }
        }
        return out
    }

    /** Tidak ada kotak yang masih berubah (bidak tidak sedang bergerak). */
    fun stable(mags: IntArray): Boolean = mags.all { it < 14 }

    /**
     * Cari langkah legal yang paling cocok dengan kotak yang berubah (mags >= thr).
     * Null jika tidak ada yang cocok atau ambigu.
     */
    fun matchMove(b: Array<CharArray>, white: Boolean, castle: String, ep: IntArray?, mags: IntArray, thr: Int): String? {
        val obs = BooleanArray(64) { mags[it] >= thr }
        var bestU: String? = null
        var bestD = 99
        var tie = false
        for (u in legalMoves(b, white, castle, ep)) {
            val nb = ChessUtil.copy(b)
            ChessUtil.apply(nb, u)
            var d = 0
            for (i in 0 until 64) {
                val changed = b[i / 8][i % 8] != nb[i / 8][i % 8]
                if (changed != obs[i]) d++
            }
            val cur = bestU
            if (d < bestD) {
                bestD = d
                bestU = u
                tie = false
            } else if (d == bestD && cur != null) {
                if (cur.length == 5 && u.length == 5 && cur.substring(0, 4) == u.substring(0, 4)) {
                    if (u[4] == 'q') bestU = u // promosi: pilih menteri
                } else {
                    tie = true
                }
            }
        }
        return if (bestU != null && bestD <= 1 && !tie) bestU else null
    }
}
