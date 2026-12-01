package com.idzam.layarai

import android.content.Context

/** Varian tanpa Piper: dipakai kalau pustaka suara tidak ikut di build ini. Semua suara memakai mesin bawaan HP. */
object NeuralVoice {
    interface Listener {
        fun onStart()
        fun onLevel(v: Float)
        fun onDone()
    }

    @Volatile
    var lastError: String = "build ini tidak menyertakan Piper"

    fun isAvailable(): Boolean = false
    fun ready(): Boolean = false
    fun loadingNow(): Boolean = false
    fun prepare(ctx: Context): Boolean = false
    fun speak(text: String, listener: Listener) {
        listener.onDone()
    }

    fun stop() {}
}
