package com.michel.livetranslate

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val where = e.stackTrace.take(4).joinToString(" ← ") { "${it.fileName}:${it.lineNumber}" }
                Prefs.diag(this, "💥 CRASH [${t.name}] ${e.javaClass.simpleName}: ${e.message} @ $where")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(t, e)
        }
    }
}
