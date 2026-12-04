package com.autotranslate.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.math.abs

class TranslatorService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private lateinit var bubble: TextView
    private lateinit var panel: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val langId = LanguageIdentification.getClient()
    private val translators = HashMap<String, Translator>()
    private val cache = HashMap<String, String>() // "" = no translation needed
    private var lastTarget = ""
    private var generation = 0
    private var enabled = true
    private val scan = Runnable { scanScreen() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun target() = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        .getString("lang", TranslateLanguage.ENGLISH) ?: TranslateLanguage.ENGLISH

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val type = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

        panel = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(0xE6202020.toInt()); cornerRadius = dp(14).toFloat() }
            visibility = View.GONE
        }
        val panelLp = LayoutParams(resources.displayMetrics.widthPixels - dp(24), LayoutParams.WRAP_CONTENT, type,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(90)
        }
        wm.addView(panel, panelLp)

        bubble = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 18f }
        val lp = LayoutParams(dp(52), dp(52), type, LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(300)
        }
        enabled = getSharedPreferences("prefs", Context.MODE_PRIVATE).getBoolean("enabled", true)
        styleBubble()
        bubble.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        lp.x = sx + dx; lp.y = sy + dy; wm.updateViewLayout(bubble, lp)
                    }
                    MotionEvent.ACTION_UP -> if (!moved) toggle()
                }
                return true
            }
        })
        wm.addView(bubble, lp)
    }

    private fun styleBubble() {
        bubble.text = if (enabled) "文A" else "×"
        bubble.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (enabled) 0xEE2E7D32.toInt() else 0xEE616161.toInt())
        }
    }

    private fun toggle() {
        enabled = !enabled
        getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
        styleBubble()
        handler.removeCallbacks(scan)
        generation++
        if (enabled) handler.postDelayed(scan, 200) else panel.visibility = View.GONE
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (!enabled || e == null || e.packageName == packageName) return
        handler.removeCallbacks(scan)
        handler.postDelayed(scan, 700)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(scan)
        try { wm.removeView(bubble); wm.removeView(panel) } catch (_: Exception) {}
        translators.values.forEach { it.close() }
        super.onDestroy()
    }

    private fun scanScreen() {
        if (!enabled) return
        val root = rootInActiveWindow ?: return
        if (root.packageName == packageName) return
        val tgt = target()
        if (tgt != lastTarget) { cache.clear(); lastTarget = tgt }

        val items = ArrayList<Pair<Int, String>>()
        collect(root, items)
        val lines = items.sortedBy { it.first }.map { it.second }.distinct().takeLast(6)
        val gen = ++generation
        if (lines.isEmpty()) { showPanel(emptyList()); return }

        val results = arrayOfNulls<String>(lines.size)
        var pending = lines.size
        lines.forEachIndexed { i, line ->
            translateLine(line, tgt) { t ->
                results[i] = t
                if (--pending == 0 && gen == generation) showPanel(results.filterNotNull())
            }
        }
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null || !n.isVisibleToUser) return
        val t = n.text?.toString()?.trim()
        val cls = n.className?.toString() ?: ""
        if (!t.isNullOrEmpty() && t.length in 3..300 && !n.isEditable && !cls.contains("EditText")) {
            val r = Rect(); n.getBoundsInScreen(r); out.add(r.top to t)
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out)
    }

    private fun translateLine(line: String, tgt: String, cb: (String?) -> Unit) {
        cache[line]?.let { cb(if (it.isEmpty()) null else it); return }
        langId.identifyLanguage(line).addOnSuccessListener { code ->
            val src = TranslateLanguage.fromLanguageTag(code)
            if (code == "und" || src == null || src == tgt) { cache[line] = ""; cb(null); return@addOnSuccessListener }
            val tr = translators.getOrPut("$src>$tgt") {
                Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(tgt).build())
            }
            tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    tr.translate(line)
                        .addOnSuccessListener { out -> cache[line] = out; cb(out) }
                        .addOnFailureListener { cb(null) }
                }
                .addOnFailureListener { cb(null) }
        }.addOnFailureListener { cb(null) }
    }

    private fun showPanel(lines: List<String>) {
        if (!enabled || lines.isEmpty()) { panel.visibility = View.GONE; return }
        panel.text = lines.joinToString("\n\n") { "• $it" }
        panel.visibility = View.VISIBLE
    }
}
