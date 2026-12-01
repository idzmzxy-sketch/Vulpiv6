package com.idzam.layarai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Klien API chat (format OpenAI-compatible). Panggil hanya dari worker thread. */
object Ai {
    class HttpErr(val code: Int, msg: String) : RuntimeException(msg)

    /** Gaya bicara sesuai kepribadian Vulpi yang dipilih (berubah langsung saat pengaturan diganti). */
    val TONE: String get() = Persona.tone(Persona.current)

    /** Diisi layanan saat aktif, dipakai untuk membaca daftar AI cadangan. */
    @Volatile var appCtx: Context? = null

    /** Dipanggil saat berpindah ke AI cadangan (untuk memberi tahu pengguna). */
    @Volatile var onFallback: ((String) -> Unit)? = null

    private fun retryable(e: Throwable): Boolean =
        (e is HttpErr && (e.code == 408 || e.code == 404 || e.code == 429 || e.code >= 500)) || e is java.io.IOException

    /**
     * Panggil model. Kalau AI ini kena limit, sibuk, atau jaringannya bermasalah, otomatis pindah ke AI aktif lain
     * sesuai urutan daftar di menu API (rantai fallback). Error yang bukan soal ketersediaan (mis. kunci salah)
     * langsung dilaporkan apa adanya.
     */
    fun chat(api: ApiCfg, messages: JSONArray, maxTokens: Int = 900, temp: Double = 0.4): String {
        val first: Throwable = try {
            return chatRouter(api, messages, maxTokens, temp)
        } catch (e: Throwable) {
            if (!retryable(e)) throw e
            e
        }
        val c = appCtx ?: throw first
        val others = try {
            Prefs.activeApis(c).filter { it.id != api.id }
        } catch (_: Throwable) {
            emptyList()
        }
        for (o in others) {
            try {
                onFallback?.invoke("Beralih ke " + o.name + " (" + o.model + ")")
                return chatRouter(o, messages, maxTokens, temp)
            } catch (_: Throwable) {
                // coba AI berikutnya
            }
        }
        throw first
    }

    /** Satu AI, dengan cadangan router gratis OpenRouter untuk model gratis yang sibuk atau hilang. */
    private fun chatRouter(api: ApiCfg, messages: JSONArray, maxTokens: Int, temp: Double): String {
        try {
            return chatOnce(api, api.model, messages, maxTokens, temp)
        } catch (e: HttpErr) {
            val canFallback = api.base.contains("openrouter.ai") && api.model.endsWith(":free") && api.model != "openrouter/free"
            if (canFallback && (e.code == 404 || e.code == 429 || e.code >= 500)) {
                Thread.sleep(900)
                return chatOnce(api, "openrouter/free", messages, maxTokens, temp)
            }
            throw e
        }
    }

    /**
     * Seperti chatWithImage, tetapi TIDAK pernah mengulang tanpa gambar dan tidak pindah AI sendiri.
     * Dipakai untuk membaca papan catur: kalau model tidak bisa melihat gambar, harus gagal, bukan menebak.
     */
    fun chatVision(api: ApiCfg, system: String, text: String, b64: String, maxTokens: Int, temp: Double): String {
        val msgs = JSONArray()
        msgs.put(JSONObject().put("role", "system").put("content", system))
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", text))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
        msgs.put(JSONObject().put("role", "user").put("content", content))
        return chatRouter(api, msgs, maxTokens, temp)
    }

    private fun chatOnce(api: ApiCfg, model: String, messages: JSONArray, maxTokens: Int, temp: Double): String {
        if (api.key.isBlank()) throw IllegalStateException("API key untuk \"${api.name}\" belum diisi.")
        val base = api.base.trim().trimEnd('/')
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", temp)
            .put("max_tokens", maxTokens)
        val conn = URL("$base/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 90000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer ${api.key.trim()}")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpErr(code, "${api.name}: HTTP $code ${text.take(240)}")
            try {
                val content = JSONObject(text).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").opt("content")
                return when (content) {
                    is String -> content
                    is JSONArray -> (0 until content.length()).joinToString("") { i ->
                        content.optJSONObject(i)?.optString("text") ?: ""
                    }
                    else -> ""
                }
            } catch (e: Exception) {
                throw RuntimeException("${api.name}: respons tidak terduga: ${text.take(200)}")
            }
        } finally {
            conn.disconnect()
        }
    }

    fun primary(ctx: Context): ApiCfg = Prefs.apiFor(ctx, "umum")

    /** Panggil dengan gambar; kalau model tidak mendukung gambar, otomatis diulang tanpa gambar. */
    fun chatWithImage(
        api: ApiCfg,
        system: String,
        history: List<Pair<String, String>>,
        text: String,
        b64: String?,
        maxTokens: Int,
        temp: Double = 0.4
    ): String {
        fun build(img: String?): JSONArray {
            val msgs = JSONArray()
            msgs.put(JSONObject().put("role", "system").put("content", system))
            for ((role, t) in history) msgs.put(JSONObject().put("role", role).put("content", t))
            val content: Any = if (img != null) {
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", text))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$img")))
            } else {
                text
            }
            msgs.put(JSONObject().put("role", "user").put("content", content))
            return msgs
        }
        if (b64 == null) return chat(api, build(null), maxTokens, temp)
        return try {
            chat(api, build(b64), maxTokens, temp)
        } catch (e: HttpErr) {
            if (e.code in 400..499 && e.code != 401 && e.code != 403 && e.code != 429) {
                chat(api, build(null), maxTokens, temp)
            } else {
                throw e
            }
        }
    }

    /** Ambil objek JSON pertama dari teks balasan model. */
    fun jsonOf(raw: String): JSONObject? {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            JSONObject(raw.substring(s, e + 1))
        } catch (_: Exception) {
            null
        }
    }
}
