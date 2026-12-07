package com.michel.livetranslate

import android.content.Context
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

object ModelManager {

    val LANGS = listOf("en", "fr")

    private val VOSK_URLS = mapOf(
        "en" to "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
        "fr" to "https://alphacephei.com/vosk/models/vosk-model-small-fr-0.22.zip"
    )

    fun langName(lang: String): String = if (lang == "fr") "فرنسي" else "إنكليزي"

    fun voskDir(c: Context, lang: String): File = File(c.filesDir, "vosk-$lang")

    fun voskReady(c: Context, lang: String): Boolean =
        File(voskDir(c, lang), ".ready").exists()

    fun ready(c: Context, lang: String): Boolean = voskReady(c, lang) && Prefs.mlReady(c, lang)

    fun allReady(c: Context): Boolean = LANGS.all { ready(c, it) }

    fun translatorOptions(lang: String): TranslatorOptions =
        TranslatorOptions.Builder()
            .setSourceLanguage(if (lang == "fr") TranslateLanguage.FRENCH else TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()

    /** Blocking. Downloads and unzips the Vosk speech model. Calls progress with 0..100. */
    fun downloadVosk(c: Context, lang: String, progress: (Int) -> Unit) {
        val url = VOSK_URLS[lang] ?: throw IllegalArgumentException(lang)
        val zip = File(c.cacheDir, "vosk-$lang.zip")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.connect()
        if (conn.responseCode !in 200..299) {
            throw RuntimeException("HTTP ${conn.responseCode}")
        }
        val total = conn.contentLengthLong
        var done = 0L
        var lastPct = -1
        conn.inputStream.use { input ->
            FileOutputStream(zip).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            progress(pct)
                        }
                    }
                }
            }
        }
        conn.disconnect()

        val tmp = File(c.filesDir, "vosk-$lang-tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        val root = tmp.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(zip.inputStream())).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                // Strip the top folder (e.g. "vosk-model-small-en-us-0.15/")
                val rel = e.name.substringAfter('/', "")
                if (rel.isEmpty()) continue
                val f = File(tmp, rel)
                if (!f.canonicalPath.startsWith(root)) continue
                if (e.isDirectory) {
                    f.mkdirs()
                } else {
                    f.parentFile?.mkdirs()
                    FileOutputStream(f).use { zis.copyTo(it) }
                }
            }
        }
        zip.delete()
        val dir = voskDir(c, lang)
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) throw RuntimeException("unzip failed")
        File(dir, ".ready").writeText("ok")
    }
}
