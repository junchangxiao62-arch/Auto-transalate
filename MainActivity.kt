package com.autotranslate.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad * 2, pad, pad) }

        fun label(t: String, size: Float = 16f) = TextView(this).apply { text = t; textSize = size; setPadding(0, pad / 2, 0, pad / 2) }
        fun button(t: String, onClick: () -> Unit) = Button(this).apply { text = t; setOnClickListener { onClick() } }

        col.addView(label("Auto Translate", 26f))
        status = label("")
        col.addView(status)

        col.addView(label("Translate into:"))
        val codes = TranslateLanguage.getAllLanguages().sortedBy { name(it) }
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, codes.map { name(it) })
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        spinner.setSelection(codes.indexOf(prefs.getString("lang", TranslateLanguage.ENGLISH)).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.edit().putString("lang", codes[pos]).apply()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        col.addView(spinner)

        col.addView(label("Setup", 20f))
        col.addView(label("1. If Android blocks the next step, tap this, then the ⋮ menu, then “Allow restricted settings”."))
        col.addView(button("Open app info") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        col.addView(label("2. Turn on “Auto Translate” under Installed apps."))
        col.addView(button("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(label("3. Open any chat. A round bubble floats on screen: tap it to turn translating on or off, drag it to move it. Translations appear at the top. The first time a new language shows up, it needs internet for a one-time download."))

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains(packageName) == true
        status.text = if (on) "Status: running ✅" else "Status: not enabled yet (see setup below)"
    }

    private fun name(code: String) =
        Locale(code).getDisplayLanguage(Locale.ENGLISH).replaceFirstChar { it.uppercase() }
}
