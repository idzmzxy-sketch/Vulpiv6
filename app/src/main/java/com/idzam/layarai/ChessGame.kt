package com.idzam.layarai

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Mode Catur.
 *  - Posisi awal dibaca AI dari gambar papan (tema apa pun), lalu dicek silang dengan piksel.
 *  - Setelah itu langkah dilacak dari perubahan gambar dan aturan catur (tanpa menebak bentuk bidak).
 *  - play(): Stockfish menggerakkan bidak sampai selesai. analyze(): hanya menilai langkahmu.
 */
class ChessGame(private val svc: AssistService, private val agent: Agent) {
    private class Frame(val pix: ChessVision.Pix, val bmp: Bitmap)

    private class Snap(val grid: ChessVision.Grid, val moved: Boolean)

    private class Pending(val before: Array<CharArray>, val best: String, val cp: Int)

    private val ui: OverlayUi get() = svc.ui
    private val resync = "resync"
    private val startPlacement = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR"

    private var board: ChessVision.Board? = null
    private var whiteBottom = true
    private var meWhite = true
    private var cur: Array<CharArray> = Array(8) { CharArray(8) { '.' } }
    private var castle = ""
    private var ep: IntArray? = null
    private var whiteToMove = true
    private var refMaps: Array<Array<ByteArray>>? = null
    private var lastMoverWhite = true

    // pelacakan remis (pengulangan 3x, aturan 50 langkah, materi tidak cukup)
    private var halfmove = 0
    private val seen = HashMap<String, Int>()

    // saran, petunjuk, dan peralihan main/analisa
    private class Suggestion(val before: Array<CharArray>, val best: String)

    @Volatile private var suggestion: Suggestion? = null
    @Volatile private var hintStep = 0
    @Volatile private var switchReq: String? = null
    @Volatile private var playing = false
    private var hintTipShown = false

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }

    // ---------- screenshot dan papan ----------

    private fun grab(): Frame? {
        val bmp = agent.capture(false) ?: return null
        return Frame(ChessVision.Pix(bmp), bmp)
    }

    private fun release(f: Frame?) {
        try {
            f?.bmp?.recycle()
        } catch (_: Throwable) {
        }
    }

    /** Ambil peta kelas piksel papan dari screenshot baru. moved = papan bergeser (referensi lama tidak berlaku). */
    private fun snap(): Snap? {
        val f = grab() ?: return null
        try {
            var b = board ?: return null
            var moved = false
            if (!ChessVision.verify(f.pix, b)) {
                val nb = ChessVision.detectBoard(f.pix) ?: return null
                board = nb
                b = nb
                moved = true
                ui.avoid(nb.rect)
            }
            return Snap(ChessVision.extract(f.pix, b.rect), moved)
        } finally {
            release(f)
        }
    }

    private fun squareName(i: Int): String = "" + ('A' + i / 8) + (i % 8 + 1)

    private fun label(ch: Char): String =
        if (ch == '.') "kosong" else ChessUtil.pieceName(ch) + (if (ch.isUpperCase()) " putih" else " hitam") + " ($ch)"

    private fun epStr(): String {
        val e = ep ?: return "-"
        return "" + ('a' + e[1]) + (8 - e[0])
    }

    private fun prefFrom(text: String): Int {
        val low = text.lowercase()
        return when {
            low.contains("hitam") -> 2
            low.contains("putih") -> 1
            else -> Prefs.myColor(svc)
        }
    }

    // ---------- membaca posisi dengan AI + cek silang piksel ----------

    private class AiBoard(val rows: Array<CharArray>)

    private fun askBoard(api: ApiCfg, b64: String, temp: Double): AiBoard? {
        val text = "Gambar ini papan catur 8x8 dari layar HP. Angka 1-8 di atas = kolom (kiri ke kanan), huruf A-H di kiri = baris (atas ke bawah). " +
            "Baca isi tiap kotak dengan teliti. Tulis 8 string (baris A sampai H, atas ke bawah), tiap string 8 karakter untuk kolom 1 sampai 8: " +
            "bidak putih huruf besar (K Q R B N P), bidak hitam huruf kecil (k q r b n p), kotak kosong titik. " +
            "Ciri bidak: menteri (Q) mahkota banyak ujung, raja (K) ada salib di atas, kuda (N) kepala kuda, gajah (B) topi runcing dengan celah, " +
            "benteng (R) menara bergerigi, pion (P) bulat kecil. Warna bidak dari warna isinya, bukan warna kotak. " +
            "Balas HANYA JSON: {\"rows\":[\"........\",\"........\",\"........\",\"........\",\"........\",\"........\",\"........\",\"........\"]}"
        val raw = Ai.chatVision(api, "Kamu pembaca papan catur yang sangat teliti. Balas HANYA JSON valid tanpa markdown.", text, b64, 600, temp)
        val j = Ai.jsonOf(raw) ?: return null
        val arr = j.optJSONArray("rows") ?: return null
        if (arr.length() != 8) return null
        val rows = Array(8) { CharArray(8) { '.' } }
        for (i in 0 until 8) {
            val s = arr.optString(i, "")
            if (s.length != 8) return null
            for (c in 0 until 8) {
                val ch = s[c]
                rows[i][c] = if ("kqrbnpKQRBNP".indexOf(ch) >= 0) ch else '.'
            }
        }
        return AiBoard(rows)
    }

    private fun safeAsk(api: ApiCfg, b64: String, temp: Double): AiBoard? {
        return try {
            askBoard(api, b64, temp)
        } catch (t: Throwable) {
            ui.addNote("Pembacaan oleh " + api.name + " gagal: " + (t.message ?: t.javaClass.simpleName).take(120))
            null
        }
    }

    /**
     * Coba beberapa AI berurutan sampai ada yang membaca papan dengan masuk akal.
     * Bacaan ditolak kalau terlalu banyak kotak yang bertentangan dengan piksel (tanda AI menebak tanpa melihat gambar).
     */
    private fun readWithFallback(order: List<ApiCfg>, b64: String, temp: Double, g: ChessVision.Grid): AiBoard? {
        var best: AiBoard? = null
        var bestIssues = Int.MAX_VALUE
        for (api in order) {
            if (agent.isCancelled()) return null
            val rd = safeAsk(api, b64, temp) ?: continue
            val issues = pixelIssues(rd.rows, g).size
            if (issues <= 6) return rd
            ui.addNote(api.name + " tampaknya kurang melihat gambar (" + issues + " kotak janggal), coba AI lain...")
            if (issues < bestIssues) {
                best = rd
                bestIssues = issues
            }
        }
        // Tidak ada yang bersih: pakai yang paling baik hanya kalau masih masuk akal, sisanya diperiksa ulang.
        return if (bestIssues <= 12) best else null
    }

    /** Kotak yang bertentangan dengan piksel: ada bidak tapi kotak kosong (atau sebaliknya), atau warna jelas berbeda. */
    private fun pixelIssues(rows: Array<CharArray>, g: ChessVision.Grid): List<Int> {
        val out = ArrayList<Int>()
        for (r in 0..7) {
            for (c in 0..7) {
                val ch = rows[r][c]
                val occ = g.occ[r][c]
                var bad = (ch != '.') != occ
                if (!bad && ch != '.') {
                    val d = g.dark[r][c]
                    if ((d > 0.9f && ch.isUpperCase()) || (d < 0.5f && ch.isLowerCase())) bad = true
                }
                if (bad) out.add(r * 8 + c)
            }
        }
        return out
    }

    private fun askRecheck(api: ApiCfg, b64: String, base: Array<CharArray>, other: Array<CharArray>?, disputed: List<Int>, g: ChessVision.Grid): Map<Int, Char> {
        val sb = StringBuilder()
        sb.append("Gambar papan catur 8x8. Angka 1-8 di atas = kolom (kiri ke kanan), huruf A-H di kiri = baris (atas ke bawah). ")
        sb.append("Beberapa kotak diragukan. Lihat gambar dengan SANGAT teliti dan tentukan isi yang benar tiap kotak berikut:\n")
        for (i in disputed) {
            val r = i / 8
            val c = i % 8
            sb.append(squareName(i)).append(": bacaan 1 = ").append(label(base[r][c]))
            if (other != null) sb.append(", bacaan 2 = ").append(label(other[r][c]))
            sb.append(", cek piksel = ")
            sb.append(
                if (!g.occ[r][c]) "kotak kosong"
                else if (g.dark[r][c] > 0.9f) "ada bidak gelap"
                else if (g.dark[r][c] < 0.5f) "ada bidak terang"
                else "ada bidak"
            )
            sb.append("\n")
        }
        sb.append("Balas HANYA JSON: {\"koreksi\":{\"A1\":\"r\"}} berisi tiap kotak di atas dengan huruf bidak (putih besar KQRBNP, hitam kecil kqrbnp) atau \".\" untuk kosong.")
        val raw = Ai.chatVision(api, "Kamu pembaca papan catur yang sangat teliti. Balas HANYA JSON valid.", sb.toString(), b64, 500, 0.0)
        val j = Ai.jsonOf(raw)?.optJSONObject("koreksi") ?: return emptyMap()
        val out = HashMap<Int, Char>()
        for (key in j.keys()) {
            if (key.length != 2) continue
            val r = key[0].uppercaseChar() - 'A'
            val c = key[1] - '1'
            if (r !in 0..7 || c !in 0..7) continue
            val v = j.optString(key, ".")
            out[r * 8 + c] = if (v.isNotEmpty() && "kqrbnpKQRBNP".indexOf(v[0]) >= 0) v[0] else '.'
        }
        return out
    }

    /** Dua AI membaca papan, selisihnya dan kotak yang bertentangan dengan piksel dicek ulang. Hasil: baris sesuai layar. */
    private fun consensus(b64: String, g: ChessVision.Grid): Array<CharArray>? {
        val a1 = Prefs.apiFor(svc, "layar")
        val others = Prefs.activeApis(svc).filter { it.id != a1.id }
        val a2 = others.firstOrNull { it.role == "umum" } ?: others.firstOrNull() ?: a1
        val order1 = listOf(a1) + others
        val order2 = listOf(a2) + (listOf(a1) + others).filter { it.id != a2.id }
        val res = arrayOfNulls<AiBoard>(2)
        val t1 = Thread { res[0] = readWithFallback(order1, b64, 0.0, g) }
        val t2 = Thread { res[1] = readWithFallback(order2, b64, if (a2.id == a1.id) 0.4 else 0.0, g) }
        t1.start()
        t2.start()
        t1.join(150000)
        t2.join(150000)
        val r1 = res[0]?.rows
        val r2 = res[1]?.rows
        val base = r1 ?: r2 ?: return null
        val other = if (r1 != null) r2 else null

        val disputed = LinkedHashSet<Int>()
        if (other != null) {
            for (i in 0 until 64) if (base[i / 8][i % 8] != other[i / 8][i % 8]) disputed.add(i)
            disputed.addAll(pixelIssues(other, g))
        }
        disputed.addAll(pixelIssues(base, g))

        val rows = ChessUtil.copy(base)
        if (disputed.isNotEmpty()) {
            ui.setStatus("Memeriksa " + disputed.size + " kotak yang diragukan...")
            val fix = try {
                askRecheck(a1, b64, base, other, disputed.toList(), g)
            } catch (_: Throwable) {
                emptyMap()
            }
            for ((i, ch) in fix) rows[i / 8][i % 8] = ch
        }
        // Perbaikan dari piksel yang pasti
        for (r in 0..7) {
            for (c in 0..7) {
                val ch = rows[r][c]
                if (ch == '.') continue
                if (!g.occ[r][c]) {
                    rows[r][c] = '.'
                } else {
                    val d = g.dark[r][c]
                    if (d > 0.9f && ch.isUpperCase()) rows[r][c] = ch.lowercaseChar()
                    else if (d < 0.5f && ch.isLowerCase()) rows[r][c] = ch.uppercaseChar()
                }
            }
        }
        for (i in 0 until 64) {
            if (g.occ[i / 8][i % 8] && rows[i / 8][i % 8] == '.') {
                ui.addNote("Ada bidak di kotak " + squareName(i) + " yang belum terbaca.")
                return null
            }
        }
        return rows
    }

    /** Baca posisi dari frame. Mengisi cur, whiteBottom, dan refMaps. */
    /** Bidak dikelompokkan dari gambar, AI hanya menamai tiap kelompok. Baris sesuai layar, atau null kalau gagal. */
    private fun readBySheet(f: Frame, g: ChessVision.Grid): Array<CharArray>? {
        val b = board ?: return null
        val sheet = try {
            PieceSheet.build(f.pix, f.bmp, b.rect, g)
        } catch (t: Throwable) {
            null
        } ?: return null
        val b64: String = try {
            val out = java.io.ByteArrayOutputStream()
            sheet.image.compress(Bitmap.CompressFormat.JPEG, 88, out)
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        } finally {
            sheet.image.recycle()
        }
        val a1 = Prefs.apiFor(svc, "layar")
        val order = listOf(a1) + Prefs.activeApis(svc).filter { it.id != a1.id }
        for (api in order.take(3)) {
            if (agent.isCancelled()) return null
            try {
                val raw = Ai.chatVision(api, "Kamu pengenal bidak catur. Balas HANYA JSON valid.", PieceSheet.prompt(sheet), b64, 300, 0.0)
                val j = Ai.jsonOf(raw) ?: continue
                val ans = HashMap<String, Char>()
                for (k in j.keys()) {
                    val v = j.optString(k, "")
                    if (v.isNotEmpty()) ans[k.uppercase()] = v[0]
                }
                val rows = PieceSheet.assemble(sheet, ans) ?: continue
                if (pixelIssues(rows, g).size > 4) continue
                return rows
            } catch (t: Throwable) {
                ui.addNote(api.name + " gagal menamai bidak: " + (t.message ?: t.javaClass.simpleName).take(80))
            }
        }
        return null
    }

    private fun readPosition(f: Frame, g: ChessVision.Grid, pref: Int): Boolean {
        val b = board ?: return false
        val b64 = BoardImage.encode(f.bmp, b.rect)
        for (attempt in 0 until 2) {
            if (agent.isCancelled()) return false
            var rows: Array<CharArray>? = null
            if (attempt == 0) {
                // 1) posisi awal: dikenali langsung dari piksel, tanpa AI
                rows = PieceSheet.startPosition(g)
                if (rows != null) {
                    ui.addNote("Posisi awal papan terbaca langsung dari gambar.")
                } else {
                    // 2) tengah partai: bidak dikelompokkan dari gambar, AI cukup menamai tiap kelompok
                    ui.setStatus("Mengenali bidak...")
                    rows = readBySheet(f, g)
                    if (rows != null) ui.addNote("Bidak dikenali lewat pengelompokan gambar.")
                }
            }
            if (rows == null) {
                ui.setStatus("AI membaca papan...")
                rows = consensus(b64, g)
            }
            if (rows == null) {
                ui.addNote("Pembacaan papan belum berhasil, coba lagi...")
                continue
            }
            val wb = when (pref) {
                1 -> true
                2 -> false
                else -> ChessUtil.guessWhiteBottom(rows)
            }
            val wp = if (wb) rows else ChessUtil.rotate(rows)
            val prob = ChessUtil.problem(wp, null)
            if (prob != null) {
                ui.addNote("Posisi hasil bacaan belum valid ($prob), coba lagi...")
                continue
            }
            whiteBottom = wb
            cur = wp
            refMaps = g.maps
            return true
        }
        return false
    }

    /** Cari papan, sembunyikan panel sebentar, lalu baca posisi. */
    private fun locateAndRead(pref: Int): Boolean {
        ui.setStatus("Mencari papan catur...")
        ui.scanMode(true)
        sleep(900)
        val f = grab()
        val b = if (f != null) ChessVision.detectBoard(f.pix) else null
        ui.scanMode(false)
        if (f == null || b == null) {
            release(f)
            ui.addAi("Aku belum nemu papan catur di layar (" + (if (f == null) "screenshot gagal" else ChessVision.diag) + "). Pastikan papannya kelihatan penuh dan nggak ketutup apa pun, lalu coba lagi.")
            return false
        }
        board = b
        ui.avoid(b.rect)
        try {
            val g = ChessVision.extract(f.pix, b.rect)
            val ok = readPosition(f, g, pref)
            if (!ok) {
                ui.addAi("Aku belum yakin dengan posisi papannya. Pastikan papan kelihatan jelas, lalu coba lagi.")
            }
            return ok
        } finally {
            release(f)
        }
    }

    /** Baca ulang posisi saat pelacakan tidak cocok atau papan bergeser. */
    private fun resyncFromScreen(): Boolean {
        val oldPos = ChessUtil.copy(cur)
        val prevTurn = whiteToMove
        val f = grab() ?: return false
        try {
            var b = board ?: return false
            if (!ChessVision.verify(f.pix, b)) {
                val nb = ChessVision.detectBoard(f.pix)
                if (nb == null) {
                    ui.addAi("Papan nggak kebaca lagi (mungkin ketutup dialog atau permainannya selesai). Aku berhenti dulu.")
                    return false
                }
                board = nb
                b = nb
                ui.avoid(nb.rect)
            }
            val g = ChessVision.extract(f.pix, b.rect)
            val ok = readPosition(f, g, if (whiteBottom) 1 else 2)
            if (!ok) {
                ui.addAi("Aku gagal membaca ulang posisinya, jadi aku berhenti biar nggak salah gerak.")
                return false
            }
            val inf = ChessUtil.inferCastle(cur)
            castle = castle.filter { inf.indexOf(it) >= 0 }
            ep = null
            whiteToMove = turnAfterResync(oldPos, cur, prevTurn)
            resetTracking()
            return true
        } finally {
            release(f)
        }
    }

    // ---------- pelacakan langkah ----------

    /**
     * Giliran siapa setelah posisi dibaca ulang? Dari posisi lama: sama berarti giliran tidak berubah,
     * satu langkah legal berarti giliran berpindah. Kalau tidak jelas, giliran dibiarkan seperti sebelumnya
     * (aman: Vulpi tidak akan mengetuk bidak di giliran lawan).
     */
    private fun turnAfterResync(old: Array<CharArray>, nw: Array<CharArray>, prev: Boolean): Boolean {
        if (ChessUtil.same(old, nw)) return prev
        if (ChessUtil.findMove(old, nw, prev) != null) return !prev
        return prev
    }

    private fun trackKey(): String =
        ChessUtil.toFen(cur, whiteToMove, castle, epStr()).split(" ").take(4).joinToString(" ")

    private fun resetTracking() {
        halfmove = 0
        seen.clear()
        seen[trackKey()] = 1
    }

    private fun insufficientMaterial(b: Array<CharArray>): Boolean {
        var minors = 0
        var knights = 0
        val bishopColors = HashSet<Int>()
        for (r in 0..7) {
            for (c in 0..7) {
                when (b[r][c].lowercaseChar()) {
                    'p', 'r', 'q' -> return false
                    'n' -> { minors++; knights++ }
                    'b' -> { minors++; bishopColors.add((r + c) % 2) }
                }
            }
        }
        if (minors <= 1) return true
        return knights == 0 && bishopColors.size == 1
    }

    /** Alasan remis otomatis (null kalau belum). */
    private fun drawReason(): String? {
        if (insufficientMaterial(cur)) return "bidak yang tersisa tidak cukup untuk skakmat"
        if ((seen[trackKey()] ?: 0) >= 3) return "posisi yang sama sudah muncul tiga kali"
        if (halfmove >= 100) return "50 langkah tanpa pion jalan atau bidak dimakan"
        return null
    }

    private fun applyMove(u: String) {
        val fc = u[0] - 'a'
        val fr = 8 - (u[1] - '0')
        val tr = 8 - (u[3] - '0')
        val p = cur[fr][fc]
        var newEp: IntArray? = null
        if (p.lowercaseChar() == 'p' && abs(tr - fr) == 2) newEp = intArrayOf((fr + tr) / 2, fc)
        val tc = u[2] - 'a'
        val irreversible = p.lowercaseChar() == 'p' || cur[tr][tc] != '.'
        ChessUtil.apply(cur, u)
        ep = newEp
        val inf = ChessUtil.inferCastle(cur)
        castle = castle.filter { inf.indexOf(it) >= 0 }
        lastMoverWhite = p.isUpperCase()
        whiteToMove = !lastMoverWhite
        if (irreversible) {
            halfmove = 0
            seen.clear()
        } else {
            halfmove++
        }
        val k = trackKey()
        seen[k] = (seen[k] ?: 0) + 1
    }

    private fun matchEither(mags: IntArray, moverWhite: Boolean?): String? {
        val sides = if (moverWhite != null) listOf(moverWhite) else listOf(whiteToMove, !whiteToMove)
        for (w in sides) {
            val u = ChessRules.matchMove(cur, w, castle, ep, mags, 40)
            if (u != null) return u
        }
        return null
    }

    /**
     * Tunggu sampai ada satu langkah (moverWhite = pihak tertentu, null = pihak mana pun).
     * Hasil: UCI langkah, "resync" kalau posisi dibaca ulang, atau null kalau berhenti.
     */
    private fun waitMove(moverWhite: Boolean?): String? {
        var misreads = 0
        var unresolved = 0
        val t0 = System.currentTimeMillis()
        while (!agent.isCancelled() && switchReq == null) {
            if (System.currentTimeMillis() - t0 > 15 * 60 * 1000L) {
                ui.addAi("Belum ada langkah selama 15 menit, aku berhenti dulu ya.")
                return null
            }
            val s1 = snap()
            if (s1 == null) {
                misreads++
                if (misreads >= 8) {
                    ui.addAi("Papan udah nggak kebaca. Mungkin ketutup dialog, iklan, atau permainannya sudah selesai. Aku berhenti dulu.")
                    return null
                }
                sleep(700)
                continue
            }
            misreads = 0
            val ref = refMaps ?: return null
            if (s1.moved) {
                ui.addNote("Papan bergeser, aku baca ulang posisinya...")
                return if (resyncFromScreen()) resync else null
            }
            val mags = ChessRules.diffMags(ref, s1.grid.maps)
            if (mags.none { it >= 40 }) {
                sleep(700)
                continue
            }
            sleep(450)
            val s2 = snap() ?: continue
            if (s2.moved) {
                ui.addNote("Papan bergeser, aku baca ulang posisinya...")
                return if (resyncFromScreen()) resync else null
            }
            if (!ChessRules.stable(ChessRules.diffMags(s1.grid.maps, s2.grid.maps))) continue
            val u = matchEither(ChessRules.diffMags(ref, s2.grid.maps), moverWhite)
            if (u != null) {
                applyMove(u)
                refMaps = s2.grid.maps
                return u
            }
            unresolved++
            if (unresolved >= 3) {
                ui.addNote("Perubahan di papan belum cocok dengan satu langkah, aku baca ulang lewat AI...")
                return if (resyncFromScreen()) resync else null
            }
            sleep(500)
        }
        return null
    }

    private fun tapMove(mv: String): Boolean {
        val bd = board ?: return false
        val r = bd.rect
        val side = (r.width() + r.height()) / 2
        val a = ChessUtil.squareCenter(r.left, r.top, side, mv[0] - 'a', mv[1] - '0', whiteBottom)
        val b = ChessUtil.squareCenter(r.left, r.top, side, mv[2] - 'a', mv[3] - '0', whiteBottom)
        ui.ghost(true)
        try {
            if (!agent.screen.tap(a[0], a[1], 70L)) return false
            sleep(260)
            if (!agent.screen.tap(b[0], b[1], 70L)) return false
            if (mv.length == 5) {
                // Promosi pion: menteri ada di kotak tujuan pada menu pilihan. Ketuk lagi untuk memilihnya.
                sleep(600)
                if (!agent.screen.tap(b[0], b[1], 70L)) return false
            }
        } finally {
            ui.ghost(false)
        }
        return true
    }

    /** Pastikan langkahku masuk. Hasil: UCI yang masuk, "" kalau belum masuk, null kalau berhenti. */
    private fun confirmMine(): String? {
        var misreads = 0
        for (i in 0 until 14) {
            if (agent.isCancelled()) return null
            sleep(550)
            val s1 = snap()
            if (s1 == null) {
                misreads++
                if (misreads >= 6) {
                    ui.addAi("Papan nggak kebaca lagi setelah aku jalan. Aku berhenti dulu.")
                    return null
                }
                continue
            }
            misreads = 0
            if (s1.moved) {
                ui.addNote("Papan bergeser, aku baca ulang posisinya...")
                return if (resyncFromScreen()) resync else null
            }
            val ref = refMaps ?: return null
            if (ChessRules.diffMags(ref, s1.grid.maps).none { it >= 40 }) continue
            sleep(350)
            val s2 = snap() ?: continue
            if (!ChessRules.stable(ChessRules.diffMags(s1.grid.maps, s2.grid.maps))) continue
            val u = ChessRules.matchMove(cur, meWhite, castle, ep, ChessRules.diffMags(ref, s2.grid.maps), 40)
            if (u != null) {
                applyMove(u)
                refMaps = s2.grid.maps
                return u
            }
        }
        return ""
    }

    // ---------- ringkasan untuk obrolan dengan Stockfish ----------

    private fun setChessCtx(fen: String, res: Engine.Result) {
        agent.chessCtx = "Posisi (FEN): " + fen + ". " + res.score + ". Langkah terbaik menurut Stockfish: " + ChessUtil.describe(cur, res.best) + "."
    }

    private fun gameOverText(b: Array<CharArray>, whiteToMoveNow: Boolean): String {
        val kingChar = if (whiteToMoveNow) 'K' else 'k'
        var kr = -1
        var kc = -1
        for (r in 0..7) for (c in 0..7) if (b[r][c] == kingChar) {
            kr = r
            kc = c
        }
        val inCheck = kr >= 0 && ChessUtil.attacked(b, kr, kc, !whiteToMoveNow)
        val meToMove = whiteToMoveNow == meWhite
        return if (inCheck) {
            if (meToMove) "Skakmat. Kali ini kamu kalah, sayang banget. Permainan selesai." else "Skakmat! Kamu menang. Permainan selesai."
        } else {
            "Remis (tidak ada langkah legal tapi raja tidak diskak). Permainan selesai."
        }
    }

    // ---------- main ----------

    private fun start(pref: Int): Boolean {
        if (!locateAndRead(pref)) return false
        meWhite = whiteBottom
        castle = ChessUtil.inferCastle(cur)
        ep = null
        val isStart = ChessUtil.toFen(cur, true, "").substringBefore(' ') == startPlacement
        whiteToMove = if (isStart) true else meWhite
        resetTracking()
        ui.addNote("Posisi terbaca. Kamu main " + (if (meWhite) "Putih" else "Hitam") + " (di bawah).")
        return true
    }

    fun play(userText: String) {
        if (!svc.engine.available()) {
            ui.addAi("Stockfish nggak ada di APK ini. Cek langkah \"Unduh Stockfish\" di GitHub Actions, lalu build ulang.")
            return
        }
        if (!Prefs.control(svc)) {
            ui.addAi("Kontrol AI lagi dimatikan, jadi aku nggak bisa gerakin bidak. Nyalakan dulu di Home, atau minta \"analisa permainan ini\".")
            return
        }
        if (!start(prefFrom(userText))) return
        playLoop()
    }

    private fun playLoop() {
        playing = true
        val st = Strength.setting(svc)
        val stg: Strength.Setting? = if (st.full) null else st
        val thinkMs = Strength.thinkMs(st)
        ui.addNote("Level lawan: " + Strength.levelName(st.skill) + (if (st.elo > 0) " (Elo sekitar " + st.elo + ")" else ""))
        var moves = 0
        while (!agent.isCancelled()) {
            if (switchReq == "analyze") {
                switchReq = null
                ui.addAi("Oke, kamu yang lanjut. Aku analisa saja ya.")
                analysisLoop()
                return
            }
            if (whiteToMove != meWhite) {
                ui.setStatus("Menunggu lawan jalan...")
                val w = waitMove(!meWhite)
                if (w == null) {
                    if (switchReq != null && !agent.isCancelled()) continue
                    return
                }
                val dr = drawReason()
                if (dr != null) {
                    ui.addAi("Kemungkinan remis: $dr. Permainan selesai.")
                    return
                }
                continue
            }
            val fen = ChessUtil.toFen(cur, meWhite, castle, epStr())
            ui.setStatus("Stockfish menghitung...")
            val res = svc.engine.analyze(fen, thinkMs, stg)
            if (agent.isCancelled()) return
            if (res == null) {
                ui.addAi("Stockfish berhenti bekerja. Coba ketik \"stockfish jalan nggak?\" untuk mengecek.")
                return
            }
            if (res.best == "(none)") {
                ui.addAi(gameOverText(cur, meWhite))
                return
            }
            var mv = res.best
            if (mv.length == 5) mv = mv.substring(0, 4) + "q"
            val desc = ChessUtil.describe(cur, mv)
            setChessCtx(fen, res)
            moves++
            ui.addNote("Langkah $moves: $desc. ${res.score}")
            if (Prefs.tts(svc)) svc.speak(desc.replace("→", "ke").replace(" x ", " makan "))

            var registered: String? = ""
            for (attempt in 0 until 3) {
                ui.setStatus("Menggerakkan bidak...")
                if (!tapMove(mv)) {
                    ui.addAi("Tap ke layar gagal. Pastikan layanan aksesibilitas masih aktif.")
                    return
                }
                registered = confirmMine()
                if (registered == null) return
                if (registered.isNotEmpty()) break
                ui.addNote("Langkah belum masuk, coba lagi (" + (attempt + 1) + ")")
            }
            if (registered.isNullOrEmpty()) {
                val isCastle = cur[8 - (mv[1] - '0')][mv[0] - 'a'].lowercaseChar() == 'k' && abs((mv[2] - 'a') - (mv[0] - 'a')) == 2
                if (isCastle) {
                    castle = ""
                    ui.addNote("Rokade ditolak, aku hitung ulang tanpa rokade.")
                    continue
                }
                ui.addAi("Langkahnya nggak mau masuk ke papan setelah 3 kali coba. Mungkin bukan giliranku atau ada yang menutupi papan. Aku berhenti dulu.")
                return
            }
            if (registered == resync) continue
            val dr = drawReason()
            if (dr != null) {
                ui.addAi("Kemungkinan remis: $dr. Permainan selesai.")
                return
            }
            val chk = svc.engine.analyze(ChessUtil.toFen(cur, whiteToMove, castle, epStr()), 80, stg)
            if (chk != null && chk.best == "(none)") {
                ui.addAi(gameOverText(cur, whiteToMove))
                return
            }
        }
    }

    // ---------- analisa ----------

    fun analyze(userText: String) {
        if (!svc.engine.available()) {
            ui.addAi("Stockfish nggak ada di APK ini. Cek langkah \"Unduh Stockfish\" di GitHub Actions, lalu build ulang.")
            return
        }
        if (!start(prefFrom(userText))) return
        ui.addAi("Mode analisa aktif. Aku nggak gerakin bidak, cuma menilai langkahmu. Mainlah seperti biasa.")
        analysisLoop()
    }

    private fun taunt(): String {
        val a = listOf("wkwk kamu blunder 😂", "haha 😂 itu blunder, bro", "waduh, blunder nih wkwk 😂", "wkwk 😂 yakin itu langkahmu?")
        return a[(System.currentTimeMillis() % a.size).toInt()]
    }

    private fun comment(loss: Int, played: String, p: Pending) {
        val bestDesc = ChessUtil.describe(p.before, p.best)
        val same = played == p.best || (played.length == 5 && played.substring(0, 4) == p.best.take(4))
        val pawns = String.format(Locale.US, "%.1f", loss / 100.0)
        val msg = when {
            same -> "Mantap, itu langkah terbaik menurut Stockfish."
            loss <= 30 -> "Oke, langkahmu hampir sama bagusnya dengan saranku."
            loss <= 120 -> "Lumayan, tapi $bestDesc sedikit lebih akurat."
            loss <= 300 -> "Hmm, itu kurang tepat. Harusnya $bestDesc."
            loss >= 50000 -> taunt() + " Kamu ngelepasin kemenangan. Harusnya $bestDesc."
            else -> taunt() + " Harusnya $bestDesc (selisih sekitar $pawns pion)."
        }
        ui.addAi(msg)
        if (same || loss <= 30 || loss > 300) ui.cheer()
    }

    private fun analysisLoop() {
        playing = false
        while (!agent.isCancelled()) {
            if (switchReq == "play") {
                switchReq = null
                if (!Prefs.control(svc)) {
                    ui.addAi("Kontrol AI sedang dimatikan, jadi aku tetap menganalisa saja.")
                } else {
                    ui.addAi("Siap, sekarang aku yang jalan.")
                    playLoop()
                    return
                }
            }
            val hm = HintMode.current(svc)
            val fen = ChessUtil.toFen(cur, whiteToMove, castle, epStr())
            var pending: Pending? = null
            ui.setStatus("Stockfish menghitung...")
            val res = svc.engine.analyze(fen, if (whiteToMove == meWhite) 900 else 400)
            if (agent.isCancelled()) return
            if (res == null) {
                ui.addAi("Stockfish berhenti bekerja. Coba ketik \"stockfish jalan nggak?\" untuk mengecek.")
                return
            }
            if (res.best == "(none)") {
                ui.addAi(gameOverText(cur, whiteToMove))
                return
            }
            setChessCtx(fen, res)
            if (whiteToMove == meWhite) {
                pending = Pending(ChessUtil.copy(cur), res.best, res.cp)
                suggestion = Suggestion(ChessUtil.copy(cur), res.best)
                hintStep = 0
                if (hm == HintMode.DIRECT) {
                    ui.addNote("Saran: " + ChessUtil.describe(cur, res.best) + ". " + res.score)
                } else if (hm == HintMode.STEP && !hintTipShown) {
                    hintTipShown = true
                    ui.addNote("Giliranmu. Ketik \"hint\" kalau butuh petunjuk, atau \"jalanin langkah itu\" kalau mau aku yang menjalankan saranku.")
                }
            } else {
                suggestion = null
            }
            ui.setStatus("Menunggu langkah di papan...")
            val u = waitMove(null)
            if (u == null) {
                if (switchReq != null && !agent.isCancelled()) continue
                return
            }
            suggestion = null
            if (u == resync) continue
            val p = pending
            if (p != null && lastMoverWhite == meWhite) {
                val after = svc.engine.analyze(ChessUtil.toFen(cur, whiteToMove, castle, epStr()), 700)
                if (after != null) {
                    val afterMe = if (after.best == "(none)") {
                        var kr = -1
                        var kc = -1
                        val kingChar = if (whiteToMove) 'K' else 'k'
                        for (r in 0..7) for (c in 0..7) if (cur[r][c] == kingChar) {
                            kr = r
                            kc = c
                        }
                        if (kr >= 0 && ChessUtil.attacked(cur, kr, kc, !whiteToMove)) 100000 else 0
                    } else {
                        -after.cp
                    }
                    comment(p.cp - afterMe, u, p)
                }
            }
            val dr = drawReason()
            if (dr != null) {
                ui.addAi("Kemungkinan remis: $dr. Permainan selesai.")
                return
            }
        }
    }

    // ---------- perintah dari obrolan saat sesi berjalan ----------

    private fun hintText(sg: Suggestion, step: Int): String {
        val b = sg.before
        val mv = sg.best
        val fc = mv[0] - 'a'
        val fr = 8 - (mv[1] - '0')
        val tc = mv[2] - 'a'
        val tr = 8 - (mv[3] - '0')
        val p = b[fr][fc]
        val white = p.isUpperCase()
        val capture = b[tr][tc] != '.' || (p.lowercaseChar() == 'p' && fc != tc)
        val after = ChessUtil.copy(b)
        ChessUtil.apply(after, mv)
        val oppKing = if (white) 'k' else 'K'
        var kr = -1
        var kc = -1
        for (r in 0..7) for (c in 0..7) if (after[r][c] == oppKing) {
            kr = r
            kc = c
        }
        val check = kr >= 0 && ChessUtil.attacked(after, kr, kc, white)
        val castleMove = p.lowercaseChar() == 'k' && abs(tc - fc) == 2
        return when (step) {
            1 -> when {
                mv.length == 5 -> "Petunjuk 1: ada pion yang hampir sampai ujung papan. Periksa peluang promosi."
                check -> "Petunjuk 1: ada cara menyerang raja lawan langsung. Cari langkah yang memberi skak."
                capture -> "Petunjuk 1: ada bidak lawan yang bisa kamu ambil. Cari yang tidak terlindungi."
                castleMove -> "Petunjuk 1: rajamu bisa diamankan sekarang. Pikirkan rokade."
                else -> "Petunjuk 1: nggak ada yang bisa dimakan. Coba aktifkan bidakmu yang paling pasif atau perkuat tengah papan."
            }
            2 -> "Petunjuk 2: gerakkan " + ChessUtil.pieceName(p) + " di kotak " + mv.substring(0, 2) + "."
            else -> "Petunjuk 3: " + ChessUtil.describe(b, mv) + "."
        }
    }

    /** Petunjuk bertahap untuk langkahmu: 1 = ide umum, 2 = bidak yang jalan, 3 = langkah lengkap. */
    fun hint() {
        val sg = suggestion
        if (sg == null || whiteToMove != meWhite) {
            ui.addAi("Sekarang bukan giliranmu, atau aku belum selesai menghitung. Coba lagi sebentar.")
            return
        }
        val step = (hintStep + 1).coerceAtMost(3)
        hintStep = step
        var t = hintText(sg, step)
        if (step < 3) t += " Ketik \"hint\" lagi kalau masih buntu."
        ui.addAi(t)
    }

    /** Jalankan langkah yang tadi kusarankan (atas permintaanmu). */
    fun playSuggestion() {
        val sg = suggestion
        if (!Prefs.control(svc)) {
            ui.addAi("Kontrol AI sedang dimatikan. Nyalakan dulu di Home.")
            return
        }
        if (sg == null || whiteToMove != meWhite || !ChessUtil.same(sg.before, cur)) {
            ui.addAi("Belum ada saran yang pas untuk dijalankan, atau posisinya sudah berubah. Tunggu saran baru ya.")
            return
        }
        var mv = sg.best
        if (mv.length == 5) mv = mv.substring(0, 4) + "q"
        suggestion = null
        ui.addNote("Menjalankan langkah: " + ChessUtil.describe(sg.before, mv))
        if (!tapMove(mv)) ui.addAi("Tap ke layar gagal. Pastikan layanan aksesibilitas masih aktif.")
    }

    /** true = Vulpi yang main (gantiin kamu), false = kamu yang lanjut dan Vulpi kembali menganalisa. */
    fun switchTo(play: Boolean) {
        if (play && !Prefs.control(svc)) {
            ui.addAi("Kontrol AI sedang dimatikan, jadi aku nggak bisa gerakin bidak. Nyalakan dulu di Home.")
            return
        }
        if (play == playing) {
            ui.addNote(if (play) "Aku sudah yang main kok." else "Aku sudah dalam mode analisa.")
            return
        }
        switchReq = if (play) "play" else "analyze"
        ui.addNote("Berpindah mode...")
    }
}
