package com.idzam.layarai

import org.json.JSONObject

/** Satu AI: koneksi API (OpenAI-compatible), model, peran, dan kepribadiannya. */
class ApiCfg(
    val id: String,
    var name: String,
    var base: String,
    var key: String,
    var model: String,
    var persona: String,
    var enabled: Boolean,
    var role: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("base", base).put("key", key)
        .put("model", model).put("persona", persona).put("enabled", enabled).put("role", role)

    fun ready(): Boolean = enabled && key.isNotBlank() && model.isNotBlank() && base.isNotBlank()

    companion object {
        const val OPENROUTER = "https://openrouter.ai/api/v1"
        const val OPENCODE = "https://opencode.ai/zen/v1"
        const val OPENCODE_MODEL = "deepseek-v4-flash-free"
        val ROLES = listOf("layar", "pikir", "kreatif", "umum")

        fun roleName(r: String): String = when (r) {
            "layar" -> "Pembaca layar"
            "pikir" -> "Pemikir keras"
            "kreatif" -> "Kreatif"
            else -> "Serba tahu"
        }

        fun roleHint(r: String): String = when (r) {
            "layar" -> "Membaca layar, mengklik, mengetik. Pilih model yang bisa melihat gambar."
            "pikir" -> "Hitungan, logika, soal sulit. Pilih model yang kuat bernalar."
            "kreatif" -> "Ide, tulisan, gaya bahasa."
            else -> "Pengetahuan umum dan moderator diskusi."
        }

        fun roleIcon(r: String): Int = when (r) {
            "layar" -> R.drawable.ic_eye
            "pikir" -> R.drawable.ic_think
            "kreatif" -> R.drawable.ic_feather
            else -> R.drawable.ic_book
        }

        fun roleColor(r: String): Int = when (r) {
            "layar" -> Glass.c(0xFF6FA8F5)
            "pikir" -> Glass.c(0xFFE2B15A)
            "kreatif" -> Glass.c(0xFFB99BE8)
            else -> Glass.c(0xFF4CC38A)
        }

        fun rolePersona(r: String): String = when (r) {
            "layar" -> "Teliti membaca apa yang tampak di layar: teks, tombol, gambar, angka. Menyebut apa adanya dan tidak mengarang."
            "pikir" -> "Bernalar langkah demi langkah, selalu memeriksa hitungan dan logika sebelum menjawab."
            "kreatif" -> "Punya ide segar, gaya bahasa hidup, dan sudut pandang yang tidak biasa."
            else -> "Luas wawasannya, menjawab seimbang dan jelas, pandai merangkum pendapat orang lain."
        }

        /** Model gratis di OpenRouter (daftar bisa berubah; bisa diganti di menu API). */
        fun roleModel(r: String): String = when (r) {
            "layar" -> "google/gemma-4-26b-a4b-it:free"
            "pikir" -> "nvidia/nemotron-3-ultra-550b-a55b:free"
            "kreatif" -> "google/gemma-4-31b-it:free"
            else -> "nvidia/nemotron-3.5-super-vl:free"
        }

        fun forRole(r: String): ApiCfg = ApiCfg(
            "ai_" + r, roleName(r), OPENROUTER, "", roleModel(r), rolePersona(r), true, r
        )

        /** DeepSeek gratis lewat OpenCode Zen (butuh kunci OpenCode sendiri). */
        fun deepseek(): ApiCfg = ApiCfg(
            "ai_deepseek", "DeepSeek (OpenCode)", OPENCODE, "", OPENCODE_MODEL,
            "Cepat dan lugas, kuat di logika dan kode. Memberi jawaban ringkas yang bisa langsung dipakai.", true, "pikir"
        )

        /** DeepSeek V4 Flash gratis lewat OpenRouter: otak utama yang cepat (memakai kunci OpenRouter bersama). */
        fun deepseekOr(): ApiCfg = ApiCfg(
            "ai_deepseek_or", "DeepSeek (OpenRouter)", OPENROUTER, "", "deepseek/deepseek-v4-flash:free",
            "Cepat dan lugas, kuat di logika dan kode. Memberi jawaban ringkas yang bisa langsung dipakai.", true, "umum"
        )

        /** Urutan daftar = urutan cadangan: kalau yang pertama kena limit, otomatis pindah ke berikutnya. */
        fun defaults(): List<ApiCfg> = listOf(deepseekOr(), deepseek()) + ROLES.map { forRole(it) }

        fun fromJson(o: JSONObject): ApiCfg = ApiCfg(
            o.optString("id", "x" + System.nanoTime()),
            o.optString("name", "AI"),
            o.optString("base", ""),
            o.optString("key", ""),
            o.optString("model", ""),
            o.optString("persona", ""),
            o.optBoolean("enabled", true),
            o.optString("role", "umum")
        )

        fun blank(): ApiCfg =
            ApiCfg("ai" + System.currentTimeMillis(), "AI baru", OPENROUTER, "", roleModel("umum"), rolePersona("umum"), true, "umum")
    }
}
