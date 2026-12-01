package com.idzam.layarai

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.FileNotFoundException

/**
 * Wake word "Hei Vulpi": pendeteksi kata kunci kecil (sherpa-onnx) yang mendengarkan mikrofon terus-menerus di HP.
 * Mikrofon dilepas sementara saat pengenal ucapan bekerja (pause) dan diambil lagi setelahnya (resume).
 */
object WakeWord {
    @Volatile var lastError: String = ""
    @Volatile private var spotter: KeywordSpotter? = null
    @Volatile private var sens: String = ""
    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    fun isAvailable(): Boolean = true
    fun isRunning(): Boolean = running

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

    /** Muat model. [sensitivity]: rendah, sedang, atau tinggi. Panggil dari thread latar. */
    @Synchronized
    fun prepare(ctx: Context, sensitivity: String): Boolean {
        if (spotter != null && sens == sensitivity) return true
        try {
            spotter?.release()
        } catch (_: Throwable) {
        }
        spotter = null
        try {
            val app = ctx.applicationContext
            val dir = File(app.filesDir, "kws")
            val marker = File(dir, ".ok")
            if (!marker.exists()) {
                dir.deleteRecursively()
                copyAsset(app, "kws", dir)
                marker.writeText("ok")
            }
            val (score, thr) = when (sensitivity) {
                "tinggi" -> Pair(2.0f, 0.15f)
                "rendah" -> Pair(1.0f, 0.35f)
                else -> Pair(1.5f, 0.25f)
            }
            val cfg = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, "encoder.onnx").absolutePath,
                        decoder = File(dir, "decoder.onnx").absolutePath,
                        joiner = File(dir, "joiner.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                ),
                maxActivePaths = 4,
                keywordsFile = File(dir, "keywords.txt").absolutePath,
                keywordsScore = score,
                keywordsThreshold = thr,
                numTrailingBlanks = 1
            )
            spotter = KeywordSpotter(config = cfg)
            sens = sensitivity
            lastError = ""
            return true
        } catch (t: Throwable) {
            spotter = null
            lastError = (t.message ?: t.javaClass.simpleName).take(160)
            return false
        }
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** Mulai mendengarkan. [onDetected] dipanggil dari thread latar saat kata pemanggil terdengar. */
    @Synchronized
    fun start(onDetected: () -> Unit): Boolean {
        val kws = spotter ?: return false
        if (running) return true
        running = true
        paused = false
        val t = Thread {
            var rec: AudioRecord? = null
            var stream: OnlineStream? = null
            try {
                val sr = 16000
                val buf = ShortArray(sr / 10)
                val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                while (running) {
                    if (paused) {
                        // lepas mikrofon supaya pengenal ucapan bisa memakainya
                        try {
                            rec?.stop()
                            rec?.release()
                        } catch (_: Throwable) {
                        }
                        rec = null
                        try {
                            stream?.release()
                        } catch (_: Throwable) {
                        }
                        stream = null
                        Thread.sleep(150)
                        continue
                    }
                    var r = rec
                    if (r == null) {
                        r = AudioRecord(
                            MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, buf.size * 4)
                        )
                        if (r.state != AudioRecord.STATE_INITIALIZED) {
                            lastError = "mikrofon tidak bisa dibuka"
                            r.release()
                            Thread.sleep(600)
                            continue
                        }
                        r.startRecording()
                        rec = r
                        stream = kws.createStream()
                    }
                    val n = r.read(buf, 0, buf.size)
                    if (n <= 0) {
                        Thread.sleep(20)
                        continue
                    }
                    val f = FloatArray(n) { buf[it] / 32768f }
                    val s = stream ?: continue
                    s.acceptWaveform(f, sr)
                    while (kws.isReady(s)) kws.decode(s)
                    if (kws.getResult(s).keyword.isNotEmpty()) {
                        kws.reset(s)
                        paused = true
                        onDetected()
                    }
                }
            } catch (_: InterruptedException) {
            } catch (t: Throwable) {
                lastError = (t.message ?: t.javaClass.simpleName).take(160)
            } finally {
                try {
                    rec?.stop()
                    rec?.release()
                } catch (_: Throwable) {
                }
                try {
                    stream?.release()
                } catch (_: Throwable) {
                }
                running = false
            }
        }
        thread = t
        t.start()
        return true
    }
}
