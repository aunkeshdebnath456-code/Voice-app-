package com.leo.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File

class VoiceService : Service(), RecognitionListener {

    companion object {
        @Volatile
        var status = "Idle"

        @Volatile
        var running = false

        @Volatile
        var last = ""

        @Volatile
        var raw = ""
    }

    private val wakeRegex = Regex("\\b(leo|lio|leon)\\b(.*)$")

    private val handler = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var speech: SpeechService? = null
    private var commandMode = false
    private var loading = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var tone: ToneGenerator? = null

    private val commandTimeout = Runnable {
        if (commandMode) {
            status = "No command heard. Say Hi Leo again."
            startWake()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        tone = try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 80)
        } catch (e: Exception) {
            null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        running = true
        if (model == null && !loading) {
            loading = true
            status = "Loading voice model..."
            Thread {
                try {
                    val m = Model(File(filesDir, MainActivity.MODEL_DIR).absolutePath)
                    handler.post {
                        model = m
                        loading = false
                        startWake()
                    }
                } catch (e: Exception) {
                    loading = false
                    status = "Model error: ${e.message}"
                }
            }.start()
        }
        return START_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("leo", "Leo", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "leo")
            .setContentTitle("Leo is listening")
            .setContentText("Say Hi Leo")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, n)
        }
    }

    private fun stopSpeech() {
        val s = speech
        speech = null
        if (s != null) {
            try {
                s.stop()
                s.shutdown()
            } catch (e: Exception) {
            }
        }
    }

    private fun startWake() {
        handler.removeCallbacks(commandTimeout)
        stopSpeech()
        commandMode = false
        val m = model ?: return
        try {
            val rec = Recognizer(m, 16000.0f)
            val s = SpeechService(rec, 16000.0f)
            s.startListening(this)
            speech = s
            status = "Waiting for Hi Leo..."
        } catch (e: Exception) {
            status = "Mic error: ${e.message}"
            handler.postDelayed({ startWake() }, 3000)
        }
    }

    private fun onWake() {
        if (commandMode) return
        commandMode = true
        stopSpeech()
        screenOn()
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        status = "Yes? Say your command..."
        handler.postDelayed({ startCommand() }, 450)
    }

    @Suppress("DEPRECATION")
    private fun screenOn() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val old = wakeLock
            if (old != null && old.isHeld) old.release()
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "leo:screen"
            )
            wl.acquire(15000)
            wakeLock = wl
        } catch (e: Exception) {
        }
    }

    private fun startCommand() {
        val m = model ?: return
        try {
            val rec = Recognizer(m, 16000.0f)
            val s = SpeechService(rec, 16000.0f)
            s.startListening(this)
            speech = s
            handler.postDelayed(commandTimeout, 10000)
        } catch (e: Exception) {
            status = "Mic error: ${e.message}"
            startWake()
        }
    }

    override fun onPartialResult(hypothesis: String?) {}

    override fun onResult(hypothesis: String?) {
        if (hypothesis == null) return
        val text = try {
            JSONObject(hypothesis).optString("text")
        } catch (e: Exception) {
            ""
        }
        if (text.isNotBlank()) raw = text
        if (!commandMode) {
            val mt = wakeRegex.find(text)
            if (mt != null) {
                val rest = mt.groupValues[2].trim()
                if (rest.isEmpty()) {
                    onWake()
                } else {
                    screenOn()
                    stopSpeech()
                    Commands.run(this, rest)
                    handler.postDelayed({ startWake() }, 600)
                }
            }
            return
        }
        val cleaned = text.replace(Regex("^(hi |hey |hello )?leo\\s*"), "").trim()
        if (cleaned.isEmpty()) return
        handler.removeCallbacks(commandTimeout)
        stopSpeech()
        Commands.run(this, cleaned)
        handler.postDelayed({ startWake() }, 600)
    }

    override fun onFinalResult(hypothesis: String?) {}

    override fun onError(exception: Exception?) {
        status = "Error: ${exception?.message}"
    }

    override fun onTimeout() {}

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        stopSpeech()
        try {
            model?.close()
        } catch (e: Exception) {
        }
        model = null
        val wl = wakeLock
        if (wl != null && wl.isHeld) wl.release()
        tone?.release()
        status = "Stopped"
        super.onDestroy()
    }
}
