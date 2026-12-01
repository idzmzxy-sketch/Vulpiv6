package com.idzam.layarai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Perintah suara: satu kali dengar (tekan mikrofon, bicara, selesai). Memakai pengenal suara bawaan HP. */
class VoiceInput(private val svc: AssistService) {
    private var rec: SpeechRecognizer? = null

    @Volatile
    var listening: Boolean = false
        private set

    fun hasPermission(): Boolean =
        svc.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun available(): Boolean = SpeechRecognizer.isRecognitionAvailable(svc)

    /** Panggil di main thread. [onFail] menerima "perm", "none", "kosong", atau pesan kesalahan. */
    fun start(onLevel: (Float) -> Unit, onPartial: (String) -> Unit, onFinal: (String) -> Unit, onFail: (String) -> Unit) {
        if (!hasPermission()) {
            onFail("perm")
            return
        }
        if (!available()) {
            onFail("none")
            return
        }
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(svc)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                stop()
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> onFail("kosong")
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> onFail("perm")
                    else -> onFail("kode $error")
                }
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                stop()
                if (text.isEmpty()) onFail("kosong") else onFinal(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) onPartial(text)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, svc.packageName)
        listening = true
        try {
            r.startListening(i)
        } catch (t: Throwable) {
            stop()
            onFail(t.message ?: "gagal")
        }
    }

    fun stop() {
        listening = false
        val r = rec
        rec = null
        try {
            r?.cancel()
            r?.destroy()
        } catch (_: Throwable) {
        }
    }
}
