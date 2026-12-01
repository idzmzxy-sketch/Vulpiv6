package com.idzam.layarai

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** Pembungkus Stockfish (UCI) yang dijalankan sebagai proses dari nativeLibraryDir/libstockfish.so. */
class Engine(private val ctx: Context) {
    class Result(val best: String, val score: String, val pv: List<String>, val depth: Int, val cp: Int = 0)

    private var proc: Process? = null
    private var writer: BufferedWriter? = null
    private var queue = LinkedBlockingQueue<String>()
    @Volatile var engineName: String = ""
    /** Pengaturan kekuatan yang terakhir dikirim ke proses yang sedang hidup ("" = belum). */
    private var applied = ""

    private fun binary(): File = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")

    fun available(): Boolean = binary().exists()

    private fun send(s: String) {
        try {
            writer?.write(s)
            writer?.write("\n")
            writer?.flush()
        } catch (_: Exception) {
        }
    }

    private fun waitFor(q: LinkedBlockingQueue<String>, token: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            val rem = end - System.currentTimeMillis()
            if (rem <= 0) return false
            val l = q.poll(rem, TimeUnit.MILLISECONDS) ?: return false
            if (l == "<EOF>") return false
            if (l.startsWith("id name ")) engineName = l.substring(8).trim()
            if (l.startsWith(token)) return true
        }
    }

    private fun kill() {
        try { proc?.destroyForcibly() } catch (_: Exception) {}
        proc = null
        writer = null
    }

    private fun spawn(): Boolean {
        kill()
        applied = ""
        val f = binary()
        if (!f.exists()) return false
        try {
            f.setExecutable(true)
        } catch (_: Exception) {
        }
        try {
            val p = ProcessBuilder(f.absolutePath).redirectErrorStream(true).start()
            val q = LinkedBlockingQueue<String>()
            queue = q
            proc = p
            writer = p.outputStream.bufferedWriter()
            val t = Thread {
                try {
                    p.inputStream.bufferedReader().forEachLine { q.put(it) }
                } catch (_: Exception) {
                }
                q.put("<EOF>")
            }
            t.isDaemon = true
            t.start()
            send("uci")
            if (!waitFor(q, "uciok", 10000)) {
                kill()
                return false
            }
            val threads = min(4, max(1, Runtime.getRuntime().availableProcessors() / 2))
            send("setoption name Threads value $threads")
            send("setoption name Hash value 64")
            send("isready")
            waitFor(q, "readyok", 10000)
            return true
        } catch (_: Exception) {
            kill()
            return false
        }
    }

    /** Atur kekuatan: null atau penuh = Skill Level 20 tanpa batas. Hanya dikirim kalau berubah. */
    private fun applyStrength(s: Strength.Setting?, q: LinkedBlockingQueue<String>) {
        val full = s == null || s.full
        val key = if (full) "full" else s!!.skill.toString() + "/" + s.elo
        if (key == applied) return
        if (full) {
            send("setoption name UCI_LimitStrength value false")
            send("setoption name Skill Level value 20")
        } else if (s!!.elo > 0) {
            send("setoption name Skill Level value 20")
            send("setoption name UCI_Elo value " + s.elo)
            send("setoption name UCI_LimitStrength value true")
        } else {
            send("setoption name UCI_LimitStrength value false")
            send("setoption name Skill Level value " + s.skill)
        }
        send("isready")
        if (waitFor(q, "readyok", 5000)) applied = key
    }

    /** strength = null berarti kekuatan penuh (dipakai analisa dan review). */
    @Synchronized
    fun analyze(fen: String, ms: Int, strength: Strength.Setting? = null): Result? {
        if (proc?.isAlive != true && !spawn()) return null
        val q = queue
        q.clear()
        applyStrength(strength, q)
        send("position fen $fen")
        send("go movetime $ms")
        var best: String? = null
        var score = ""
        var pv: List<String> = emptyList()
        var depth = 0
        var scoreCp = 0
        var deadline = System.currentTimeMillis() + ms + 7000
        var stopped = false
        while (best == null) {
            val now = System.currentTimeMillis()
            if (now > deadline) {
                if (stopped) break
                send("stop")
                stopped = true
                deadline = now + 3000
                continue
            }
            val l = q.poll(300, TimeUnit.MILLISECONDS) ?: continue
            if (l == "<EOF>" || l.contains("CRITICAL ERROR")) {
                kill()
                return null
            }
            if (l.startsWith("info") && l.contains(" pv ")) {
                val tk = l.split(" ")
                val si = tk.indexOf("score")
                if (si >= 0 && si + 2 < tk.size) {
                    score = tk[si + 1] + " " + tk[si + 2]
                    val v = tk[si + 2].toIntOrNull() ?: 0
                    scoreCp = if (tk[si + 1] == "mate") (if (v > 0) 100000 - v * 100 else -100000 - v * 100) else v
                }
                val pi = tk.indexOf("pv")
                if (pi >= 0) pv = tk.subList(pi + 1, tk.size).toList()
                val di = tk.indexOf("depth")
                if (di >= 0 && di + 1 < tk.size) depth = tk[di + 1].toIntOrNull() ?: depth
            } else if (l.startsWith("bestmove")) {
                best = l.split(" ").getOrNull(1)
            }
        }
        if (best == null) {
            kill()
            return null
        }
        return Result(best, formatScore(score), pv, depth, scoreCp)
    }

    private fun formatScore(s: String): String {
        val t = s.split(" ")
        if (t.size < 2) return "Evaluasi: -"
        val v = t[1].toIntOrNull() ?: return "Evaluasi: -"
        return if (t[0] == "mate") {
            when {
                v > 0 -> "Evaluasi: kamu bisa skakmat dalam $v langkah"
                v < 0 -> "Evaluasi: waspada, lawan bisa skakmat dalam ${-v} langkah"
                else -> "Evaluasi: skakmat"
            }
        } else {
            "Evaluasi: " + String.format(Locale.US, "%+.2f", v / 100.0) + " (plus = menguntungkan kamu)"
        }
    }

    /** Tes cepat: apakah Stockfish benar-benar jalan dan bisa menghitung. */
    fun selfTest(): String {
        if (!available()) return "Binary Stockfish tidak ada di APK ini. Cek langkah \"Unduh Stockfish\" di GitHub Actions."
        val t0 = System.currentTimeMillis()
        val r = analyze("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", 400)
            ?: return "Binary Stockfish ada, tapi gagal dijalankan di HP ini."
        val ms = System.currentTimeMillis() - t0
        val nm = if (engineName.isNotBlank()) engineName else "engine UCI"
        return "Stockfish jalan ($nm). Langkah tes: ${r.best}, kedalaman ${r.depth}, ${ms} ms."
    }

    fun shutdown() {
        send("quit")
        kill()
    }
}
