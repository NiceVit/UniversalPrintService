package dev.universalprint.service.ui

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.universalprint.service.Gutenprint
import dev.universalprint.service.Model
import dev.universalprint.service.Net
import dev.universalprint.service.PrinterStore
import dev.universalprint.service.R
import dev.universalprint.service.SavedPrinter

/** Manual printer setup (host, port, Gutenprint model). Also used as the service settings screen. */
class AddPrinterActivity : Activity() {
    companion object {
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_NAME = "name"
    }

    private lateinit var nameEt: EditText
    private lateinit var hostEt: EditText
    private lateinit var portEt: EditText
    private lateinit var modelEt: AutoCompleteTextView
    private lateinit var listBox: LinearLayout
    private var models: List<Model> = emptyList()
    private lateinit var store: PrinterStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = PrinterStore(this)
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        nameEt = EditText(this).apply { hint = getString(R.string.field_name) }
        hostEt = EditText(this).apply {
            hint = getString(R.string.field_host)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        portEt = EditText(this).apply {
            hint = getString(R.string.field_port)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("9100")
        }
        modelEt = AutoCompleteTextView(this).apply {
            hint = getString(R.string.loading_models)
            threshold = 2
            isSingleLine = true
        }
        listOf(nameEt, hostEt, portEt, modelEt).forEach { root.addView(it) }

        root.addView(Button(this).apply {
            text = getString(R.string.save)
            setOnClickListener { save() }
        })
        root.addView(Button(this).apply {
            text = getString(R.string.test_connection)
            setOnClickListener { test() }
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.saved_printers)
            textSize = 18f
            setPadding(0, dp(24), 0, dp(8))
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        val scroll = ScrollView(this)
        scroll.addView(root)
        scroll.applySystemBarPadding()
        setContentView(scroll)

        hostEt.setText(intent.getStringExtra(EXTRA_HOST) ?: "")
        intent.getStringExtra(EXTRA_NAME)?.let { nameEt.setText(it) }
        if (intent.hasExtra(EXTRA_PORT)) portEt.setText(intent.getIntExtra(EXTRA_PORT, 9100).toString())

        refreshList()
        Thread {
            val list = try { Gutenprint.models(this) } catch (e: Throwable) { emptyList() }
            runOnUiThread {
                models = list
                modelEt.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, list.map { it.name }))
                modelEt.hint = getString(R.string.field_model)
                val port = portEt.text.toString().toIntOrNull()
                val host = hostEt.text.toString().trim()
                if (port != null) store.find(host, port)?.let { sp ->
                    list.firstOrNull { it.driver == sp.driver }?.let { modelEt.setText(it.name) }
                }
            }
        }.start()
    }

    private fun save() {
        val host = hostEt.text.toString().trim()
        val port = portEt.text.toString().toIntOrNull()
        if (host.isEmpty() || host.any { it.isWhitespace() }) return toast(R.string.err_bad_host)
        val usb = host.startsWith("usb:")
        if (port == null || (!usb && port !in 1..65535)) return toast(R.string.err_bad_port)
        val typed = modelEt.text.toString().trim()
        // An empty model is fine for IPP printers; Gutenprint is only needed as the fallback.
        val model = if (typed.isEmpty()) null
        else models.firstOrNull { it.name.equals(typed, true) } ?: return toast(R.string.err_bad_model)
        store.save(SavedPrinter(host, port, nameEt.text.toString().trim().ifEmpty { host }, model?.driver ?: ""))
        toast(R.string.saved_ok)
        refreshList()
    }

    private fun test() {
        val host = hostEt.text.toString().trim()
        val port = portEt.text.toString().toIntOrNull() ?: 9100
        Thread {
            val ok = Net.isReachable(this, host, port, 3000)
            runOnUiThread { toast(if (ok) R.string.reachable_yes else R.string.reachable_no) }
        }.start()
    }

    private fun refreshList() {
        listBox.removeAllViews()
        for (p in store.all()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this).apply {
                text = "${p.name}\n${p.host}:${p.port}"
                setOnClickListener {
                    nameEt.setText(p.name); hostEt.setText(p.host); portEt.setText(p.port.toString())
                    models.firstOrNull { it.driver == p.driver }?.let { modelEt.setText(it.name, false) }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = getString(R.string.remove)
                setOnClickListener { store.remove(p.host, p.port); refreshList() }
            })
            listBox.addView(row)
        }
    }

    private fun toast(res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }
}
