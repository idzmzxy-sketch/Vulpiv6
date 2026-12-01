package com.idzam.layarai

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.max

/** Otak utama: menerima pesan dari panel, memilih mode, menjalankan agen layar / diskusi / catur. */
class Agent(private val svc: AssistService) {
    class Snap(val bmp: Bitmap, val b64: String, val scale: Float, val w: Int, val h: Int)

    private class Reply(val say: String, val actions: List<JSONObject>, val done: Boolean, val mode: String)

    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var running = false
    @Volatile private var cancelled = false
    /** Riwayat percakapan bersama untuk semua mode (disimpan, jadi tidak lupa walau layanan dimulai ulang). */
    private val convo: MutableList<Pair<String, String>> = Prefs.convo(svc)
    val screen = Screen(svc)

    /** Ringkasan posisi/evaluasi catur terakhir, dipakai saat mengobrol dengan Stockfish. */
    @Volatile var chessCtx: String = ""
    /** Sesi catur yang sedang berjalan (untuk perintah hint, jalanin saran, gantiin aku). */
    @Volatile var activeChess: ChessGame? = null
    private val chatExec = Executors.newSingleThreadExecutor()

    fun isCancelled(): Boolean = cancelled

    @Synchronized
    fun convoHistory(): List<Pair<String, String>> = convo.toList()

    /** Catat satu giliran (pertanyaan pengguna dan jawaban akhir) ke riwayat bersama. */
    @Synchronized
    fun recordTurn(user: String, answer: String) {
        if (answer.isBlank()) return
        convo.add("user" to user.take(500))
        convo.add("assistant" to answer.take(700))
        while (convo.size > 16) {
            convo.removeAt(0)
            convo.removeAt(0)
        }
        Prefs.saveConvo(svc, convo)
    }
    fun isRunning(): Boolean = running

    private val agentSystem: String get() = """
Kamu adalah asisten AI yang melayang di atas layar HP Android milik pengguna. Panel "Vulpi" (krem hangat dengan maskot rubah, ada gelembung/chat) adalah milikmu sendiri, abaikan saja kalau terlihat di screenshot.
Setiap giliran kamu menerima: (1) screenshot layar (ada garis bantu merah tipis dengan angka koordinat tiap 150 piksel), (2) daftar elemen UI bernomor, (3) perintah pengguna.
""" + Ai.TONE + """


Balas SELALU dengan SATU objek JSON saja (tanpa markdown, tanpa teks lain):
{"say":"jawaban singkat untuk pengguna","actions":[],"done":true,"catat":[]}

"actions" (opsional, maksimal 5 per balasan) dijalankan otomatis di layar, berurutan:
{"type":"click","id":N}                       (PALING DISUKAI: klik elemen bernomor #N dari daftar UI, paling akurat)
{"type":"long_click","id":N}
{"type":"type","id":N,"text":"teks"}          (isi kolom teks #N; kalau id dihilangkan, isi kolom yang sedang fokus)
{"type":"enter"}                               (tombol enter/kirim di keyboard)
{"type":"scroll","dir":"down"}                 (down/up/left/right)
{"type":"tap","x":N,"y":N}                    (pakai koordinat HANYA kalau elemen tidak ada di daftar, misalnya gambar atau game)
{"type":"swipe","x1":N,"y1":N,"x2":N,"y2":N,"ms":350}
{"type":"back"}  {"type":"home"}  {"type":"recents"}
{"type":"open_app","package":"com.android.chrome"}
{"type":"wait","ms":1000}

Aturan:
- Koordinat memakai piksel pada screenshot yang dikirim (sama dengan koordinat di daftar UI).
- Kalau pengguna hanya bertanya, minta penjelasan, atau minta jawaban soal, cukup isi "say" dengan actions kosong dan done=true.
- Kalau aksi mengubah layar (klik, buka aplikasi, scroll), kirim aksi lalu done=false supaya kamu bisa memeriksa hasilnya di layar terbaru. Setelah yakin berhasil kirim actions kosong dan done=true. Kalau klik meleset, coba lagi dengan cara lain.
- Jangan melakukan hal berisiko (bayar, transfer, hapus data, kirim pesan ke orang lain, ubah pengaturan penting) kecuali pengguna jelas memintanya. Kalau ragu, tanya dulu dengan actions kosong.
- Sistem Vulpi sendiri meminta persetujuan pengguna untuk aksi tertentu sesuai pengaturannya, jadi kamu tidak perlu bertanya dua kali untuk itu. Jangan pernah mengetik kata sandi, PIN, kode OTP, atau data kartu: minta pengguna mengisinya sendiri.
- ${Brain.CATAT_RULE}
- Kamu punya ingatan: pakai ingatan dan riwayat percakapan di bawah supaya tidak lupa apa yang tadi dibahas.
- Jangan mengarang isi layar. Kalau layar tidak terbaca atau hitam (aplikasi memblokir screenshot), bilang apa adanya.
""".trimIndent()

    // ---------- pintu masuk dari panel ----------

    fun submit(text: String) {
        val ui = svc.ui
        val low = text.lowercase()

        // Berhenti kapan saja
        if (running && (Regex("\\b(stop|berhenti|setop)\\b").containsMatchIn(low) || Regex("^\\s*(cukup|udah|sudah)\\W*$").containsMatchIn(low))) {
            stop()
            return
        }

        // Ganti mode lewat pesan, mis. "ganti mode ke catur"
        val target = modeFromText(low)
        val switchIntent = Regex("^(tolong\\s+)?(ganti|ubah|pindah|switch|jadikan|aktifkan|ke)\\b.*\\bmode\\b|^mode\\s").containsMatchIn(low.trim())
        if (target != null && switchIntent) {
            if (running) stop()
            Prefs.setMode(svc, target)
            ui.refreshChips()
            ui.addNote("Mode sekarang: " + modeName(target))
            if (target == "catur") {
                ui.addAi("Mode catur aktif. Buka papan catur dan pastikan tidak ada yang menutupi. Ketik \"mulai\" supaya aku yang main, atau \"analisa permainan ini\" supaya aku cuma menilai langkahmu. Kamu juga bisa ngobrol sama aku di sini.")
            }
            return
        }

        // Ingatan dan pelatihan lewat pesan
        if (memoryCommand(text, low)) return

        // Pertanyaan cepat soal model / Stockfish
        if (Regex("(model apa|pakai model|model.*(dipakai|digunakan)|api apa|\\bai apa\\b)").containsMatchIn(low)) {
            launch { answerModels() }
            return
        }
        if (low.contains("stockfish") && low.length < 60 && Regex("(jalan|kerja|aktif|hidup|cek|tes|test|work|terpasang)").containsMatchIn(low)) {
            launch { answerStockfish() }
            return
        }

        // Mode catur: "mulai" = main, "analisa ..." = hanya menilai, selain itu = ngobrol dengan Stockfish
        if (Prefs.mode(svc) == "catur") {
            handleChess(text, low)
            return
        }

        if (running) {
            ui.addNote("Masih bekerja. Ketik \"stop\" atau tekan tombol stop kalau mau berhenti.")
            return
        }

        val mode = Prefs.mode(svc)
        launch {
            when (mode) {
                "catur" -> chessRun(text, false)
                "pikir" -> Discussion(svc, this).deepThink(text)
                "diskusi" -> Discussion(svc, this).discuss(text)
                else -> auto(text)
            }
        }
    }

    private fun isAnalysis(low: String): Boolean =
        Regex("(analisa|analisis|analyze|nilai permainan|review permainan)").containsMatchIn(low)

    /** Jalankan satu sesi catur (main atau analisa) dan catat sebagai sesi aktif selama berjalan. */
    private fun chessRun(text: String, analysis: Boolean) {
        val g = ChessGame(svc, this)
        activeChess = g
        try {
            if (analysis) g.analyze(text) else g.play(text)
        } finally {
            activeChess = null
        }
    }

    private val startRe = Regex(
        "^\\s*((ayo|yuk|oke|ok)\\s+)?(mulai|main|gas|start|lanjut)(\\s+(main|catur|lagi|dong|aja|yuk|sekarang|sebagai|jadi|hitam|putih))*\\s*\\W*$"
    )
    private val colorOnlyRe = Regex("^\\s*(hitam|putih)\\s*\\W*$")
    private val hintRe = Regex("(\\bhint\\b|petunjuk|bantu langkah|langkah apa|aku buntu|bingung)")
    private val execRe = Regex("(jalanin|jalankan|mainin|gerakin|eksekusi).{0,20}(langkah|saran|itu)|^(oke\\s+)?(jalanin|mainin)\\s+(aja|dong)")
    private val takeOverRe = Regex("(gantiin aku|gantikan aku|ambil alih|kamu aja yang main|kamu yang main|kamu lanjut|vulpi (yang )?(main|lanjut))")
    private val handBackRe = Regex("(aku (yang )?(lanjut|main)|biar aku (yang )?(main|lanjut)|kembali (ke )?analisa)")

    private fun handleChess(text: String, low: String) {
        val start = startRe.containsMatchIn(low) || colorOnlyRe.containsMatchIn(low)
        if (running) {
            val g = activeChess
            if (g != null) {
                when {
                    execRe.containsMatchIn(low) -> { g.playSuggestion(); return }
                    hintRe.containsMatchIn(low) -> { g.hint(); return }
                    takeOverRe.containsMatchIn(low) -> { g.switchTo(true); return }
                    handBackRe.containsMatchIn(low) -> { g.switchTo(false); return }
                }
            }
            chessChat(text)
            return
        }
        when {
            isAnalysis(low) -> launch { chessRun(text, true) }
            start -> launch { chessRun(text, false) }
            else -> chessChat(text)
        }
    }

    /** Ngobrol dengan "Stockfish" (kepribadian + konteks posisi terakhir). Berjalan di thread terpisah, jadi bisa saat permainan berlangsung. */
    private fun chessChat(text: String) {
        chatExec.execute {
            try {
                val api = Prefs.apiFor(svc, "umum")
                val ctx = if (chessCtx.isBlank()) {
                    "(Aku belum melihat papan. Kalau pengguna mau main atau dianalisa, ingatkan: ketik \"mulai\" untuk main, atau \"analisa permainan ini\" untuk dinilai.)"
                } else {
                    "(Konteks posisi terakhir: $chessCtx)"
                }
                val sys = "Kamu Vulpi, rubah mungil yang bermain catur memakai mesin Stockfish, sedang ngobrol dengan pengguna lewat panel melayang. " +
                    "Jangan bilang kamu model AI. Jawab singkat, maksimal 3 kalimat. " +
                    "Kalau ada konteks posisi dan evaluasi, jawab berdasarkan itu dan jangan mengarang langkah atau evaluasi di luar konteks. " + Ai.TONE +
                    Brain.extra(svc, text)
                val msgs = org.json.JSONArray()
                msgs.put(JSONObject().put("role", "system").put("content", sys))
                for ((r, t) in convoHistory()) msgs.put(JSONObject().put("role", r).put("content", t))
                msgs.put(JSONObject().put("role", "user").put("content", text + "\n\n" + ctx))
                val raw = Ai.chat(api, msgs, 300, 0.7).trim()
                if (raw.isNotBlank()) {
                    svc.ui.addAi(raw)
                    recordTurn(text, raw)
                }
            } catch (t: Throwable) {
                svc.ui.addNote("Gagal: " + (t.message ?: t.javaClass.simpleName))
            }
        }
    }

    private fun memoryCommand(text: String, low: String): Boolean {
        val ui = svc.ui
        val t = text.trim()
        val opts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

        val remember = Regex("^(tolong\\s+)?ingat(kan)?(\\s+(ya|bahwa|ini))?\\s*[:,]?\\s+(.{3,})$", opts).find(t)
        if (remember != null) {
            val note = remember.groupValues[5].trim()
            if (Regex("^(apa|siapa|kapan|dimana|di mana|nggak|gak|tidak|kah)\\b", RegexOption.IGNORE_CASE).containsMatchIn(note)) return false
            ui.addAi(if (Prefs.addMemory(svc, note)) "Oke, aku ingat: $note" else "Itu sudah ada di ingatanku.")
            return true
        }
        if (Regex("(apa (yang )?(kamu )?ingat|daftar ingatan|ingatanmu apa)").containsMatchIn(low)) {
            val list = Prefs.memories(svc)
            ui.addAi(if (list.isEmpty()) "Belum ada yang kuingat. Bilang \"ingat bahwa ...\" kalau mau aku mencatat sesuatu." else "Yang kuingat:\n" + list.joinToString("\n") { "- $it" })
            return true
        }
        val forget = Regex("^(tolong\\s+)?(lupakan|hapus ingatan(mu)?)\\b(.*)$", opts).find(t)
        if (forget != null) {
            val rest = forget.groupValues[4].trim().lowercase()
            if (rest.isEmpty() || rest.contains("semua")) {
                Prefs.saveMemories(svc, emptyList())
                ui.addAi("Semua ingatan sudah kuhapus.")
            } else {
                val list = Prefs.memories(svc)
                val keep = list.filter { !it.lowercase().contains(rest) }
                Prefs.saveMemories(svc, keep)
                ui.addAi(if (keep.size < list.size) "Sudah kulupakan " + (list.size - keep.size) + " catatan." else "Nggak ada ingatan yang cocok dengan itu.")
            }
            return true
        }
        val train = Regex("^(tolong\\s+)?latih(\\s+(dirimu|kamu|ai))?\\s*[:,]\\s*(.{5,})$", opts).find(t)
        if (train != null) {
            val list = Prefs.skills(svc)
            list.add(Skill("s" + System.currentTimeMillis(), "Latihan " + (list.size + 1), train.groupValues[4].trim(), "", "", true))
            Prefs.saveSkills(svc, list)
            ui.addAi("Sip, sudah kucatat sebagai skill baru dan langsung kupakai. Kamu bisa mengubahnya di menu Latih AI.")
            return true
        }
        val sample = Regex("^contoh tulisanku\\s*[:,]\\s*(.{10,})$", opts).find(t)
        if (sample != null) {
            val list = Prefs.skills(svc)
            var sk = list.firstOrNull { it.id == "gaya_menulis" }
            if (sk == null) {
                sk = Skill("gaya_menulis", "Gaya menulisku", "Tulis dengan gaya yang sama seperti contoh tulisan pengguna.", "", Skill.WRITE_TRIGGERS, true)
                list.add(sk)
            }
            sk.samples = (sk.samples + "\n---\n" + sample.groupValues[1].trim()).trim().takeLast(3000)
            Prefs.saveSkills(svc, list)
            ui.addAi("Contoh tulisanmu sudah kusimpan. Sekarang kalau kamu minta aku menulis, aku coba meniru gayamu.")
            return true
        }
        return false
    }

    private fun modeFromText(low: String): String? = when {
        low.contains("berpikir") || low.contains("pikir") || low.contains("mikir") -> "pikir"
        low.contains("diskusi") -> "diskusi"
        low.contains("catur") || low.contains("chess") -> "catur"
        Regex("\\bauto\\b|otomatis").containsMatchIn(low) -> "auto"
        else -> null
    }

    fun modeName(m: String): String = when (m) {
        "catur" -> "Catur"
        "pikir" -> "Berpikir keras"
        "diskusi" -> "Berdiskusi"
        else -> "Auto"
    }

    fun stop() {
        cancelled = true
        svc.stopSpeaking()
        svc.ui.addNote("Menghentikan...")
    }

    private fun answerModels() {
        val ui = svc.ui
        val list = Prefs.activeApis(svc)
        if (list.isEmpty()) {
            ui.addAi("Belum ada AI yang aktif nih. Buka menu API di aplikasi, isi kunci OpenRouter dulu ya.")
            return
        }
        val sb = StringBuilder("Mode sekarang: ").append(modeName(Prefs.mode(svc))).append(".\n")
        for (a in list) {
            sb.append(ApiCfg.roleName(a.role)).append(": ").append(a.model).append("\n")
        }
        sb.append("\nCatur dihitung pakai Stockfish, bukan model AI.")
        ui.addAi(sb.toString().trimEnd())
    }

    private fun answerStockfish() {
        val ui = svc.ui
        ui.setStatus("Mengetes Stockfish...")
        val r = svc.engine.selfTest()
        ui.setStatus(null)
        ui.addAi(r)
    }

    private fun launch(block: () -> Unit) {
        if (running) {
            svc.ui.addNote("Masih bekerja. Ketik \"stop\" kalau mau membatalkan.")
            return
        }
        running = true
        cancelled = false
        svc.ui.setBusy(true)
        exec.execute {
            try {
                block()
            } catch (t: Throwable) {
                svc.ui.addNote("Gagal: " + (t.message ?: t.javaClass.simpleName))
            } finally {
                running = false
                svc.ui.setStatus(null)
                svc.ui.ghost(false)
                svc.ui.setBusy(false)
            }
        }
    }

    // ---------- screenshot ----------

    /** Screenshot mentah. hide = sembunyikan panel sebentar (dipakai jarang, karena bikin berkedip). */
    fun capture(hide: Boolean): Bitmap? {
        val ui = svc.ui
        if (hide) {
            ui.hide(true)
            Thread.sleep(220)
        }
        try {
            return screen.capture()
        } finally {
            if (hide) ui.hide(false)
        }
    }

    private fun drawRuler(src: Bitmap, step: Int): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(bmp)
        val line = Paint()
        line.color = 0x55FF3355
        line.strokeWidth = 1f
        val txt = Paint(Paint.ANTI_ALIAS_FLAG)
        txt.color = 0xFFFFFF00.toInt()
        txt.textSize = max(14f, bmp.width / 55f)
        txt.setShadowLayer(3f, 0f, 0f, 0xFF000000.toInt())
        var x = step
        while (x < bmp.width) {
            cv.drawLine(x.toFloat(), 0f, x.toFloat(), bmp.height.toFloat(), line)
            cv.drawText(x.toString(), x + 3f, txt.textSize, txt)
            x += step
        }
        var y = step
        while (y < bmp.height) {
            cv.drawLine(0f, y.toFloat(), bmp.width.toFloat(), y.toFloat(), line)
            cv.drawText(y.toString(), 3f, y - 3f, txt)
            y += step
        }
        return bmp
    }

    /** Screenshot siap kirim ke AI. ruler = tambah garis bantu koordinat. */
    fun snapshot(maxSide: Int, ruler: Boolean): Snap? {
        val bmp = capture(false) ?: return null
        val longest = max(bmp.width, bmp.height)
        val k = if (longest > maxSide) maxSide.toFloat() / longest else 1f
        val sw = max(1, (bmp.width * k).toInt())
        val sh = max(1, (bmp.height * k).toInt())
        var scaled = if (k < 1f) Bitmap.createScaledBitmap(bmp, sw, sh, true) else bmp
        if (ruler) {
            val withRuler = drawRuler(scaled, 150)
            if (scaled !== bmp) scaled.recycle()
            scaled = withRuler
        }
        val bos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, bos)
        if (scaled !== bmp) scaled.recycle()
        val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        return Snap(bmp, b64, bmp.width.toFloat() / sw, sw, sh)
    }

    // ---------- mode Auto: pilih AI yang paling cocok ----------

    fun needsScreenWords(low: String): Boolean = Regex(
        "(layar|screenshot|yang ada di|ini apa|itu apa|klik|tekan|ketuk|buka |ketik|scroll|geser|kirim ke|cari di|soal ini|jawab soal|gambar ini|foto ini|di sini|aplikasi ini)"
    ).containsMatchIn(low)

    private fun classify(text: String): String {
        val low = text.lowercase()
        if (Regex("(catur|chess|skak|stockfish)").containsMatchIn(low) && Regex("(main|mulai|bantu|lawan|langkah|analisa|analisis|posisi)").containsMatchIn(low)) return "catur"
        if (isAnalysis(low) && low.contains("permainan")) return "catur"
        if (needsScreenWords(low)) return "layar"
        if (Regex("(hitung|berapa|persamaan|integral|turunan|matriks|buktikan|logika|probabilitas|rumus|algoritma|debug|kode|coding|program)").containsMatchIn(low)) return "hitung"
        if (Regex("(puisi|cerita|ide |ide-ide|caption|slogan|nama untuk|lirik|kreatif|buatkan|karangan|pantun|naskah)").containsMatchIn(low)) return "kreatif"
        // Tidak jelas: tanya AI Serba tahu untuk menggolongkan (murah, hanya teks).
        return try {
            val api = Prefs.apiFor(svc, "umum")
            val m = org.json.JSONArray()
                .put(JSONObject().put("role", "system").put("content",
                    "Golongkan permintaan pengguna. Balas HANYA JSON: {\"kategori\":\"layar|hitung|kreatif|umum\"}. " +
                        "layar = perlu melihat atau mengendalikan layar HP; hitung = hitungan, logika, sains, kode; kreatif = menulis atau ide; umum = pengetahuan atau obrolan biasa."))
                .put(JSONObject().put("role", "user").put("content", text))
            val j = Ai.jsonOf(Ai.chat(api, m, 40, 0.0))
            val k = j?.optString("kategori", "umum") ?: "umum"
            if (k in listOf("layar", "hitung", "kreatif", "umum")) k else "umum"
        } catch (_: Throwable) {
            "umum"
        }
    }

    private fun auto(text: String) {
        val ui = svc.ui
        ui.setStatus("Memilih AI yang cocok...")
        val cat = classify(text)
        if (cancelled) return
        ui.setStatus(null)
        when (cat) {
            "catur" -> {
                ui.addNote("Auto: catur dengan Stockfish")
                chessRun(text, isAnalysis(text.lowercase()))
            }
            "layar" -> chat(text)
            "hitung" -> Discussion(svc, this).deepThink(text)
            "kreatif" -> Discussion(svc, this).solo(text, "kreatif")
            else -> Discussion(svc, this).solo(text, "umum")
        }
    }

    // ---------- agen layar ----------

    private fun chat(userText: String) {
        val said = StringBuilder()
        try {
            chatLoop(userText, said)
        } finally {
            if (said.isNotBlank()) recordTurn(userText, said.toString().trim())
        }
    }

    private fun chatLoop(userText: String, said: StringBuilder) {
        val local = ArrayList<Pair<String, String>>()
        val ui = svc.ui
        var stepText = userText
        for (step in 0 until 8) {
            if (cancelled) return
            ui.setStatus(if (step == 0) "Melihat layar..." else "Memeriksa hasilnya...")
            val snap = snapshot(1280, true)
            val scale = snap?.scale ?: 1f
            val info = if (snap != null) "Screenshot ${snap.w}x${snap.h} px." else "Screenshot tidak tersedia (layar aman atau terblokir)."
            val full = "$info\n${screen.dump(scale)}\nPerintah: $stepText"
            ui.setStatus("Berpikir...")
            val screenAi = Prefs.apiFor(svc, "layar")
            if (step == 0) ui.addNote("Auto: " + ApiCfg.roleName(screenAi.role) + " (" + screenAi.model + ")")
            val raw = Ai.chatWithImage(screenAi, agentSystem + Brain.extra(svc, userText), convoHistory() + local, full, snap?.b64, 900, 0.3)
            if (cancelled) return
            val rep = parse(raw)
            local.add("user" to stepText)
            local.add("assistant" to raw.take(800))
            Brain.learnFromJson(svc, Ai.jsonOf(raw))
            ui.setStatus(null)

            if (rep.say.isNotBlank()) {
                said.append(rep.say).append(' ')
                ui.addAi(rep.say)
                if (svc.willSpeak()) svc.speak(rep.say)
            }
            if (rep.actions.isEmpty()) return
            if (!Prefs.control(svc)) {
                ui.addNote("Kontrol AI dimatikan, aksi tidak dijalankan.")
                return
            }
            if (!runActions(rep.actions.take(5), scale)) return
            if (rep.done) return
            stepText = "Aksi sudah dijalankan. Lihat layar terbaru dan periksa apakah berhasil. Kalau tugas sudah selesai, kirim actions kosong dan done=true."
            Thread.sleep(700)
        }
        ui.addNote("Batas langkah per perintah tercapai. Kirim perintah lanjutan kalau masih perlu.")
    }

    private fun parse(raw: String): Reply {
        val j = Ai.jsonOf(raw)
        if (j != null) {
            val arr = j.optJSONArray("actions")
            val acts = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    if (o != null) acts.add(o)
                }
            }
            return Reply(j.optString("say", ""), acts, j.optBoolean("done", acts.isEmpty()), j.optString("mode", "auto"))
        }
        return Reply(raw.trim(), emptyList(), true, "auto")
    }

    /** Jalankan aksi. Mengembalikan false kalau pengguna menolak persetujuan. */
    private fun runActions(acts: List<JSONObject>, scale: Float): Boolean {
        val ui = svc.ui
        // Persetujuan sesuai level konfirmasi. Pembayaran selalu ditanyakan di semua level.
        val level = Confirm.level(svc)
        val need = ArrayList<String>()
        for (a in acts) {
            val ty = a.optString("type")
            val nid = a.optInt("id", -1)
            val label = if (ty == "open_app") a.optString("package") else if (nid >= 0) screen.labelOf(nid) else ""
            val why = Confirm.reason(level, ty, label)
            if (why != null) need.add(why)
        }
        if (need.isNotEmpty()) {
            ui.setStatus("Menunggu persetujuanmu...")
            val approved = ui.confirm("Boleh aku lanjutkan? Aku mau " + need.joinToString(", ").take(200) + ".")
            ui.setStatus(null)
            if (!approved) {
                ui.addNote("Dibatalkan, aksi tidak dijalankan.")
                return false
            }
        }
        ui.ghost(true)
        try {
            Thread.sleep(120)
            for (a in acts) {
                if (cancelled) break
                val t = a.optString("type")
                val id = a.optInt("id", -1)
                val x = (a.optDouble("x", 0.0) * scale).toFloat()
                val y = (a.optDouble("y", 0.0) * scale).toFloat()
                if (t == "type" && screen.isSecretTarget(id)) {
                    ui.addAi("Itu kolom kata sandi, PIN, atau kode rahasia, jadi aku nggak mau mengetikkannya. Isi sendiri ya, nanti aku lanjutkan.")
                    break
                }
                val ok: Boolean = when (t) {
                    "click" -> screen.clickNode(id)
                    "long_click" -> screen.longClickNode(id)
                    "tap" -> screen.tap(x, y)
                    "long_press" -> screen.tap(x, y, 800L)
                    "swipe" -> screen.swipe(
                        (a.optDouble("x1", 0.0) * scale).toFloat(),
                        (a.optDouble("y1", 0.0) * scale).toFloat(),
                        (a.optDouble("x2", 0.0) * scale).toFloat(),
                        (a.optDouble("y2", 0.0) * scale).toFloat(),
                        a.optLong("ms", 350L)
                    )
                    "scroll" -> screen.scroll(a.optString("dir", "down"))
                    "type" -> screen.typeText(a.optString("text"), id)
                    "enter" -> screen.pressEnter()
                    "back" -> screen.global(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> screen.global(AccessibilityService.GLOBAL_ACTION_HOME)
                    "recents" -> screen.global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    "open_app" -> screen.openApp(a.optString("package"))
                    "wait" -> {
                        Thread.sleep(a.optLong("ms", 1000L).coerceIn(100L, 5000L))
                        true
                    }
                    else -> false
                }
                val desc = when {
                    id >= 0 -> "$t #$id"
                    a.has("x") -> "$t (${a.optInt("x")},${a.optInt("y")})"
                    else -> t
                }
                ui.addNote((if (ok) "Aksi: " else "Gagal: ") + desc)
                if (!ok && (t == "click" || t == "type" || t == "long_click")) break
                Thread.sleep(550)
            }
        } finally {
            ui.ghost(false)
        }
        return true
    }
}
