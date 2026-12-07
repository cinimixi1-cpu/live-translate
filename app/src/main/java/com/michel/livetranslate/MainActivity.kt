package com.michel.livetranslate

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERM = 11
        private const val REQ_PROJECTION = 12
    }

    private lateinit var modelsText: TextView
    private lateinit var progressText: TextView
    private lateinit var dlBtn: Button
    private lateinit var startBtn: Button
    private lateinit var sizeLabel: TextView
    private lateinit var diagText: TextView
    private var downloading = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF0F172A.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFFF1F5F9.toInt())
            fitsSystemWindows = true
            addView(root)
        }
        setContentView(scroll)

        root.addView(TextView(this).apply {
            text = "ترجمة فورية"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF0F172A.toInt())
        })
        root.addView(TextView(this).apply {
            text = "بيسمع صوت أيّ فيديو عالتلفون وبيطلّع ترجمة عربي فوق الشاشة — بلا إنترنت."
            textSize = 15f
            setTextColor(0xFF475569.toInt())
            setPadding(0, dp(4), 0, dp(16))
        })

        // ---- Step 1: languages ----
        val card1 = card(root, "١. اللغات")
        modelsText = TextView(this).apply { textSize = 16f; setTextColor(0xFF0F172A.toInt()) }
        card1.addView(modelsText)
        dlBtn = Button(this).apply {
            text = "⬇️ نزّل اللغات (مرّة وحدة بس)"
            setOnClickListener { startDownload() }
        }
        card1.addView(dlBtn)
        progressText = TextView(this).apply { textSize = 14f; setTextColor(0xFF2563EB.toInt()) }
        card1.addView(progressText)

        // ---- Step 2: settings ----
        val card2 = card(root, "٢. الإعدادات")
        card2.addView(label("لغة الفيديو:"))
        val langGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rEn = RadioButton(this).apply { id = View.generateViewId(); text = "إنكليزي EN" }
        val rFr = RadioButton(this).apply { id = View.generateViewId(); text = "فرنسي FR" }
        langGroup.addView(rEn)
        langGroup.addView(rFr)
        if (Prefs.lang(this) == "fr") rFr.isChecked = true else rEn.isChecked = true
        langGroup.setOnCheckedChangeListener { _, checked ->
            Prefs.setLang(this, if (checked == rFr.id) "fr" else "en")
        }
        card2.addView(langGroup)

        sizeLabel = label("")
        card2.addView(sizeLabel)
        val seek = SeekBar(this).apply {
            max = 18
            progress = Prefs.size(this@MainActivity) - 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    Prefs.setSize(this@MainActivity, p + 14)
                    updateSizeLabel()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        card2.addView(seek)
        updateSizeLabel()

        card2.addView(label("مكان الترجمة عالشاشة:"))
        val posGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val posNames = listOf("تحت", "بالنصّ", "فوق")
        val posButtons = posNames.map { n ->
            RadioButton(this).apply { id = View.generateViewId(); text = n }
        }
        posButtons.forEach { posGroup.addView(it) }
        posButtons[Prefs.pos(this).coerceIn(0, 2)].isChecked = true
        posGroup.setOnCheckedChangeListener { _, checked ->
            val i = posButtons.indexOfFirst { it.id == checked }
            if (i >= 0) Prefs.setPos(this, i)
        }
        card2.addView(posGroup)

        card2.addView(Button(this).apply {
            text = "🔋 وقّف توفير البطارية عن التطبيق"
            setOnClickListener { askBattery() }
        })

        // ---- Step 3: start ----
        startBtn = Button(this).apply {
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { onStartStop() }
        }
        root.addView(startBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        root.addView(TextView(this).apply {
            text = "💡 لما يسألك أندرويد عن المشاركة، اختار «الشاشة كلّها» واكبس «ابدأ». " +
                "بعدها روح عاليوتيوب أو أيّ فيديو. الفقاعة الصغيرة: زرّ EN/FR بيغيّر لغة الفيديو، " +
                "وزرّ ✕ بيوقّف. فيك تسحب الفقاعة من ⠿."
            textSize = 14f
            setTextColor(0xFF475569.toInt())
            setPadding(0, dp(14), 0, dp(14))
        })

        // ---- Diagnostics ----
        val card3 = card(root, "🛠️ السجلّ (إذا ما زبط شي)")
        diagText = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF334155.toInt())
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_LTR
        }
        card3.addView(diagText)
        card3.addView(Button(this).apply {
            text = "📋 انسخ السجلّ"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("log", Prefs.diagText(this@MainActivity)))
                toast("انسخ ✅ — لزقو لـClaude")
            }
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun card(root: LinearLayout, title: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
            }
        }
        c.addView(TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF0F172A.toInt())
            setPadding(0, 0, 0, dp(8))
        })
        root.addView(c, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })
        return c
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 15f
        setTextColor(0xFF334155.toInt())
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun updateSizeLabel() {
        sizeLabel.text = "حجم الخط: ${Prefs.size(this)}"
    }

    private fun refresh() {
        val sb = StringBuilder()
        for (l in ModelManager.LANGS) {
            val ok = ModelManager.ready(this, l)
            sb.append(if (ok) "✅ " else "❌ ")
            sb.append(ModelManager.langName(l))
            sb.append(if (ok) " — جاهز" else " — مش منزّل")
            sb.append("\n")
        }
        modelsText.text = sb.toString().trim()
        val all = ModelManager.allReady(this)
        if (!downloading) {
            dlBtn.isEnabled = !all
            dlBtn.text = if (all) "✅ اللغات منزّلة — بيشتغل بلا إنترنت" else "⬇️ نزّل اللغات (مرّة وحدة بس)"
        }
        val run = TranslateService.running
        startBtn.text = if (run) "■ وقّف الترجمة" else "▶ ابدأ الترجمة"
        startBtn.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(if (run) 0xFFDC2626.toInt() else 0xFF2563EB.toInt())
        }
        startBtn.gravity = Gravity.CENTER
        val d = Prefs.diagText(this)
        diagText.text = if (d.isBlank()) "فاضي" else d
    }

    // ---------------- Download ----------------

    private fun startDownload() {
        if (downloading) return
        downloading = true
        dlBtn.isEnabled = false
        progressText.text = "⏳ عم بلّش التحميل…"
        Thread {
            try {
                for (l in ModelManager.LANGS) {
                    if (!ModelManager.voskReady(this, l)) {
                        ModelManager.downloadVosk(this, l) { pct ->
                            runOnUiThread {
                                progressText.text = "⬇️ ${ModelManager.langName(l)} (السمع): $pct%"
                            }
                        }
                        runOnUiThread {
                            progressText.text = "📦 ${ModelManager.langName(l)}: عم فكّ الملفات…"
                        }
                    }
                }
                runOnUiThread { downloadTranslation() }
            } catch (e: Exception) {
                runOnUiThread {
                    downloading = false
                    progressText.text = "❌ ما زبط التحميل: ${e.message}\nتأكّد من الإنترنت وجرّب مرّة تانية."
                    refresh()
                }
            }
        }.start()
    }

    private fun downloadTranslation() {
        progressText.text = "⬇️ عم نزّل موديلات الترجمة للعربي…"
        var remaining = ModelManager.LANGS.size
        var error: String? = null
        for (l in ModelManager.LANGS) {
            val t = Translation.getClient(ModelManager.translatorOptions(l))
            t.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Prefs.setMlReady(this, l, true)
                    } else {
                        error = task.exception?.message ?: "?"
                    }
                    t.close()
                    remaining--
                    if (remaining == 0) {
                        downloading = false
                        progressText.text = if (error == null)
                            "✅ خلص التحميل! هلّق بيشتغل بلا إنترنت."
                        else
                            "❌ ترجمة: $error\nتأكّد من الإنترنت وجرّب مرّة تانية."
                        refresh()
                    }
                }
        }
    }

    // ---------------- Start / stop ----------------

    private fun onStartStop() {
        if (TranslateService.running) {
            startService(Intent(this, TranslateService::class.java).setAction(TranslateService.ACTION_STOP))
            startBtn.postDelayed({ refresh() }, 400)
            return
        }
        startFlow()
    }

    private fun startFlow() {
        val lang = Prefs.lang(this)
        Prefs.clearDiag(this)
        Prefs.diag(this, "٠: كبست ابدأ (لغة ${lang.uppercase()}, Android ${Build.VERSION.SDK_INT}, ${Build.MODEL})")
        if (!ModelManager.ready(this, lang)) {
            Prefs.diag(this, "❌ اللغة مش منزّلة")
            toast("نزّل اللغات أوّل (الخطوة ١)")
            refresh()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Prefs.diag(this, "⚠️ ما في إذن «الظهور فوق التطبيقات»")
            toast("فعّل «الظهور فوق التطبيقات» لـ«ترجمة فورية» وارجع")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            Prefs.diag(this, "⚠️ عم يطلب إذن: ${need.joinToString { it.substringAfterLast('.') }}")
            requestPermissions(need.toTypedArray(), REQ_PERM)
            return
        }
        Prefs.diag(this, "٠ب: عم يطلب إذن المشاركة")
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PROJECTION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startFlow()
        } else {
            toast("لازم تسمح بالصوت ليقدر يسمع الفيديو")
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            Prefs.diag(this, "٠ج: وافقت عالمشاركة")
            val i = Intent(this, TranslateService::class.java)
                .setAction(TranslateService.ACTION_START)
                .putExtra(TranslateService.EXTRA_CODE, resultCode)
                .putExtra(TranslateService.EXTRA_DATA, data)
            try {
                startForegroundService(i)
            } catch (e: Throwable) {
                Prefs.diag(this, "❌ ما قدر يشغّل الخدمة: ${e.javaClass.simpleName}: ${e.message}")
                refresh()
                return
            }
            // Stay in front until the service is really up (needed for audio permission)
            startBtn.postDelayed({
                refresh()
                if (TranslateService.running) {
                    toast("✅ اشتغل — روح عالفيديو")
                    moveTaskToBack(true)
                } else {
                    toast("❌ ما اشتغل — شوف السجلّ تحت")
                }
            }, 2000)
        } else {
            Prefs.diag(this, "❌ ما وافقت عالمشاركة (result=$resultCode)")
            toast("لازم تكبس «ابدأ» ليقدر يسمع الصوت")
            refresh()
        }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            toast("✅ توفير البطارية موقّف أصلاً")
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
