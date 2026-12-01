package com.idzam.layarai

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Jawaban berbasis peran:
 *  - solo: satu AI sesuai perannya (Auto), kalau kurang yakin tanya AI lain, lalu tanya pengguna.
 *  - deepThink: AI Pemikir keras menjawab lalu memeriksa ulang.
 *  - discuss: semua AI aktif berdiskusi (ronde 1, saling menanggapi, lalu dirangkum AI Serba tahu).
 */
class Discussion(private val svc: AssistService, private val agent: Agent) {
    private class Out(
        val thought: String,
        val answer: String,
        val error: String?,
        val yakin: Int,
        val tanya: String
    )

    private class Ctx(val text: String, val b64: String?)

    /** Ingatan dan skill untuk pertanyaan yang sedang dikerjakan. */
    private var memText = ""
    private var curQ = ""

    private val jsonRule = "Balas HANYA JSON valid tanpa markdown: " +
        "{\"pikiran\":\"proses berpikirmu, ringkas tapi jelas\",\"jawaban\":\"jawaban untuk pengguna\"," +
        "\"yakin\":angka 0-100 seberapa yakin kamu,\"tanya\":\"satu pertanyaan singkat ke pengguna kalau infonya kurang, kalau tidak, kosongkan\"," +
        "\"catat\":[]}. " + Brain.CATAT_RULE + " Kamu punya riwayat percakapan: pakai supaya tidak lupa apa yang tadi dibahas."

    private fun begin(question: String) {
        curQ = question
        memText = Brain.extra(svc, question)
    }

    private fun context(attach: Boolean): Ctx {
        if (!attach) return Ctx("", null)
        val snap = agent.snapshot(1280, false)
        val dump = agent.screen.dump(snap?.scale ?: 1f).take(2500)
        val info = if (snap != null) "Screenshot layar HP pengguna terlampir. " else "Screenshot tidak tersedia. "
        return Ctx("(Konteks: ${info}Kalau pertanyaan terkait layar, pakai ini. Panel Vulpi di screenshot abaikan.)\n$dump", snap?.b64)
    }

    private fun ask(api: ApiCfg, system: String, ctx: Ctx, text: String, maxTokens: Int): Out {
        val full = if (ctx.text.isEmpty()) text else text + "\n\n" + ctx.text
        val raw = Ai.chatWithImage(api, system, agent.convoHistory(), full, ctx.b64, maxTokens, 0.4)
        val j = Ai.jsonOf(raw)
        Brain.learnFromJson(svc, j)
        return if (j != null) {
            Out(j.optString("pikiran", "").trim(), j.optString("jawaban", "").trim(), null, j.optInt("yakin", -1), j.optString("tanya", "").trim())
        } else {
            Out("", raw.trim(), null, -1, "")
        }
    }

    private fun personaSys(api: ApiCfg, extra: String): String =
        "Kamu \"${api.name}\" dengan peran ${ApiCfg.roleName(api.role)}. Kepribadianmu: ${api.persona}\n" +
            Ai.TONE + "\n" + extra + "\n" + jsonRule + memText

    private fun show(api: ApiCfg, tag: String, o: Out) {
        val color = ApiCfg.roleColor(api.role)
        if (o.error != null) {
            svc.ui.addThought(api.name, tag, color, "Gagal: " + o.error, "Gagal: " + o.error)
            return
        }
        val preview = if (o.thought.isNotBlank()) o.thought else o.answer
        val sb = StringBuilder()
        if (o.thought.isNotBlank()) sb.append("Pikiran:\n").append(o.thought).append("\n\n")
        sb.append("Jawaban:\n").append(o.answer)
        if (o.yakin >= 0) sb.append("\n\nKeyakinan: ").append(o.yakin).append("%")
        svc.ui.addThought(api.name, tag + " - " + api.model, color, preview, sb.toString())
    }

    private fun finish(text: String) {
        svc.ui.setStatus(null)
        agent.recordTurn(curQ, text)
        svc.ui.addAi(text)
        if (Prefs.tts(svc)) svc.speak(text)
    }

    private fun unsure(o: Out): Boolean = o.yakin in 0..54

    /** AI lain untuk pendapat kedua (bukan yang sama). */
    private fun pickOther(api: ApiCfg): ApiCfg? {
        val all = Prefs.activeApis(svc).filter { it.id != api.id }
        if (all.isEmpty()) return null
        val prefer = when (api.role) {
            "pikir" -> "umum"
            "umum" -> "pikir"
            else -> "umum"
        }
        return all.firstOrNull { it.role == prefer } ?: all[0]
    }

    /** Jawaban akhir: kalau kurang yakin, tanya AI lain; kalau masih ragu, tanya pengguna. */
    private fun resolve(question: String, ctx: Ctx, api: ApiCfg, first: Out) {
        val ui = svc.ui
        if (!unsure(first)) {
            finish(first.answer.ifBlank { "Aku belum dapat jawaban yang jelas. Coba tanya lagi dengan lebih detail ya." })
            return
        }
        val other = pickOther(api)
        if (other == null) {
            askUserOrCaveat(first, first)
            return
        }
        ui.addNote("Aku kurang yakin, tanya ${other.name} dulu...")
        ui.setStatus("Minta pendapat kedua...")
        val q = "Pertanyaan pengguna: $question\n\nJawaban AI lain (keyakinannya rendah):\n${first.answer}\n\n" +
            "Periksa jawaban itu. Perbaiki kalau salah, lalu beri jawaban terbaikmu."
        val second = try {
            ask(other, personaSys(other, "Kamu dimintai pendapat kedua."), ctx, q, 1400)
        } catch (t: Throwable) {
            Out("", "", t.message ?: t.javaClass.simpleName, -1, "")
        }
        if (agent.isCancelled()) return
        show(other, "Pendapat kedua", second)
        if (second.error == null && second.answer.isNotBlank() && !unsure(second)) {
            finish(second.answer)
        } else {
            askUserOrCaveat(if (second.answer.isNotBlank()) second else first, first)
        }
    }

    private fun askUserOrCaveat(best: Out, first: Out) {
        val ask = best.tanya.ifBlank { first.tanya }
        val body = best.answer.ifBlank { first.answer }
        svc.ui.setStatus(null)
        if (ask.isNotBlank()) {
            val msg = (if (body.isNotBlank()) body + "\n\n" else "") + "Aku masih kurang yakin. " + ask
            agent.recordTurn(curQ, msg)
            svc.ui.addAi(msg)
        } else {
            finish((if (body.isNotBlank()) body + "\n\n" else "") + "Catatan: aku kurang yakin soal ini. Kasih detail tambahan kalau mau aku coba lagi.")
        }
    }

    // ---------- Auto: satu AI sesuai peran ----------

    fun solo(question: String, role: String) {
        begin(question)
        val ui = svc.ui
        val api = Prefs.apiFor(svc, role)
        ui.addNote("Auto: " + ApiCfg.roleName(api.role) + " (" + api.model + ")")
        ui.setStatus("Menjawab...")
        val ctx = context(agent.needsScreenWords(question.lowercase()))
        if (agent.isCancelled()) return
        val first = ask(api, personaSys(api, "Jawab pertanyaan pengguna dengan baik."), ctx, question, 1400)
        if (agent.isCancelled()) return
        show(api, "Jawaban", first)
        resolve(question, ctx, api, first)
    }

    // ---------- berpikir keras ----------

    fun deepThink(question: String) {
        begin(question)
        val ui = svc.ui
        val api = Prefs.apiFor(svc, "pikir")
        ui.addNote("Berpikir keras: " + api.name + " (" + api.model + ")")
        ui.setStatus("Berpikir keras...")
        val ctx = context(agent.needsScreenWords(question.lowercase()))
        if (agent.isCancelled()) return
        val sys = personaSys(api, "Kerjakan langkah demi langkah, cek hitungan dan logika, jangan menebak.")
        val r1 = ask(api, sys, ctx, question, 2000)
        if (agent.isCancelled()) return
        show(api, "Pemikiran awal", r1)

        ui.setStatus("Memeriksa ulang jawaban...")
        val checkQ = "Pertanyaan: $question\n\nPemikiran awal:\n${r1.thought}\n\nJawaban awal:\n${r1.answer}\n\n" +
            "Periksa ulang dengan teliti. Cari kesalahan hitungan, logika, atau fakta. Perbaiki kalau ada yang salah, lalu beri jawaban final."
        val r2 = ask(api, sys, ctx, checkQ, 2000)
        if (agent.isCancelled()) return
        show(api, "Pemeriksaan", r2)
        val best = if (r2.answer.isNotBlank()) r2 else r1
        resolve(question, ctx, api, best)
    }

    // ---------- berdiskusi ----------

    private fun parallel(apis: List<ApiCfg>, tag: String, job: (Int, ApiCfg) -> Out): List<Out> {
        val results = arrayOfNulls<Out>(apis.size)
        val latch = CountDownLatch(apis.size)
        for ((i, api) in apis.withIndex()) {
            Thread {
                val o = try {
                    job(i, api)
                } catch (t: Throwable) {
                    Out("", "", t.message ?: t.javaClass.simpleName, -1, "")
                }
                results[i] = o
                show(api, tag, o)
                latch.countDown()
            }.start()
        }
        latch.await(200, TimeUnit.SECONDS)
        return apis.indices.map { results[it] ?: Out("", "", "waktu habis", -1, "") }
    }

    fun discuss(question: String) {
        begin(question)
        val ui = svc.ui
        val order = ApiCfg.ROLES
        val apis = Prefs.activeApis(svc).sortedBy { val i = order.indexOf(it.role); if (i < 0) 99 else i }
        if (apis.isEmpty()) throw IllegalStateException("Belum ada AI yang aktif. Buka menu API lalu isi kunci OpenRouter.")
        if (apis.size < 2) {
            ui.addNote("Diskusi butuh minimal 2 AI aktif. Sementara aku pakai mode berpikir keras.")
            deepThink(question)
            return
        }
        ui.setStatus("Menyiapkan diskusi...")
        val ctx = context(agent.needsScreenWords(question.lowercase()))
        if (agent.isCancelled()) return

        ui.addNote("Lagi berdiskusi: " + apis.joinToString(", ") { it.name })
        ui.setStatus("Ronde 1: tiap AI menjawab dari perannya...")
        val r1 = parallel(apis, "Ronde 1") { _, api ->
            ask(api, personaSys(api, "Jawab dari sudut pandang perannya."), ctx, question, 1400)
        }
        if (agent.isCancelled()) return
        val ok1 = r1.filter { it.error == null && it.answer.isNotBlank() }
        if (ok1.isEmpty()) {
            ui.setStatus(null)
            ui.addNote("Semua AI gagal menjawab. Cek kunci OpenRouter, model, dan batas pemakaian gratis.")
            return
        }

        var last: List<Out> = r1
        if (ok1.size >= 2) {
            ui.setStatus("Ronde 2: saling menanggapi...")
            val r2 = parallel(apis, "Ronde 2") { i, api ->
                val mine = r1[i]
                if (mine.error != null || mine.answer.isBlank()) throw IllegalStateException("tidak ikut ronde 2")
                val others = StringBuilder()
                for ((j, o) in r1.withIndex()) {
                    if (j == i || o.error != null || o.answer.isBlank()) continue
                    others.append("[").append(apis[j].name).append(" - ").append(ApiCfg.roleName(apis[j].role)).append("]\n").append(o.answer).append("\n\n")
                }
                val q = "Pertanyaan pengguna: $question\n\nJawabanmu tadi:\n${mine.answer}\n\nJawaban AI lain:\n$others" +
                    "Tanggapi: mana yang kamu setujui, mana yang menurutmu salah atau kurang, lalu beri jawaban akhirmu (boleh berubah pikiran kalau mereka benar)."
                ask(api, personaSys(api, "Ini ronde diskusi kedua. Bersikaplah jujur dan kritis."), ctx, q, 1400)
            }
            if (agent.isCancelled()) return
            last = apis.indices.map { i -> if (r2[i].error == null && r2[i].answer.isNotBlank()) r2[i] else r1[i] }
        }

        ui.setStatus("Moderator merangkum hasil diskusi...")
        val moderator = Prefs.apiFor(svc, "umum")
        val sb = StringBuilder("Pertanyaan pengguna: ").append(question).append("\n\nHasil diskusi tiap AI:\n")
        for ((i, o) in last.withIndex()) {
            if (o.error != null || o.answer.isBlank()) continue
            sb.append("[").append(apis[i].name).append(" - ").append(ApiCfg.roleName(apis[i].role)).append("]\n").append(o.answer).append("\n\n")
        }
        val modSys = personaSys(
            moderator,
            "Kamu moderator diskusi antar AI. Kelola hasil diskusi jadi SATU jawaban akhir terbaik untuk pengguna. " +
                "Kalau AI berbeda pendapat, pilih yang paling benar dan jelaskan singkat kenapa. Jangan ceritakan proses diskusi panjang-panjang, langsung ke jawabannya."
        )
        val fin = try {
            ask(moderator, modSys, ctx, sb.toString(), 1600)
        } catch (t: Throwable) {
            val fallback = last.firstOrNull { it.error == null && it.answer.isNotBlank() }?.answer ?: ""
            Out("", fallback, t.message ?: t.javaClass.simpleName, -1, "")
        }
        if (agent.isCancelled()) return
        show(moderator, "Moderator", fin)
        val answer = if (fin.answer.isNotBlank()) fin.answer else (last.firstOrNull { it.error == null && it.answer.isNotBlank() }?.answer ?: "")
        resolve(question, ctx, moderator, Out(fin.thought, answer, null, fin.yakin, fin.tanya))
    }
}
