package com.michel.livetranslate

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicLong

class TranslateService : Service(), Overlay.Callback {

    companion object {
        const val ACTION_START = "com.michel.livetranslate.START"
        const val ACTION_STOP = "com.michel.livetranslate.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "live_translate"
        private const val NOTIF_ID = 7
        private const val SAMPLE_RATE = 16000

        @Volatile
        var running = false
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var overlay: Overlay? = null
    private var translator: Translator? = null
    private var audioThread: Thread? = null

    @Volatile private var stopFlag = false
    @Volatile private var lang = "en"

    private val seq = AtomicLong(0)

    // Display state (main thread only)
    private var prevLine = ""
    private var curLine = ""
    private var curIsFinal = false
    private var lastFinalId = 0L
    private var lastPartialId = 0L

    private val clearRunnable = Runnable {
        prevLine = ""
        curLine = ""
        curIsFinal = false
        overlay?.setLines("", "")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) {
            fail("١: ما وصل إذن المشاركة للخدمة")
            return START_NOT_STICKY
        }
        Prefs.diag(this, "١: الخدمة بلّشت")

        val notif = buildNotification()
        var fgOk = false
        var fgErr = ""
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startForeground(
                    NOTIF_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
                fgOk = true
            } catch (e: Throwable) {
                fgErr = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        if (!fgOk) {
            try {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                fgOk = true
            } catch (e: Throwable) {
                fgErr += " | ${e.javaClass.simpleName}: ${e.message}"
            }
        }
        if (!fgOk) {
            fail("٢: startForeground فشل — $fgErr")
            return START_NOT_STICKY
        }
        Prefs.diag(this, "٢: الخدمة صارت foreground" + if (fgErr.isNotEmpty()) " (بلا mic: $fgErr)" else "")

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        var projErr = ""
        val proj = try {
            mpm.getMediaProjection(code, data)
        } catch (e: Throwable) {
            projErr = "${e.javaClass.simpleName}: ${e.message}"
            null
        }
        if (proj == null) {
            fail("٣: getMediaProjection فشل $projErr")
            return START_NOT_STICKY
        }
        Prefs.diag(this, "٣: إذن الصوت تمام")
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)

        running = true
        lang = Prefs.lang(this)
        val ov = Overlay(this, this)
        overlay = ov
        try {
            ov.show(lang, Prefs.size(this), Prefs.pos(this))
        } catch (e: Throwable) {
            fail("٤: الفقاعة ما طلعت — ${e.javaClass.simpleName}: ${e.message}")
            return START_NOT_STICKY
        }
        Prefs.diag(this, "٤: الفقاعة طلعت")
        ov.setStatus("⏳ عم حضّر الترجمة…")
        setupTranslator(lang)

        stopFlag = false
        audioThread = Thread({ audioLoop() }, "audio-loop").also { it.start() }
        return START_NOT_STICKY
    }

    private fun fail(msg: String) {
        Prefs.diag(this, "❌ $msg")
        Toast.makeText(this, "❌ $msg", Toast.LENGTH_LONG).show()
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "الترجمة الفورية", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, TranslateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("الترجمة الفورية شغّالة")
            .setContentText("عم يسمع صوت الفيديو ويترجم عربي")
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat), "وقّف", stopPi
                ).build()
            )
            .build()
    }

    private fun setupTranslator(l: String) {
        translator?.close()
        val t = Translation.getClient(ModelManager.translatorOptions(l))
        translator = t
        t.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnFailureListener {
                overlay?.setStatus("❌ موديل الترجمة مش منزّل. افتح التطبيق ونزّل اللغات")
            }
    }

    // ---------------- Audio + speech recognition (background thread) ----------------

    @SuppressLint("MissingPermission")
    private fun audioLoop() {
        var record: AudioRecord? = null
        var model: Model? = null
        var rec: Recognizer? = null
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            val proj = projection ?: return
            val config = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf, SAMPLE_RATE * 2))
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                postStatus("❌ ما قدر يلتقط الصوت")
                return
            }
            record.startRecording()
            Prefs.diag(this, "٥: عم يلتقط الصوت")

            val buf = ShortArray(2048) // ~128 ms
            var silentSince = SystemClock.elapsedRealtime()
            var warnedSilent = false
            var heardSomething = false
            var gotText = false
            var curLang = ""
            var lastPartial = ""
            var lastPartialAt = 0L

            while (!stopFlag) {
                val want = lang
                if (want != curLang) {
                    postStatus("⏳ عم حمّل لغة الـ${ModelManager.langName(want)}…")
                    rec?.close(); rec = null
                    model?.close(); model = null
                    if (!ModelManager.voskReady(this, want)) {
                        postStatus("❌ لغة الـ${ModelManager.langName(want)} مش منزّلة")
                        curLang = want
                        continue
                    }
                    val m = Model(ModelManager.voskDir(this, want).absolutePath)
                    model = m
                    rec = Recognizer(m, SAMPLE_RATE.toFloat())
                    curLang = want
                    Prefs.diag(this, "٥ب: موديل ${want.uppercase()} محمّل")
                    lastPartial = ""
                    postStatus("✅ جاهز (${want.uppercase()}) — شغّل الفيديو")
                    main.postDelayed({ if (curLine.startsWith("✅")) clearRunnable.run() }, 3000)
                }
                val r = rec
                if (r == null) {
                    SystemClock.sleep(300)
                    continue
                }
                val n = record.read(buf, 0, buf.size)
                if (n <= 0) {
                    if (n < 0) {
                        postStatus("❌ قراءة الصوت فشلت ($n)")
                        SystemClock.sleep(500)
                    }
                    continue
                }

                var peak = 0
                for (i in 0 until n) {
                    val v = kotlin.math.abs(buf[i].toInt())
                    if (v > peak) peak = v
                }
                val now0 = SystemClock.elapsedRealtime()
                if (peak > 200) {
                    silentSince = now0
                    if (!heardSomething) {
                        heardSomething = true
                        Prefs.diag(this, "٦: وصل صوت من الفيديو ✅")
                        if (warnedSilent) postStatus("🔊 وصل الصوت")
                    }
                } else if (!warnedSilent && !heardSomething && now0 - silentSince > 8000) {
                    warnedSilent = true
                    postStatus("🔇 ما عم يوصل صوت — شغّل فيديو بصوت عالي شوي")
                }

                if (r.acceptWaveForm(buf, n)) {
                    val text = field(r.result, "text")
                    lastPartial = ""
                    if (text.isNotBlank()) {
                        if (!gotText) { gotText = true; Prefs.diag(this, "٧: انسمعت أوّل جملة: $text") }
                        translate(text, true)
                    }
                } else {
                    val p = field(r.partialResult, "partial")
                    if (p.isNotBlank() && p != lastPartial) {
                        val words = p.split(' ').size
                        if (words >= 22) {
                            // Long sentence with no pause: cut it here
                            val text = field(r.finalResult, "text")
                            lastPartial = ""
                            if (text.isNotBlank()) translate(text, true)
                        } else {
                            val now = SystemClock.elapsedRealtime()
                            if (words >= 2 && now - lastPartialAt > 600) {
                                lastPartial = p
                                lastPartialAt = now
                                translate(p, false)
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            postStatus("❌ خطأ: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            try { record?.stop() } catch (_: Exception) {}
            try { record?.release() } catch (_: Exception) {}
            try { rec?.close() } catch (_: Exception) {}
            try { model?.close() } catch (_: Exception) {}
        }
    }

    private fun field(json: String, key: String): String =
        try { JSONObject(json).optString(key, "").trim() } catch (_: Exception) { "" }

    private fun postStatus(msg: String) {
        if (msg.startsWith("❌")) Prefs.diag(this, msg)
        main.post {
            curLine = msg
            prevLine = ""
            curIsFinal = false
            overlay?.setStatus(msg)
        }
    }

    private fun translate(text: String, isFinal: Boolean) {
        val id = seq.incrementAndGet()
        val clean = text.replaceFirstChar { it.uppercase() }
        main.post {
            val t = translator ?: return@post
            t.translate(clean)
                .addOnSuccessListener { ar -> showResult(id, ar, isFinal) }
                .addOnFailureListener { e ->
                    Prefs.diag(this, "❌ الترجمة فشلت: ${e.message}")
                    overlay?.setStatus("❌ الترجمة فشلت: ${e.message}")
                }
        }
    }

    // ---------------- Display (main thread) ----------------

    private fun showResult(id: Long, ar: String, isFinal: Boolean) {
        if (ar.isBlank()) return
        if (isFinal) {
            if (id < lastFinalId) return
            lastFinalId = id
        } else {
            if (id < lastFinalId || id < lastPartialId) return
            lastPartialId = id
        }
        if (curIsFinal) prevLine = curLine
        curLine = ar
        curIsFinal = isFinal
        overlay?.setLines(prevLine, curLine)
        main.removeCallbacks(clearRunnable)
        main.postDelayed(clearRunnable, 6000)
    }

    // ---------------- Bubble buttons ----------------

    override fun onToggleLang() {
        val next = if (lang == "en") "fr" else "en"
        if (!ModelManager.ready(this, next)) {
            overlay?.setStatus("❌ لغة الـ${ModelManager.langName(next)} مش منزّلة — نزّلها من التطبيق")
            return
        }
        lang = next
        Prefs.setLang(this, next)
        overlay?.setLang(next)
        prevLine = ""
        curLine = ""
        lastFinalId = seq.get()
        setupTranslator(next)
    }

    override fun onStopClicked() {
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.updateWidth()
    }

    override fun onDestroy() {
        stopFlag = true
        try { audioThread?.join(800) } catch (_: Exception) {}
        audioThread = null
        main.removeCallbacksAndMessages(null)
        overlay?.remove()
        overlay = null
        translator?.close()
        translator = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        running = false
        super.onDestroy()
    }
}
