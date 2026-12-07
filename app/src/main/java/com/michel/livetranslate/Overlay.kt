package com.michel.livetranslate

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Floating subtitle bar + small draggable control bubble. */
class Overlay(private val ctx: Context, private val cb: Callback) {

    interface Callback {
        fun onToggleLang()
        fun onStopClicked()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val subText = TextView(ctx)
    private val bubble = LinearLayout(ctx)
    private val langBtn = TextView(ctx)
    private var subParams: WindowManager.LayoutParams? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var shown = false

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    fun show(lang: String, sizeSp: Int, position: Int) {
        if (shown) return

        // ---- Subtitle ----
        subText.apply {
            setTextColor(Color.WHITE)
            textSize = sizeSp.toFloat()
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = rounded(0xCC000000.toInt(), 12)
            visibility = View.GONE
        }
        updateWidth()

        val sp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        // Android 12+ blocks touches through overlays more opaque than 0.8
        sp.alpha = 0.8f
        when (position) {
            1 -> { sp.gravity = Gravity.CENTER; sp.y = 0 }
            2 -> { sp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; sp.y = dp(56) }
            else -> { sp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; sp.y = dp(56) }
        }
        subParams = sp
        wm.addView(subText, sp)

        // ---- Control bubble ----
        bubble.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = rounded(0xE6202124.toInt(), 22)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val handle = makeBtn("⠿", 0x00000000)
        handle.setOnTouchListener(DragListener())
        langBtn.apply { styleBtn(this, lang.uppercase(), 0xFF2563EB.toInt()) }
        langBtn.setOnClickListener { cb.onToggleLang() }
        val stop = makeBtn("✕", 0xFFDC2626.toInt())
        stop.setOnClickListener { cb.onStopClicked() }
        bubble.addView(handle)
        bubble.addView(langBtn)
        bubble.addView(stop)

        val bp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        bp.gravity = Gravity.TOP or Gravity.START
        bp.x = dp(12)
        bp.y = dp(160)
        bubbleParams = bp
        wm.addView(bubble, bp)
        shown = true
    }

    private fun makeBtn(label: String, color: Int): TextView {
        val t = TextView(ctx)
        styleBtn(t, label, color)
        return t
    }

    private fun styleBtn(t: TextView, label: String, color: Int) {
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 16f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.minWidth = dp(44)
        t.minHeight = dp(40)
        t.setPadding(dp(8), dp(4), dp(8), dp(4))
        t.background = rounded(color, 18)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(dp(3), 0, dp(3), 0)
        t.layoutParams = lp
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class DragListener : View.OnTouchListener {
        private var sx = 0
        private var sy = 0
        private var tx = 0f
        private var ty = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = bubbleParams ?: return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = p.x; sy = p.y; tx = e.rawX; ty = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = sx + (e.rawX - tx).toInt()
                    p.y = sy + (e.rawY - ty).toInt()
                    try { wm.updateViewLayout(bubble, p) } catch (_: Exception) {}
                }
            }
            return true
        }
    }

    /** Called on start and when the screen rotates. */
    fun updateWidth() {
        subText.maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.92).toInt()
    }

    fun setLang(lang: String) {
        langBtn.text = lang.uppercase()
    }

    /** prev = previous sentence (dimmed, smaller), current = the live sentence. */
    fun setLines(prev: String, current: String) {
        val sb = SpannableStringBuilder()
        if (prev.isNotBlank()) {
            val s = sb.length
            sb.append(prev)
            sb.setSpan(ForegroundColorSpan(0xFFBDBDBD.toInt()), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.8f), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (current.isNotBlank()) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append(current)
        }
        subText.text = sb
        subText.visibility = if (sb.isEmpty()) View.GONE else View.VISIBLE
    }

    fun setStatus(msg: String) = setLines("", msg)

    fun remove() {
        if (!shown) return
        try { wm.removeView(subText) } catch (_: Exception) {}
        try { wm.removeView(bubble) } catch (_: Exception) {}
        shown = false
    }
}
