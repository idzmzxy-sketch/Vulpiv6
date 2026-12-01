package com.idzam.layarai

import android.content.Context
import org.json.JSONArray

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("layarai", Context.MODE_PRIVATE)

    // ---------- API (banyak) ----------

    /** Kunci OpenRouter bersama: dipakai semua AI yang kolom kuncinya kosong. */
    fun sharedKey(c: Context): String =
        sp(c).getString("skey", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.AI_API_KEY

    fun setSharedKey(c: Context, k: String) { sp(c).edit().putString("skey", k.trim()).apply() }

    /** Kunci OpenCode Zen: dipakai AI yang base URL-nya opencode.ai dan kolom kuncinya kosong. */
    fun opencodeKey(c: Context): String = sp(c).getString("okey", null)?.takeIf { it.isNotBlank() } ?: ""

    fun setOpencodeKey(c: Context, k: String) { sp(c).edit().putString("okey", k.trim()).apply() }

    /** Kunci bersama yang sesuai dengan base URL (OpenCode Zen atau OpenRouter). */
    fun keyForBase(c: Context, base: String): String =
        if (base.contains("opencode.ai")) opencodeKey(c) else sharedKey(c)

    /** Daftar AI. Kolom key yang kosong diisi kunci bersama (hanya di memori, tidak disimpan). */
    fun apis(c: Context): MutableList<ApiCfg> {
        val out = ArrayList<ApiCfg>()
        val s = sp(c).getString("apis3", null)
        if (s != null) {
            try {
                val a = JSONArray(s)
                for (i in 0 until a.length()) out.add(ApiCfg.fromJson(a.getJSONObject(i)))
            } catch (_: Exception) {
            }
        }
        if (out.isEmpty()) {
            out.addAll(ApiCfg.defaults())
        } else if (!sp(c).getBoolean("mig_v4", false)) {
            // sekali saja: tambahkan DeepSeek (OpenRouter) di urutan pertama sebagai otak utama yang cepat
            if (out.none { it.id == "ai_deepseek_or" }) out.add(0, ApiCfg.deepseekOr())
            saveApis(c, out)
            sp(c).edit().putBoolean("mig_v4", true).apply()
        }
        for (x in out) if (x.key.isBlank()) x.key = keyForBase(c, x.base)
        return out
    }

    fun saveApis(c: Context, list: List<ApiCfg>) {
        val a = JSONArray()
        for (x in list) {
            val j = x.toJson()
            if (x.key == keyForBase(c, x.base)) j.put("key", "")
            a.put(j)
        }
        sp(c).edit().putString("apis3", a.toString()).apply()
    }

    fun activeApis(c: Context): List<ApiCfg> = apis(c).filter { it.ready() }

    /** AI untuk peran tertentu; kalau tidak ada, pakai Serba tahu, lalu AI aktif pertama. */
    fun apiFor(c: Context, role: String): ApiCfg {
        val act = activeApis(c)
        if (act.isEmpty()) throw IllegalStateException("Belum ada AI yang aktif. Buka menu API lalu isi kunci OpenRouter.")
        return act.firstOrNull { it.role == role } ?: act.firstOrNull { it.role == "umum" } ?: act[0]
    }


    // ---------- penampilan dan menu ----------

    /** slot: head, face, neck, fur */
    fun outfit(c: Context, slot: String): String =
        sp(c).getString("outfit_$slot", if (slot == "fur") "jingga" else "none") ?: "none"

    fun setOutfit(c: Context, slot: String, id: String) {
        sp(c).edit().putString("outfit_$slot", id).apply()
        Outfit.load(c)
    }

    /** Suara Piper di HP (kalau ikut di build). Bawaan: nyala. */
    fun neuralVoice(c: Context): Boolean = sp(c).getBoolean("neural_voice", true)
    fun setNeuralVoice(c: Context, v: Boolean) { sp(c).edit().putBoolean("neural_voice", v).apply() }

    fun wakeEnabled(c: Context): Boolean = sp(c).getBoolean("wake_on", false)
    fun setWakeEnabled(c: Context, v: Boolean) { sp(c).edit().putBoolean("wake_on", v).apply() }

    /** rendah, sedang, atau tinggi */
    fun wakeSens(c: Context): String = sp(c).getString("wake_sens", "sedang") ?: "sedang"
    fun setWakeSens(c: Context, v: String) { sp(c).edit().putString("wake_sens", v).apply() }

    /** "bar" (bar bawah mengambang) atau "drawer" (menu samping). */
    fun navStyle(c: Context): String = sp(c).getString("nav_style", "bar") ?: "bar"
    fun setNavStyle(c: Context, v: String) { sp(c).edit().putString("nav_style", v).apply() }

    /** Empat slot menu bar bawah (kunci halaman). Pengaturan selalu menjadi slot kelima. */
    fun navItems(c: Context): List<String> {
        val def = listOf("home", "history", "memory", "api")
        val raw = sp(c).getString("nav_items", null) ?: return def
        val l = raw.split(",").filter { it.isNotBlank() }
        return if (l.size == 4 && l.toSet().size == 4) l else def
    }

    fun setNavItems(c: Context, l: List<String>) { sp(c).edit().putString("nav_items", l.joinToString(",")).apply() }

    // ---------- pengaturan Vulpi ----------

    fun persona(c: Context): String = sp(c).getString("persona", Persona.FRIENDLY) ?: Persona.FRIENDLY
    fun setPersona(c: Context, v: String) {
        sp(c).edit().putString("persona", v).apply()
        Persona.load(c)
    }

    fun confirmLevel(c: Context): String = sp(c).getString("confirm", Confirm.BALANCED) ?: Confirm.BALANCED
    fun setConfirmLevel(c: Context, v: String) { sp(c).edit().putString("confirm", v).apply() }

    /** Skill Level Stockfish saat bermain (0..20). Default 6 = "Santai". */
    fun skill(c: Context): Int = sp(c).getInt("sf_skill", 6)
    fun setSkill(c: Context, v: Int) { sp(c).edit().putInt("sf_skill", v.coerceIn(0, 20)).apply() }

    fun useElo(c: Context): Boolean = sp(c).getBoolean("sf_use_elo", false)
    fun setUseElo(c: Context, v: Boolean) { sp(c).edit().putBoolean("sf_use_elo", v).apply() }

    fun elo(c: Context): Int = sp(c).getInt("sf_elo", 1600)
    fun setElo(c: Context, v: Int) { sp(c).edit().putInt("sf_elo", v).apply() }

    fun hintMode(c: Context): String = sp(c).getString("hint_mode", HintMode.STEP) ?: HintMode.STEP
    fun setHintMode(c: Context, v: String) { sp(c).edit().putString("hint_mode", v).apply() }

    // ---------- mode ----------

    /** auto | catur | pikir | diskusi */
    fun mode(c: Context): String = sp(c).getString("mode", "auto") ?: "auto"
    fun setMode(c: Context, m: String) { sp(c).edit().putString("mode", m).apply() }

    /** 0 = auto, 1 = putih, 2 = hitam (warna kamu = warna yang ada di bawah papan) */
    fun myColor(c: Context): Int = sp(c).getInt("color", 0)
    fun setMyColor(c: Context, v: Int) { sp(c).edit().putInt("color", v).apply() }

    fun control(c: Context): Boolean = sp(c).getBoolean("control", true)
    fun setControl(c: Context, v: Boolean) { sp(c).edit().putBoolean("control", v).apply() }

    fun tts(c: Context): Boolean = sp(c).getBoolean("tts", false)
    fun setTts(c: Context, v: Boolean) { sp(c).edit().putBoolean("tts", v).apply() }

    // ---------- ukuran panel (dp) ----------

    fun panelW(c: Context): Int = sp(c).getInt("pw", 330)
    fun panelH(c: Context): Int = sp(c).getInt("ph", 420)
    fun setPanelSize(c: Context, w: Int, h: Int) { sp(c).edit().putInt("pw", w).putInt("ph", h).apply() }

    // ---------- template catur ----------

    fun templates(c: Context): String = sp(c).getString("tpl2", "") ?: ""
    fun setTemplates(c: Context, s: String) { sp(c).edit().putString("tpl2", s).apply() }

    // ---------- ingatan jangka panjang ----------

    fun memories(c: Context): MutableList<String> {
        val out = ArrayList<String>()
        val s = sp(c).getString("mem", null) ?: return out
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (_: Exception) {
        }
        return out
    }

    fun saveMemories(c: Context, list: List<String>) {
        val a = JSONArray()
        for (x in list) a.put(x)
        sp(c).edit().putString("mem", a.toString()).apply()
    }

    /** Tambah catatan ingatan. Mengembalikan true kalau benar-benar baru. */
    fun addMemory(c: Context, note: String): Boolean {
        val t = note.trim().take(240)
        if (t.length < 3) return false
        val low = t.lowercase()
        val list = memories(c)
        for (i in list.indices) {
            val e = list[i].lowercase()
            if (e.contains(low)) return false
            if (low.contains(e)) {
                list[i] = t
                saveMemories(c, list)
                return true
            }
        }
        list.add(t)
        while (list.size > 80) list.removeAt(0)
        saveMemories(c, list)
        return true
    }

    // ---------- riwayat percakapan (tetap ada walau layanan dimulai ulang) ----------

    fun convo(c: Context): MutableList<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val s = sp(c).getString("convo", null) ?: return out
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(o.optString("r", "user") to o.optString("t", ""))
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveConvo(c: Context, list: List<Pair<String, String>>) {
        val a = JSONArray()
        for ((r, t) in list) a.put(org.json.JSONObject().put("r", r).put("t", t))
        sp(c).edit().putString("convo", a.toString()).apply()
    }

    // ---------- skill / pelatihan AI ----------

    fun skills(c: Context): MutableList<Skill> {
        val s = sp(c).getString("skills", null)
        if (s == null) return Skill.defaults().toMutableList()
        val out = ArrayList<Skill>()
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) out.add(Skill.fromJson(a.getJSONObject(i)))
        } catch (_: Exception) {
        }
        return out
    }

    fun saveSkills(c: Context, list: List<Skill>) {
        val a = JSONArray()
        for (x in list) a.put(x.toJson())
        sp(c).edit().putString("skills", a.toString()).apply()
    }
}
