package org.openfyt.collector

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var adbView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            statusView.text = statusText()
            adbView.text = CaptureService.adbText
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_STORAGE)
        }
        if (Prefs.enabled(this)) CaptureService.start(this)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_STORAGE && Prefs.enabled(this)) CaptureService.start(this)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(0xFF101010.toInt())
        }

        statusView = TextView(this).apply {
            setTextColor(0xFFE6E6E6.toInt())
            textSize = 19f
            setPadding(0, 0, 0, dp(16))
            text = statusText()
        }
        root.addView(statusView)

        root.addView(button("Старт запису") {
            Prefs.setEnabled(this, true)
            CaptureService.start(this)
        })
        root.addView(button("Стоп і більше не запускати") {
            Prefs.setEnabled(this, false)
            CaptureService.stop(this)
        })

        root.addView(sectionTitle("Маркери дій"))
        for (row in MARKERS.chunked(3)) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for (name in row) {
                line.addView(button(name, 1f) {
                    if (CaptureService.running) {
                        CaptureService.marker(this, name)
                        Toast.makeText(this, "Маркер $name", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Запис не активний", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            root.addView(line)
        }

        val hint = TextView(this).apply {
            setTextColor(0xFF9E9E9E.toInt())
            textSize = 14f
            text = "Файли: /sdcard/FYTCanbus/session-*/\n" +
                "Якщо теки немає — перевірте status.txt у теці застосунку. " +
                "Дозвіл root видається Magisk один раз."
        }
        root.addView(hint)

        root.addView(sectionTitle("Налагодження по Wi-Fi"))
        adbView = TextView(this).apply {
            setTextColor(0xFF80CBC4.toInt())
            textSize = 20f
            setPadding(0, 0, 0, dp(8))
            text = CaptureService.adbText
        }
        root.addView(adbView)

        val adbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        adbRow.addView(button("Увімкнути ADB", 1f) { CaptureService.adbOn(this) })
        adbRow.addView(button("Вимкнути ADB", 1f) { CaptureService.adbOff(this) })
        root.addView(adbRow)

        val adbHint = TextView(this).apply {
            setTextColor(0xFF9E9E9E.toInt())
            textSize = 14f
            text = "На ноутбуці: adb connect <адреса вище>\n" +
                "Порт закривається сам після перезавантаження ГП."
        }
        root.addView(adbHint)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFFE6E6E6.toInt())
        textSize = 16f
        setPadding(0, 32, 0, 8)
    }

    private fun button(label: String, weight: Float? = null, onClick: () -> Unit): Button {
        val params = if (weight == null) {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        } else {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
        }
        return Button(this).apply {
            text = label
            textSize = 18f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = params
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun statusText(): String {
        val root = when (CaptureService.rootAvailable) {
            true -> "root: є"
            false -> "root: немає"
            null -> "root: ?"
        }
        val path = CaptureService.sessionPath ?: "—"
        return buildString {
            append(if (CaptureService.running) "Запис активний" else "Запис зупинено")
            append("\n")
            append(CaptureService.stateText)
            append("\n")
            append("$root · ${Core.formatMegabytes(CaptureService.bytesWritten)}")
            append("\n")
            append("Тека: $path")
        }
    }

    companion object {
        private const val REQUEST_STORAGE = 1
        private val MARKERS = listOf(
            "VOL_UP", "VOL_DOWN", "STEERING_OK",
            "DOOR_FL", "DOOR_FR", "DOOR_RL",
            "DOOR_RR", "LIGHTS", "REVERSE",
            "IGN_ON", "IGN_OFF", "HOOD",
        )
    }
}
