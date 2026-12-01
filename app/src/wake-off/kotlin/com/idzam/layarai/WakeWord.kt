package com.idzam.layarai

import android.content.Context

/** Varian tanpa wake word: dipakai kalau model kata kunci tidak ikut di build ini. */
object WakeWord {
    @Volatile
    var lastError: String = "build ini tidak menyertakan wake word"

    fun isAvailable(): Boolean = false
    fun prepare(ctx: Context, sensitivity: String): Boolean = false
    fun start(onDetected: () -> Unit): Boolean = false
    fun pause() {}
    fun resume() {}
    fun stop() {}
    fun isRunning(): Boolean = false
}
