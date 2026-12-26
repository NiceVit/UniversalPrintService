package dev.universalprint.service

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Single screen without a launcher icon: help, manual printer setup, privacy policy and license. */
class InfoActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var models: List<Model> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(s: CharSequence, size: Float = 16f) = TextView(this).apply {
            text = s
            textSize = size
            setPadding(0, pad / 2, 0, pad / 2)
            root.addView(this)
        }
        fun field(h: Int) = EditText(this).apply {
            setHint(h)
            setSingleLine()
            root.addView(this)
        }

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        text(getString(R.string.app_name) + " " + version, 22f)
        text(getString(R.string.info_help))
        text(getString(R.string.info_add), 18f)
        val host = field(R.string.hint_ip)
        val query = field(R.string.hint_model)
        val status = text(getString(R.string.loading))
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results)

        fun search() {
            results.removeAllViews()
            if (models.isEmpty()) return
            val words = query.text.toString().trim().split(" ").filter { it.isNotEmpty() }
            val found = models.filter { m -> words.all { m.name.contains(it, ignoreCase = true) } }
            status.text = getString(R.string.found, found.size)
            if (words.isEmpty()) return
            for (m in found.take(30)) {
                results.addView(Button(this).apply {
                    text = m.name
                    isAllCaps = false
                    setOnClickListener {
                        val ip = host.text.toString().trim()
                        if (ip.isEmpty() || ip.any { it.isWhitespace() || it == '|' || it == '/' }) {
                            host.error = getString(R.string.hint_ip)
                            host.requestFocus()
                        } else {
                            PrinterStore(this@InfoActivity).save(SavedPrinter(ip, 9100, m.name, m.driver))
                            Toast.makeText(this@InfoActivity, R.string.saved, Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = search()
        })

        fun document(title: Int, asset: String) {
            val body = TextView(this)
            var open = false
            root.addView(Button(this).apply {
                setText(title)
                setOnClickListener {
                    open = !open
                    body.text = if (open) assets.open(asset).bufferedReader().use { it.readText() } else ""
                }
            })
            root.addView(body)
        }
        document(R.string.privacy, "privacy.txt")
        document(R.string.license, "LICENSE.txt")
        text(getString(R.string.source))

        // The frame takes the system bar insets, so scrolled text never goes under the status bar.
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            addView(scroll)
        })
        // dark status and navigation bar icons on the light background
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        // the native model catalogue is slow to load on first use
        worker.execute {
            val list = try { Gutenprint.models(applicationContext) } catch (e: Throwable) { emptyList() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                models = list
                if (list.isEmpty()) status.setText(R.string.load_failed) else search()
            }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
