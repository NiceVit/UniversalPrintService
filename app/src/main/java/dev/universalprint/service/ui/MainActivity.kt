package dev.universalprint.service.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.universalprint.service.R

internal fun Activity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

@Suppress("DEPRECATION")
internal fun View.applySystemBarPadding() {
    setOnApplyWindowInsetsListener { v, insets ->
        v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        insets
    }
}

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.main_help)
            textSize = 16f
        })
        root.addView(Button(this).apply {
            text = getString(R.string.open_print_settings)
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
                } catch (e: ActivityNotFoundException) { }
            }
        })
        root.addView(Button(this).apply {
            text = getString(R.string.add_printer)
            setOnClickListener { startActivity(Intent(this@MainActivity, AddPrinterActivity::class.java)) }
        })
        val scroll = ScrollView(this)
        scroll.addView(root)
        scroll.applySystemBarPadding()
        setContentView(scroll)
    }
}
