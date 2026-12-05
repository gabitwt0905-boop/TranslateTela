package com.example.screentranslate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class TranslateService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "stop"
        @Volatile var running = false
        private const val CHANNEL_ID = "screen_translate"
        private const val NOTIF_ID = 1
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private val lock = Any()

    private var bubble: View? = null
    private var overlay: View? = null
    private var busy = false
    private var stopping = false

    private val recognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val langId = LanguageIdentification.getClient()
    private val translators = mutableMapOf<String, Translator>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        // Android 14+: startForeground ANTES de pegar o MediaProjection
        startForeground(
            NOTIF_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.let {
            IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java)
        }
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).also { p ->
            // Obrigatório no Android 14+
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!stopping) stopSelf()
                }
            }, handler)
        }

        running = true
        setupCapture()
        showBubble()
        return START_NOT_STICKY
    }

    // ---------- Captura de tela ----------

    private fun setupCapture() {
        val bounds = wm.maximumWindowMetrics.bounds
        val w = bounds.width()
        val h = bounds.height()

        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            val img = runCatching { rd.acquireLatestImage() }.getOrNull()
                ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, handler)
        reader = r

        // Android 14+: só um VirtualDisplay por MediaProjection, então criamos uma vez
        virtualDisplay = projection!!.createVirtualDisplay(
            "screen-translate", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        )
    }

    private fun imageToBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * img.width
        val full = Bitmap.createBitmap(
            img.width + rowPadding / plane.pixelStride,
            img.height,
            Bitmap.Config.ARGB_8888
        )
        full.copyPixelsFromBuffer(plane.buffer)
        return Bitmap.createBitmap(full, 0, 0, img.width, img.height)
    }

    // ---------- Bolha flutuante ----------

    private fun showBubble() {
        val size = (56 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply {
            text = "文A"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC1565C0.toInt())
            }
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 300
        }

        tv.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x; startY = lp.y
                        touchX = e.rawX; touchY = e.rawY
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - touchX).toInt()
                        val dy = (e.rawY - touchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        lp.x = startX + dx
                        lp.y = startY + dy
                        wm.updateViewLayout(v, lp)
                    }
                    MotionEvent.ACTION_UP -> if (!moved) captureAndTranslate()
                }
                return true
            }
        })

        wm.addView(tv, lp)
        bubble = tv
    }

    // ---------- Fluxo: capturar → OCR → idioma → traduzir ----------

    private fun captureAndTranslate() {
        if (busy) return
        busy = true
        bubble?.visibility = View.INVISIBLE // não aparecer no print

        handler.postDelayed({
            val bmp = synchronized(lock) { latest?.let { imageToBitmap(it) } }
            if (bmp == null) finishWith("Não consegui capturar a tela") else process(bmp)
        }, 250)
    }

    private fun process(bmp: Bitmap) {
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                if (text.textBlocks.isEmpty()) {
                    finishWith("Nenhum texto encontrado")
                    return@addOnSuccessListener
                }
                detectAndTranslate(text)
            }
            .addOnFailureListener { finishWith("Erro ao ler o texto da tela") }
    }

    private fun detectAndTranslate(text: Text) {
        langId.identifyLanguage(text.text)
            .addOnSuccessListener { code ->
                val src = TranslateLanguage.fromLanguageTag(code)
                if (code == "und" || src == null) {
                    finishWith("Idioma não reconhecido")
                } else if (src == Prefs.target(this)) {
                    finishWith("O texto já está no idioma de destino")
                } else {
                    translateBlocks(src, text.textBlocks)
                }
            }
            .addOnFailureListener { finishWith("Erro ao identificar o idioma") }
    }

    private fun translateBlocks(src: String, all: List<Text.TextBlock>) {
        val blocks = all.filter { it.boundingBox != null }
        val target = Prefs.target(this)
        val translator = translators.getOrPut("$src>$target") {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(src)
                    .setTargetLanguage(target)
                    .build()
            )
        }

        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                val results = mutableListOf<TranslatedBlock>()
                var pending = blocks.size
                blocks.forEach { b ->
                    translator.translate(b.text)
                        .addOnSuccessListener { t ->
                            val box = Rect(b.boundingBox!!).apply { inset(-4, -4) }
                            results.add(TranslatedBlock(box, t))
                        }
                        .addOnCompleteListener {
                            // callbacks rodam na thread principal, sem race
                            if (--pending == 0) showResults(results)
                        }
                }
            }
            .addOnFailureListener {
                finishWith("Falha ao baixar o idioma (precisa de internet na 1ª vez)")
            }
    }

    // ---------- Resultado na tela ----------

    private fun showResults(items: List<TranslatedBlock>) {
        if (items.isEmpty()) {
            finishWith("Nada para traduzir")
            return
        }
        val v = ResultOverlay(this, items)
        v.setOnClickListener { dismissOverlay() } // toque para fechar

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        wm.addView(v, lp)
        overlay = v
    }

    private fun dismissOverlay() {
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        bubble?.visibility = View.VISIBLE
        busy = false
    }

    private fun finishWith(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        bubble?.visibility = View.VISIBLE
        busy = false
    }

    // ---------- Notificação e limpeza ----------

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Tradutor de tela", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, TranslateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Tradução de tela ativa")
            .setContentText("Toque na bolha para traduzir")
            .setSmallIcon(R.drawable.ic_translate)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_delete),
                    "Parar", stop
                ).build()
            )
            .build()
    }

    override fun onDestroy() {
        running = false
        stopping = true
        bubble?.let { runCatching { wm.removeView(it) } }
        overlay?.let { runCatching { wm.removeView(it) } }
        synchronized(lock) { latest?.close(); latest = null }
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        translators.values.forEach { it.close() }
        recognizer.close()
        langId.close()
        super.onDestroy()
    }
}
