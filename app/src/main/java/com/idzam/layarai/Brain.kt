package com.idzam.layarai

import android.content.Context
import org.json.JSONObject

/** Satu skill hasil latihan: instruksi tambahan, contoh tulisan, dan kata pemicu. */
class Skill(
    val id: String,
    var name: String,
    var instruction: String,
    var samples: String,
    var triggers: String,
    var enabled: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("instruction", instruction)
        .put("samples", samples).put("triggers", triggers).put("enabled", enabled)

    companion object {
        const val WRITE_TRIGGERS = "tulis,tugas,esai,caption,pesan,balas,surat,artikel,postingan,komentar,cerita,laporan"

        fun fromJson(o: JSONObject): Skill = Skill(
            o.optString("id", "s" + System.nanoTime()),
            o.optString("name", "Skill"),
            o.optString("instruction", ""),
            o.optString("samples", ""),
            o.optString("triggers", ""),
            o.optBoolean("enabled", true)
        )

        fun blank(): Skill = Skill("s" + System.currentTimeMillis(), "Skill baru", "", "", "", true)

        fun defaults(): List<Skill> = listOf(
            Skill(
                "joki_tulis", "Joki tulis",
                "Kalau pengguna minta dibuatkan tulisan atas namanya (tugas, esai, pesan, caption, balasan, komentar, surat), " +
                    "tulis langsung hasil jadinya dari sudut pandang pengguna (pakai \"aku\"), siap disalin, tanpa basa-basi pembuka atau penutup. " +
                    "Tiru gaya dari contoh tulisan pengguna kalau ada. Kalau pengguna minta, ketik hasilnya langsung ke kolom teks di layar.",
                "", WRITE_TRIGGERS, true
            )
        )
    }
}

/** Menyusun konteks tambahan untuk setiap panggilan AI: ingatan, dan skill yang cocok dengan pertanyaan. */
object Brain {
    /** Aturan agar AI mencatat fakta penting tanpa panggilan tambahan. */
    const val CATAT_RULE = "Kalau pengguna menyebut fakta pribadi atau kebiasaan yang penting diingat lama (nama, pekerjaan, tujuan, preferensi), " +
        "isi \"catat\" dengan larik kalimat pendek. Kalau tidak ada, isi []."

    fun extra(ctx: Context, question: String): String {
        val sb = StringBuilder()
        val notes = Prefs.memories(ctx)
        if (notes.isNotEmpty()) {
            sb.append("\nIngatan tentang pengguna (pakai kalau relevan, jangan diumumkan):\n")
            for (n in notes.takeLast(40)) sb.append("- ").append(n).append("\n")
        }
        val low = question.lowercase()
        var used = 0
        for (s in Prefs.skills(ctx)) {
            if (!s.enabled || s.instruction.isBlank()) continue
            val trig = s.triggers.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (trig.isNotEmpty() && trig.none { low.contains(it) }) continue
            if (used >= 3) break
            used++
            sb.append("\nSkill \"").append(s.name).append("\": ").append(s.instruction.take(700)).append("\n")
            if (s.samples.isNotBlank()) {
                sb.append("Contoh tulisan pengguna (tiru gayanya):\n").append(s.samples.take(900)).append("\n")
            }
        }
        return sb.toString()
    }

    fun learn(ctx: Context, facts: List<String>) {
        for (f in facts.take(3)) Prefs.addMemory(ctx, f)
    }

    /** Ambil larik "catat" dari JSON jawaban AI dan simpan ke ingatan. */
    fun learnFromJson(ctx: Context, j: JSONObject?) {
        val a = j?.optJSONArray("catat") ?: return
        val l = ArrayList<String>()
        for (i in 0 until a.length()) l.add(a.optString(i))
        learn(ctx, l)
    }
}
