package com.idzam.layarai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Suara Vulpi: Piper (neural, bahasa Indonesia) lewat sherpa-onnx, jalan sepenuhnya di HP tanpa Google.
 * Audio dibuat per kalimat dan langsung diputar, sambil level suaranya dikirim ke mulut dan batang suara Vulpi.
 */
object NeuralVoice {
    interface Listener {
        fun onStart()
        fun onLevel(v: Float)
        fun onDone()
    }

    private const val ASSET_DIR = "tts/vits-piper-id_ID-news_tts-medium"

    @Volatile private var tts: OfflineTts? = null
    @Volatile private var loading = false
    @Volatile var lastError: String = ""

    private val worker = Executors.newSingleThreadExecutor()
    private val genLock = Any()
    @Volatile private var epoch = 0
    @Volatile private var track: AudioTrack? = null

    fun isAvailable(): Boolean = true
    fun ready(): Boolean = tts != null
    fun loadingNow(): Boolean = loading

    /** Siapkan model (salin dari aset sekali, lalu muat). Panggil dari thread latar. */
    @Synchronized
    fun prepare(ctx: Context): Boolean {
        if (tts != null) return true
        loading = true
        try {
            val app = ctx.applicationContext
            val dir = File(File(app.filesDir, "tts"), "vits-piper-id_ID-news_tts-medium")
            val marker = File(dir, ".ok")
            if (!marker.exists()) {
                dir.deleteRecursively()
                copyAsset(app, ASSET_DIR, dir)
                marker.writeText("ok")
            }
            val onnx = dir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
                ?: throw IllegalStateException("berkas model .onnx tidak ada")
            val cfg = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = onnx.absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
            )
            tts = OfflineTts(config = cfg)
            lastError = ""
            return true
        } catch (t: Throwable) {
            tts = null
            lastError = (t.message ?: t.javaClass.simpleName).take(160)
            return false
        } finally {
            loading = false
        }
    }

    private fun copyAsset(ctx: Context, path: String, dest: File) {
        val names = ctx.assets.list(path) ?: emptyArray()
        if (names.isEmpty()) {
            dest.parentFile?.mkdirs()
            try {
                ctx.assets.open(path).use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
            } catch (_: FileNotFoundException) {
                dest.mkdirs()
            }
        } else {
            dest.mkdirs()
            for (n in names) copyAsset(ctx, "$path/$n", File(dest, n))
        }
    }

    /** Hentikan suara yang sedang atau akan diputar. */
    fun stop() {
        epoch++
        try {
            track?.pause()
            track?.flush()
        } catch (_: Throwable) {
        }
    }

    fun speak(text: String, listener: Listener) {
        epoch++
        val my = epoch
        worker.execute { play(text, my, listener) }
    }

    // ---------- teks ----------

    private fun clean(text: String): String {
        var t = text
        t = t.replace(Regex("https?://\\S+"), " tautan ")
        t = t.replace("→", " ke ").replace("×", " kali ").replace("&", " dan ")
        t = t.replace(Regex("[*_#`>~|\\[\\]{}<]"), " ")
        val sb = StringBuilder()
        for (ch in t) {
            if (Character.isSurrogate(ch)) continue
            val type = Character.getType(ch)
            if (type == Character.OTHER_SYMBOL.toInt() || type == Character.PRIVATE_USE.toInt()) continue
            sb.append(ch)
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun split(text: String): List<String> {
        val out = ArrayList<String>()
        for (part in text.split(Regex("(?<=[.!?…])\\s+|\\n+"))) {
            var p = part.trim()
            if (p.isEmpty()) continue
            while (p.length > 110) {
                var cut = p.lastIndexOf(',', 110)
                if (cut < 30) cut = p.lastIndexOf(' ', 110)
                if (cut < 30) cut = 110
                out.add(p.substring(0, cut + 1).trim())
                p = p.substring(cut + 1).trim()
            }
            if (p.isNotEmpty()) out.add(p)
        }
        return out
    }

    // ---------- pemutaran ----------

    private fun play(text: String, my: Int, l: Listener) {
        val engine = tts
        val sentences = split(clean(text))
        if (engine == null || sentences.isEmpty()) {
            l.onDone()
            return
        }
        var at: AudioTrack? = null
        val done = FloatArray(0)
        val queue = LinkedBlockingQueue<FloatArray>()
        try {
            val sr = engine.sampleRate()
            // Pembuat suara berjalan di thread sendiri supaya kalimat berikutnya sudah siap saat kalimat sebelumnya selesai.
            val producer = Thread {
                try {
                    for (s in sentences) {
                        if (my != epoch) break
                        val samples = synchronized(genLock) { engine.generate(s, 0, 1.0f).samples }
                        queue.put(samples)
                    }
                } catch (_: Throwable) {
                } finally {
                    queue.put(done)
                }
            }
            producer.start()

            val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            at = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, sr / 5 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = at
            at.play()

            var started = false
            var framesWritten = 0
            val chunk = maxOf(1, sr / 50)
            val buf = ShortArray(chunk)
            while (my == epoch) {
                val pcm = queue.poll(40, TimeUnit.SECONDS) ?: break
                if (pcm === done) break
                if (!started) {
                    started = true
                    l.onStart()
                }
                var i = 0
                while (i < pcm.size && my == epoch) {
                    val n = min(chunk, pcm.size - i)
                    var sum = 0f
                    for (k in 0 until n) {
                        val v = pcm[i + k].coerceIn(-1f, 1f)
                        buf[k] = (v * 32767f).toInt().toShort()
                        sum += v * v
                    }
                    l.onLevel(min(1f, sqrt(sum / n) * 3.2f))
                    at.write(buf, 0, n)
                    framesWritten += n
                    i += n
                }
            }
            // tunggu sisa suara di buffer benar-benar terputar
            if (my == epoch) {
                val deadline = System.currentTimeMillis() + 4000L
                while (my == epoch && at.playbackHeadPosition < framesWritten && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20)
                }
            }
        } catch (t: Throwable) {
            lastError = (t.message ?: t.javaClass.simpleName).take(160)
        } finally {
            try {
                at?.stop()
            } catch (_: Throwable) {
            }
            try {
                at?.release()
            } catch (_: Throwable) {
            }
            if (track === at) track = null
            l.onLevel(0f)
            l.onDone()
        }
    }
}
