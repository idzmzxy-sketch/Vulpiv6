package com.idzam.layarai

import android.content.Context

/** Tiga kepribadian Vulpi. Dipilih di menu Pengaturan, berlaku langsung. */
object Persona {
    const val FRIENDLY = "santai"
    const val POLITE = "sopan"
    const val PLAYFUL = "playful"
    val ALL = listOf(FRIENDLY, POLITE, PLAYFUL)

    /** Cache supaya Ai.TONE bisa dibaca dari thread mana pun tanpa Context. */
    @Volatile
    var current: String = FRIENDLY

    fun load(c: Context) {
        val v = Prefs.persona(c)
        current = if (ALL.contains(v)) v else FRIENDLY
    }

    fun label(id: String): String = when (id) {
        POLITE -> "Sopan & rapi"
        PLAYFUL -> "Playful & jahil"
        else -> "Santai & ramah"
    }

    fun desc(id: String): String = when (id) {
        POLITE -> "Ringkas dan profesional, seperti asisten pribadi."
        PLAYFUL -> "Ceria dan sedikit jahil, suka bercanda ringan."
        else -> "Hangat dan akrab, seperti teman."
    }

    fun greeting(id: String): String = when (id) {
        POLITE -> "Selamat datang. Saya Vulpi, siap membantu. Silakan ketik perintah, atau katakan \"ganti mode ke catur\" untuk bermain catur."
        PLAYFUL -> "Haii! Vulpi di sini 🦊 Mau apa kita hari ini? Ketik aja, atau bilang \"ganti mode ke catur\" kalau mau adu otak."
        else -> "Hai! Aku Vulpi. Ketik apa aja, atau bilang \"ganti mode ke catur\" kalau mau main catur."
    }

    /** Instruksi gaya bicara untuk semua panggilan AI. */
    fun tone(id: String): String {
        val who = "Namamu Vulpi, teman AI berwujud rubah mungil. "
        return who + when (id) {
            POLITE -> "Gaya bicara: sopan, tenang, dan rapi seperti asisten pribadi yang profesional. " +
                "Kalimat ringkas dan jelas, tanpa bahasa gaul, tanpa emoji."
            PLAYFUL -> "Gaya bicara: ceria, hangat, dan sedikit jahil seperti rubah kecil yang lincah. " +
                "Pakai \"aku\" dan \"kamu\", boleh bercanda ringan dan sesekali satu emoji 🦊. " +
                "Tetap jelas dan membantu, jangan mengejek pengguna secara kasar."
            else -> "Gaya bicara: santai kayak ngobrol sama teman. Pakai \"aku\" dan \"kamu\", boleh pakai kata seperti \"nih\", \"ya\", \"sih\". " +
                "Jangan baku atau kaku (hindari \"Anda\", \"silakan\", \"berikut adalah\"). Singkat, jelas, tanpa emoji."
        }
    }
}

/** Seberapa sering Vulpi minta izin sebelum bertindak di layar. */
object Confirm {
    const val STRICT = "ketat"
    const val BALANCED = "seimbang"
    const val LOOSE = "longgar"
    val ALL = listOf(STRICT, BALANCED, LOOSE)

    fun label(id: String): String = when (id) {
        STRICT -> "Ketat"
        LOOSE -> "Longgar"
        else -> "Seimbang"
    }

    fun desc(id: String): String = when (id) {
        STRICT -> "Minta izin sebelum hampir semua aksi."
        LOOSE -> "Jarang minta izin, hanya untuk pembayaran."
        else -> "Aksi aman langsung jalan, aksi sensitif minta izin."
    }

    fun level(c: Context): String {
        val v = Prefs.confirmLevel(c)
        return if (ALL.contains(v)) v else BALANCED
    }

    private val PAY = Regex(
        "(bayar|pembayaran|transfer|checkout|check out|beli sekarang|pesan sekarang|order now|place order|purchase|buy now|\\bpay\\b|top ?up|kirim uang|tarik tunai)",
        RegexOption.IGNORE_CASE
    )
    private val SENSITIVE = Regex(
        "(kirim|\\bsend\\b|\\bpost\\b|posting|unggah|upload|hapus|delete|remove|reset|izinkan|\\ballow\\b|setuju|\\bagree\\b|instal|install|uninstall|logout|log out|sign out|keluar akun|submit|publish|bagikan|\\bshare\\b|balas|reply)",
        RegexOption.IGNORE_CASE
    )
    private val SECRET = Regex(
        "(password|kata sandi|sandi|\\bpin\\b|\\botp\\b|kode verifikasi|kode otp|cvv|cvc|nomor kartu|card number)",
        RegexOption.IGNORE_CASE
    )

    /** Kolom yang tidak boleh diisi Vulpi sendiri (kata sandi, PIN, OTP, data kartu). */
    fun isSecretLabel(label: String): Boolean = SECRET.containsMatchIn(label)

    private fun verb(type: String): String = when (type) {
        "click" -> "klik"
        "long_click" -> "tahan"
        "tap" -> "ketuk"
        "type" -> "ketik"
        "enter" -> "tekan Enter/kirim"
        "open_app" -> "buka"
        "swipe" -> "geser"
        else -> type
    }

    /**
     * Kalau aksi ini perlu persetujuan, kembalikan deskripsi singkatnya; kalau tidak, null.
     * Pembayaran selalu ditanyakan di semua level.
     */
    fun reason(level: String, type: String, label: String): String? {
        val lab = label.trim()
        val d = verb(type) + (if (lab.isNotEmpty()) " \"" + lab.take(40) + "\"" else "")
        if (PAY.containsMatchIn(lab)) return d
        return when (level) {
            STRICT -> if (type in setOf("click", "long_click", "tap", "type", "enter", "open_app", "swipe")) d else null
            BALANCED -> if (type == "enter" || ((type == "click" || type == "long_click") && SENSITIVE.containsMatchIn(lab))) d else null
            else -> null
        }
    }
}

/** Kekuatan Stockfish saat Vulpi bermain. Analisa dan review selalu memakai kekuatan penuh. */
object Strength {
    /** Skill Level 0..20 dan Elo opsional (0 = tidak dipakai). */
    class Setting(val skill: Int, val elo: Int) {
        val full: Boolean get() = elo <= 0 && skill >= 20
    }

    const val ELO_MIN = 1320
    const val ELO_MAX = 3190

    fun setting(c: Context): Setting {
        val skill = Prefs.skill(c).coerceIn(0, 20)
        val elo = if (Prefs.useElo(c)) Prefs.elo(c).coerceIn(ELO_MIN, ELO_MAX) else 0
        return Setting(skill, elo)
    }

    fun levelName(skill: Int): String = when {
        skill <= 3 -> "Pemula"
        skill <= 8 -> "Santai"
        skill <= 13 -> "Sedang"
        skill <= 19 -> "Kuat"
        else -> "Maksimal"
    }

    /** Waktu berpikir (ms): level rendah singkat, level tertinggi 1,2 detik seperti Layar AI sebelumnya. */
    fun thinkMs(s: Setting): Int {
        if (s.elo > 0) return 300 + ((s.elo - ELO_MIN) * 900 / (ELO_MAX - ELO_MIN))
        return 200 + s.skill.coerceIn(0, 20) * 50
    }
}

/** Cara Vulpi memberi saran langkah di mode analisa. */
object HintMode {
    const val STEP = "bertahap"
    const val DIRECT = "langsung"
    const val ONLY_REVIEW = "nilai"
    val ALL = listOf(STEP, DIRECT, ONLY_REVIEW)

    fun label(id: String): String = when (id) {
        DIRECT -> "Langsung tampil"
        ONLY_REVIEW -> "Hanya penilaian"
        else -> "Petunjuk bertahap"
    }

    fun desc(id: String): String = when (id) {
        DIRECT -> "Saran langkah terbaik muncul otomatis di setiap giliranmu."
        ONLY_REVIEW -> "Tidak ada saran. Vulpi hanya menilai langkahmu setelah dimainkan."
        else -> "Kamu minta \"hint\", Vulpi memberi petunjuk sedikit demi sedikit."
    }

    fun current(c: Context): String {
        val v = Prefs.hintMode(c)
        return if (ALL.contains(v)) v else STEP
    }
}
