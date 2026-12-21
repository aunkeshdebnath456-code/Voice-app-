package com.leo.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class MainActivity : Activity() {

    companion object {
        const val MODEL_DIR = "vosk-model-small-en-in-0.4"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"

        fun modelReady(ctx: Context): Boolean =
            File(ctx.filesDir, "$MODEL_DIR.done").exists()
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var info: TextView
    private var downloading = false

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(40, 60, 40, 40)

        val title = TextView(this)
        title.text = "Leo - say \"Hi Leo\""
        title.textSize = 24f
        col.addView(title)

        info = TextView(this)
        info.textSize = 16f
        info.setPadding(0, 20, 0, 20)
        col.addView(info)

        col.addView(button("1. Allow permissions") { askPermissions() })
        col.addView(button("2. Download voice model (40 MB)") { downloadModel() })
        col.addView(button("3. Turn on Accessibility (Leo Control)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(button("4. Battery: set Leo to Unrestricted") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
        col.addView(button("5. START Leo") { startLeo() })
        col.addView(button("STOP Leo") {
            stopService(Intent(this, VoiceService::class.java))
        })

        val scroll = ScrollView(this)
        scroll.addView(col)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun button(label: String, click: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener { click() }
        return b
    }

    private fun granted(p: String): Boolean =
        checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun mark(ok: Boolean, s: String): String = (if (ok) "✅ " else "❌ ") + s + "\n"

    private fun refresh() {
        val sb = StringBuilder()
        sb.append(mark(granted(Manifest.permission.RECORD_AUDIO), "Mic permission"))
        sb.append(
            mark(
                granted(Manifest.permission.CALL_PHONE) && granted(Manifest.permission.READ_CONTACTS),
                "Call + contacts permission"
            )
        )
        sb.append(mark(modelReady(this), "Voice model"))
        sb.append(mark(ControlService.instance != null, "Accessibility (Leo Control)"))
        sb.append(mark(VoiceService.running, "Leo running"))
        sb.append("\n")
        sb.append(VoiceService.status)
        sb.append("\n\nMic heard: " + VoiceService.raw)
        sb.append("\n" + VoiceService.last)
        info.text = sb.toString()
    }

    private fun askPermissions() {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(list.toTypedArray(), 1)
    }

    private fun startLeo() {
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            VoiceService.status = "Allow permissions first (button 1)"
            return
        }
        if (!modelReady(this)) {
            VoiceService.status = "Download the voice model first (button 2)"
            return
        }
        startForegroundService(Intent(this, VoiceService::class.java))
    }

    private fun downloadModel() {
        if (modelReady(this)) {
            VoiceService.status = "Voice model is already downloaded"
            return
        }
        if (downloading) return
        downloading = true
        Thread {
            try {
                VoiceService.status = "Downloading model..."
                val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
                conn.connect()
                val total = conn.contentLength
                val zipFile = File(cacheDir, "model.zip")
                conn.inputStream.use { input ->
                    zipFile.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        var read = 0
                        var sum = 0L
                        while (true) {
                            read = input.read(buf)
                            if (read == -1) break
                            out.write(buf, 0, read)
                            sum += read
                            if (total > 0) {
                                VoiceService.status = "Downloading model... ${sum * 100 / total}%"
                            }
                        }
                    }
                }
                VoiceService.status = "Unzipping model (wait)..."
                val base = filesDir.canonicalPath
                ZipInputStream(zipFile.inputStream()).use { zin ->
                    var e = zin.nextEntry
                    while (e != null) {
                        val f = File(filesDir, e.name)
                        if (!f.canonicalPath.startsWith(base)) {
                            throw SecurityException("bad zip")
                        }
                        if (e.isDirectory) {
                            f.mkdirs()
                        } else {
                            f.parentFile?.mkdirs()
                            f.outputStream().use { o -> zin.copyTo(o) }
                        }
                        e = zin.nextEntry
                    }
                }
                zipFile.delete()
                File(filesDir, "$MODEL_DIR.done").writeText("ok")
                File(filesDir, "vosk-model-small-en-us-0.15").deleteRecursively()
                VoiceService.status = "Voice model ready. Now press button 3, then 5."
            } catch (ex: Exception) {
                VoiceService.status = "Download error: ${ex.message}"
            }
            downloading = false
        }.start()
    }
}
