package com.idzam.layarai

import android.content.Context

/** Varian tanpa gerakan tangan: dipakai kalau model dan pustaka kamera tidak ikut di build ini. */
object GestureControl {
    @Volatile
    var lastError: String = "build ini tidak menyertakan gerakan tangan"

    fun isAvailable(): Boolean = false
    fun isRunning(): Boolean = false
    fun start(ctx: Context, onSwipe: (Boolean) -> Unit): Boolean = false
    fun stop() {}
}
