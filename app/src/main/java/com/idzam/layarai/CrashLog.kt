package com.idzam.layarai

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Menyimpan penyebab force close ke berkas supaya bisa dibaca dan dikirim saat aplikasi dibuka lagi. */
object CrashLog {
    private fun file(c: Context) = File(c.applicationContext.filesDir, "crash.txt")

    fun install(app: Application) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file(app).writeText("Vulpi 4.0.1 | $stamp | thread ${t.name}\n\n" + Log.getStackTraceString(e))
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun read(c: Context): String? = try {
        val f = file(c)
        if (f.exists()) f.readText().take(6000) else null
    } catch (_: Throwable) {
        null
    }

    fun clear(c: Context) {
        try {
            file(c).delete()
        } catch (_: Throwable) {
        }
    }
}

class VulpiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        try {
            Outfit.load(this)
            Persona.load(this)
        } catch (_: Throwable) {
        }
    }
}
