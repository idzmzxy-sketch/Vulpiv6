package com.idzam.layarai

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class AssistService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: AssistService? = null
    }

    val main = Handler(Looper.getMainLooper())
    lateinit var ui: OverlayUi
    lateinit var agent: Agent
    lateinit var engine: Engine

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    /** Animasi bicara mengikuti suara yang benar-benar terdengar: mulai saat suara mulai, berhenti saat selesai. */
    private val ttsListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (::ui.isInitialized) ui.speechStart()
        }

        override fun onDone(utteranceId: String?) {
            if (::ui.isInitialized) ui.speechEnd()
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            if (::ui.isInitialized) ui.speechEnd()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (::ui.isInitialized) ui.remove()
        if (::engine.isInitialized) engine.shutdown()
        Persona.load(this)
        Ai.appCtx = applicationContext
        Ai.onFallback = { msg -> if (::ui.isInitialized) ui.addNote(msg) }
        engine = Engine(this)
        agent = Agent(this)
        ui = OverlayUi(this)
        ui.show()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    /** Layar diputar (tegak/miring): rapikan posisi panel setelah ukuran layar baru berlaku. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::ui.isInitialized) main.postDelayed({ ui.onRotate() }, 450)
    }

    override fun onInterrupt() {}

    /** Jalankan blok di main thread dan tunggu hasilnya. */
    fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(Callable { block() })
        main.post(task)
        return task.get(8, TimeUnit.SECONDS)
    }

    // ---------- suara ----------

    /** Perintah suara (mikrofon). */
    val voice = VoiceInput(this)

    /** True kalau pesan terakhir datang lewat suara: Vulpi menjawab dengan suara walau Suara jawaban mati. */
    @Volatile
    var voiceTurn: Boolean = false

    @Volatile
    private var voiceSeq = 0
    private var neuralNoted = false

    fun willSpeak(): Boolean = Prefs.tts(this) || voiceTurn

    /** Ucapkan teks: Piper (di HP) kalau tersedia, kalau tidak suara bawaan HP. */
    fun speak(text: String) {
        if (NeuralVoice.isAvailable() && Prefs.neuralVoice(this)) {
            val seq = ++voiceSeq
            Thread {
                if (!NeuralVoice.ready()) {
                    if (::ui.isInitialized && !NeuralVoice.loadingNow()) {
                        ui.addNote("Menyiapkan suara Vulpi (sekali saja, beberapa detik)...")
                    }
                    NeuralVoice.prepare(this)
                }
                if (seq != voiceSeq) return@Thread
                if (NeuralVoice.ready()) {
                    main.post { tts?.stop() }
                    NeuralVoice.speak(text, object : NeuralVoice.Listener {
                        override fun onStart() {
                            if (seq == voiceSeq && ::ui.isInitialized) ui.speechStart()
                        }

                        override fun onLevel(v: Float) {
                            if (seq == voiceSeq && ::ui.isInitialized) ui.speechLevel(v)
                        }

                        override fun onDone() {
                            if (seq == voiceSeq && ::ui.isInitialized) ui.speechEnd()
                        }
                    })
                } else {
                    if (!neuralNoted) {
                        neuralNoted = true
                        if (::ui.isInitialized) ui.addNote("Suara Piper belum bisa dipakai (" + NeuralVoice.lastError + "). Memakai suara bawaan HP.")
                    }
                    speakSystem(text)
                }
            }.start()
            return
        }
        speakSystem(text)
    }

    /** Tekan mikrofon: dengarkan satu kali. Tekan lagi untuk membatalkan. */
    fun toggleVoiceInput() {
        main.post {
            if (voice.listening) {
                voice.stop()
                ui.listenEnd()
                wakeResume()
                return@post
            }
            if (!voice.hasPermission()) {
                ui.addNote("Aku perlu izin mikrofon dulu. Aku buka halaman izinnya.")
                try {
                    val i = Intent(this, MainActivity::class.java)
                    i.putExtra("ask_mic", true)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(i)
                } catch (_: Throwable) {
                    ui.addNote("Kalau halamannya tidak terbuka, buka aplikasi Vulpi, lalu Pengaturan > Mikrofon.")
                }
                return@post
            }
            stopSpeaking()
            ui.listenStart()
            voice.start(
                onLevel = { ui.listenLevel(it) },
                onPartial = { ui.listenPartial(it) },
                onFinal = {
                    ui.listenEnd()
                    wakeResume()
                    voiceTurn = true
                    ui.submitVoice(it)
                },
                onFail = { why ->
                    ui.listenEnd()
                    wakeResume()
                    ui.addNote(
                        when (why) {
                            "perm" -> "Izin mikrofon belum diberikan. Buka Pengaturan > Mikrofon di aplikasi Vulpi."
                            "none" -> "HP ini tidak punya layanan pengenal suara."
                            "kosong" -> "Aku nggak dengar apa-apa. Coba lagi ya."
                            else -> "Pengenal suara gagal ($why)."
                        }
                    )
                }
            )
        }
    }

    // ---------- wake word ----------

    /** True kalau pendengar "Hei Vulpi" sedang berjalan. */
    @Volatile
    var wakeOn: Boolean = false
        private set

    /** Layanan latar untuk mikrofon (wake word) dan/atau kamera (gerakan tangan), dengan notifikasi tetap. */
    private fun promoteForeground(mic: Boolean, cam: Boolean) {
        var type = 0
        val parts = ArrayList<String>()
        if (mic) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            parts.add("mendengarkan \"Hei Vulpi\"")
        }
        if (cam) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            parts.add("membaca gerakan tangan")
        }
        if (type == 0) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vulpi_wake", "Vulpi aktif di latar", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "vulpi_wake")
            .setSmallIcon(R.drawable.ic_fox)
            .setContentTitle("Vulpi sedang " + parts.joinToString(" dan "))
            .setContentText("Matikan di Pengaturan kapan saja.")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        startForeground(4242, n, type)
    }

    /** Sesuaikan layanan latar setelah salah satu fitur dimatikan. */
    private fun refreshForeground() {
        if (!wakeOn && !gestureOn) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
        } else {
            try {
                promoteForeground(wakeOn, gestureOn)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------- gerakan tangan ----------

    /** True kalau pembaca gerakan tangan sedang berjalan. */
    @Volatile
    var gestureOn: Boolean = false
        private set

    fun cameraGranted(): Boolean =
        checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Nyalakan gerakan tangan. Harus dipicu saat aplikasi sedang terbuka (aturan Android untuk kamera). */
    fun startGesture() {
        if (!GestureControl.isAvailable()) {
            ui.addNote("Gerakan tangan tidak ikut di build ini.")
            return
        }
        if (!cameraGranted()) {
            ui.addNote("Gerakan tangan butuh izin kamera (Pengaturan > Kamera).")
            return
        }
        try {
            promoteForeground(wakeOn, true)
        } catch (t: Throwable) {
            ui.addNote("Android menolak memakai kamera di latar (" + (t.message ?: t.javaClass.simpleName).take(80) + "). Buka aplikasi Vulpi, lalu nyalakan lagi.")
            return
        }
        val ok = GestureControl.start(this) { up -> main.post { onSwipe(up) } }
        if (ok) {
            gestureOn = true
            ui.addNote("Gerakan tangan aktif: gerakkan tangan ke atas atau ke bawah di depan kamera depan.")
        } else {
            ui.addNote("Gerakan tangan gagal dimulai (" + GestureControl.lastError + ").")
            refreshForeground()
        }
    }

    fun stopGesture() {
        gestureOn = false
        GestureControl.stop()
        refreshForeground()
    }

    private fun onSwipe(up: Boolean) {
        if (!gestureOn || !Prefs.control(this)) return
        agent.screen.scroll(if (up) "down" else "up")
    }

    /** Nyalakan pendengar wake word. Harus dipicu saat aplikasi sedang terbuka (aturan Android untuk mikrofon). */
    fun startWake() {
        if (!WakeWord.isAvailable()) {
            ui.addNote("Wake word tidak ikut di build ini.")
            return
        }
        if (!voice.hasPermission()) {
            ui.addNote("Wake word butuh izin mikrofon (Pengaturan > Mikrofon).")
            return
        }
        Thread {
            if (!WakeWord.prepare(this, Prefs.wakeSens(this))) {
                if (::ui.isInitialized) ui.addNote("Wake word belum bisa dipakai (" + WakeWord.lastError + ").")
                return@Thread
            }
            main.post {
                try {
                    promoteForeground(true, gestureOn)
                } catch (t: Throwable) {
                    ui.addNote("Android menolak mendengarkan di latar (" + (t.message ?: t.javaClass.simpleName).take(80) + "). Buka aplikasi Vulpi, lalu nyalakan lagi.")
                    return@post
                }
                if (WakeWord.start { main.post { onWake() } }) {
                    wakeOn = true
                    ui.addNote("Wake word aktif. Bilang \"Hei Vulpi\".")
                } else {
                    ui.addNote("Wake word gagal dimulai (" + WakeWord.lastError + ").")
                }
            }
        }.start()
    }

    fun stopWake() {
        wakeOn = false
        WakeWord.stop()
        refreshForeground()
    }

    fun restartWake() {
        if (wakeOn) {
            WakeWord.stop()
            wakeOn = false
            startWake()
        }
    }

    /** Ambil mikrofon lagi untuk pendengar wake word setelah pengenal ucapan selesai. */
    private fun wakeResume() {
        if (wakeOn) main.postDelayed({ WakeWord.resume() }, 1200)
    }

    private fun onWake() {
        if (!wakeOn || voice.listening) return
        if (::ui.isInitialized) ui.cheer()
        toggleVoiceInput()
    }

    private fun speakSystem(text: String) {
        main.post {
            if (tts == null) {
                pendingSpeech = text
                tts = TextToSpeech(this) { st ->
                    if (st == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        tts?.setOnUtteranceProgressListener(ttsListener)
                        tts?.language = Locale("id", "ID")
                        pendingSpeech?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "p") }
                        pendingSpeech = null
                    }
                }
            } else if (ttsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "p")
            }
        }
    }

    fun stopSpeaking() {
        voiceSeq++
        NeuralVoice.stop()
        main.post {
            tts?.stop()
            if (::ui.isInitialized) ui.speechEnd()
        }
    }

    /** Tombol close: matikan layanan sepenuhnya. */
    fun exit() {
        Toast.makeText(this, "Vulpi dimatikan. Aktifkan lagi lewat Aksesibilitas.", Toast.LENGTH_LONG).show()
        ui.remove()
        disableSelf()
    }

    override fun onDestroy() {
        if (::ui.isInitialized) ui.remove()
        if (::engine.isInitialized) engine.shutdown()
        stopWake()
        stopGesture()
        voice.stop()
        NeuralVoice.stop()
        tts?.shutdown()
        tts = null
        instance = null
        super.onDestroy()
    }
}
