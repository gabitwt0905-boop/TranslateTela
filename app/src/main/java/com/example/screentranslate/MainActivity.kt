package com.example.screentranslate

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.IOException
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var saveJob: Runnable? = null
    private var requestId = 0
    private var lastDetected: String? = null
    private var hasResult = false
    private var tts: TextToSpeech? = null

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private lateinit var pages: List<View>
    private lateinit var nav: BottomNavigationView
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var status: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnSrc: MaterialButton
    private lateinit var btnTgt: MaterialButton
    private lateinit var btnTgt2: MaterialButton
    private lateinit var btnSpeak: ImageButton
    private lateinit var btnCopy: ImageButton
    private lateinit var btnShare: ImageButton
    private lateinit var btnClear: ImageButton
    private lateinit var btnService: MaterialButton
    private lateinit var serviceStatus: TextView
    private lateinit var permStatus: TextView
    private lateinit var historyList: LinearLayout
    private lateinit var historyEmpty: TextView

    // ---------- launchers ----------

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val svc = Intent(this, TranslateService::class.java).apply {
                    putExtra(TranslateService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(TranslateService.EXTRA_DATA, data)
                }
                startForegroundService(svc)
                handler.postDelayed({ refreshService() }, 600)
                moveTaskToBack(true) // volta para o app que você quer traduzir
            }
        }

    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (r.resultCode == Activity.RESULT_OK && text != null) input.setText(text)
        }

    private val imageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) readImage(uri)
        }

    // ---------- ciclo de vida ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pages = listOf<View>(
            findViewById(R.id.pageText),
            findViewById(R.id.pageScreen),
            findViewById(R.id.pageHistory)
        )
        nav = findViewById(R.id.nav)
        input = findViewById(R.id.input)
        output = findViewById(R.id.output)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        btnSrc = findViewById(R.id.btnSrc)
        btnTgt = findViewById(R.id.btnTgt)
        btnTgt2 = findViewById(R.id.btnTgt2)
        btnSpeak = findViewById(R.id.btnSpeak)
        btnCopy = findViewById(R.id.btnCopy)
        btnShare = findViewById(R.id.btnShare)
        btnClear = findViewById(R.id.btnClear)
        btnService = findViewById(R.id.btnService)
        serviceStatus = findViewById(R.id.serviceStatus)
        permStatus = findViewById(R.id.permStatus)
        historyList = findViewById(R.id.historyList)
        historyEmpty = findViewById(R.id.historyEmpty)

        nav.setOnItemSelectedListener { item ->
            val idx = when (item.itemId) {
                R.id.nav_screen -> 1
                R.id.nav_history -> 2
                else -> 0
            }
            pages.forEachIndexed { i, p -> p.visibility = if (i == idx) View.VISIBLE else View.GONE }
            if (idx == 1) refreshService()
            true
        }

        // idiomas
        btnSrc.setOnClickListener {
            pickLanguage(true, Prefs.source(this), "Traduzir de") {
                Prefs.setSource(this, it)
                updateLangButtons()
                scheduleTranslate()
            }
        }
        val pickTarget = View.OnClickListener {
            pickLanguage(false, Prefs.target(this), "Traduzir para") {
                Prefs.setTarget(this, it)
                updateLangButtons()
                scheduleTranslate()
            }
        }
        btnTgt.setOnClickListener(pickTarget)
        btnTgt2.setOnClickListener(pickTarget)
        findViewById<ImageButton>(R.id.btnSwap).setOnClickListener { swapLanguages() }

        // entrada
        input.doAfterTextChanged {
            btnClear.visibility = if (it.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
            scheduleTranslate()
        }
        btnClear.visibility = View.INVISIBLE
        btnClear.setOnClickListener { input.setText("") }

        findViewById<ImageButton>(R.id.btnPaste).setOnClickListener { pasteText() }
        findViewById<ImageButton>(R.id.btnMic).setOnClickListener { startMic() }
        findViewById<ImageButton>(R.id.btnImage).setOnClickListener { imageLauncher.launch("image/*") }
        findViewById<ImageButton>(R.id.btnSpeakIn).setOnClickListener {
            val src = Prefs.source(this)
            val lang = if (src == Langs.AUTO) lastDetected else src
            speak(input.text.toString(), lang ?: Locale.getDefault().language)
        }

        // saída
        btnSpeak.setOnClickListener { speak(output.text.toString(), Prefs.target(this)) }
        btnCopy.setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("tradução", output.text))
            toast("Tradução copiada")
        }
        btnShare.setOnClickListener {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, output.text.toString())
            }
            startActivity(Intent.createChooser(send, "Compartilhar tradução"))
        }
        setActionsEnabled(false)

        // tela
        btnService.setOnClickListener {
            if (TranslateService.running) {
                startService(
                    Intent(this, TranslateService::class.java).setAction(TranslateService.ACTION_STOP)
                )
                handler.postDelayed({ refreshService() }, 500)
            } else {
                startScreenFlow()
            }
        }

        // histórico
        findViewById<MaterialButton>(R.id.btnClearHistory).setOnClickListener {
            Prefs.saveHistory(this, emptyList())
            renderHistory()
        }

        updateLangButtons()
        renderHistory()
        refreshService()
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshService()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- entrada externa (menu "Traduzir" e Compartilhar) ----------

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val t: CharSequence? = when (i.action) {
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> i.getCharSequenceExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        if (!t.isNullOrBlank()) {
            nav.selectedItemId = R.id.nav_text
            input.setText(t)
        }
    }

    // ---------- idiomas ----------

    private fun pickLanguage(
        includeAuto: Boolean,
        current: String,
        title: String,
        onPick: (String) -> Unit
    ) {
        val items = (if (includeAuto) listOf(Langs.AUTO to Langs.name(Langs.AUTO)) else emptyList()) + Langs.all
        val labels: Array<CharSequence> = items.map { it.second as CharSequence }.toTypedArray()
        val checked = items.indexOfFirst { it.first == current }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                onPick(items[which].first)
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun updateLangButtons() {
        btnSrc.text = Langs.name(Prefs.source(this))
        val tgtName = Langs.name(Prefs.target(this))
        btnTgt.text = tgtName
        btnTgt2.text = tgtName
    }

    private fun swapLanguages() {
        var s = Prefs.source(this)
        val t = Prefs.target(this)
        if (s == Langs.AUTO) {
            s = lastDetected ?: run {
                toast("Escolha o idioma de origem para trocar")
                return
            }
        }
        Prefs.setSource(this, t)
        Prefs.setTarget(this, s)
        updateLangButtons()
        val out = output.text.toString()
        if (hasResult && out.isNotBlank()) input.setText(out) else scheduleTranslate()
    }

    // ---------- tradução de texto ----------

    private fun scheduleTranslate() {
        pending?.let { handler.removeCallbacks(it) }
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            clearOutput()
            return
        }
        val r = Runnable { translateNow(text) }
        pending = r
        handler.postDelayed(r, 500)
    }

    private fun translateNow(text: String) {
        val id = ++requestId
        val srcPref = Prefs.source(this)
        val tgt = Prefs.target(this)
        showBusy("Traduzindo… (na 1ª vez de cada idioma, baixa o pacote)")
        if (srcPref == Langs.AUTO) {
            Engine.detect(text) { det ->
                if (id != requestId) return@detect
                if (det == null) {
                    fail("Não consegui identificar o idioma. Escolha o idioma de origem.")
                    return@detect
                }
                lastDetected = det
                runTranslate(id, text, det, tgt, "Detectado: ${Langs.name(det)}")
            }
        } else {
            runTranslate(id, text, srcPref, tgt, null)
        }
    }

    private fun runTranslate(id: Int, text: String, src: String, tgt: String, note: String?) {
        if (src == tgt) {
            showResult(text, note)
            return
        }
        val tr = Engine.get(src, tgt)
        tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                if (id != requestId) return@addOnSuccessListener
                tr.translate(text)
                    .addOnSuccessListener { out ->
                        if (id == requestId) {
                            showResult(out, note)
                            scheduleHistorySave(HistoryItem(src, tgt, text, out))
                        }
                    }
                    .addOnFailureListener {
                        if (id == requestId) fail("Erro ao traduzir. Tente de novo.")
                    }
            }
            .addOnFailureListener {
                if (id == requestId) fail("Falha ao baixar o idioma. Verifique a internet.")
            }
    }

    private fun showBusy(msg: String) {
        progress.visibility = View.VISIBLE
        status.visibility = View.VISIBLE
        status.text = msg
    }

    private fun showResult(out: String, note: String?) {
        progress.visibility = View.GONE
        output.text = out
        hasResult = true
        setActionsEnabled(true)
        if (note.isNullOrBlank()) {
            status.visibility = View.GONE
        } else {
            status.visibility = View.VISIBLE
            status.text = note
        }
    }

    private fun fail(msg: String) {
        progress.visibility = View.GONE
        output.text = ""
        hasResult = false
        setActionsEnabled(false)
        status.visibility = View.VISIBLE
        status.text = msg
    }

    private fun clearOutput() {
        requestId++
        progress.visibility = View.GONE
        status.visibility = View.GONE
        output.text = ""
        hasResult = false
        setActionsEnabled(false)
    }

    private fun setActionsEnabled(on: Boolean) {
        listOf(btnSpeak, btnCopy, btnShare).forEach {
            it.isEnabled = on
            it.alpha = if (on) 1f else 0.4f
        }
    }

    // ---------- colar, voz, imagem, fala ----------

    private fun pasteText() {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = cm.primaryClip
        val t = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        if (t.isBlank()) toast("Nada para colar") else input.setText(t)
    }

    private fun startMic() {
        val src = Prefs.source(this)
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                if (src == Langs.AUTO) Locale.getDefault().toLanguageTag() else src
            )
        }
        try {
            micLauncher.launch(i)
        } catch (e: ActivityNotFoundException) {
            toast("Reconhecimento de voz indisponível neste aparelho")
        }
    }

    private fun readImage(uri: Uri) {
        showBusy("Lendo o texto da imagem…")
        try {
            val img = InputImage.fromFilePath(this, uri)
            recognizer.process(img)
                .addOnSuccessListener { t ->
                    if (t.text.isBlank()) fail("Nenhum texto encontrado na imagem") else input.setText(t.text)
                }
                .addOnFailureListener { fail("Erro ao ler a imagem") }
        } catch (e: IOException) {
            fail("Não consegui abrir a imagem")
        }
    }

    private fun speak(text: String, lang: String) {
        if (text.isBlank()) return
        if (tts == null) {
            tts = TextToSpeech(this) { st ->
                if (st == TextToSpeech.SUCCESS) doSpeak(text, lang) else toast("Voz indisponível")
            }
        } else {
            doSpeak(text, lang)
        }
    }

    private fun doSpeak(text: String, lang: String) {
        val res = tts?.setLanguage(Locale.forLanguageTag(lang))
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            toast("Voz não disponível para esse idioma")
            return
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tts")
    }

    // ---------- histórico ----------

    private fun scheduleHistorySave(item: HistoryItem) {
        saveJob?.let { handler.removeCallbacks(it) }
        val r = Runnable { addHistory(item) }
        saveJob = r
        handler.postDelayed(r, 1500)
    }

    private fun addHistory(item: HistoryItem) {
        val list = Prefs.history(this)
        val first = list.firstOrNull()
        if (first != null && (item.input.startsWith(first.input) || first.input.startsWith(item.input))) {
            list.removeAt(0)
        }
        list.add(0, item)
        while (list.size > 30) list.removeAt(list.size - 1)
        Prefs.saveHistory(this, list)
        renderHistory()
    }

    private fun renderHistory() {
        historyList.removeAllViews()
        val list = Prefs.history(this)
        historyEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        list.forEach { h ->
            val v = layoutInflater.inflate(R.layout.item_history, historyList, false)
            v.findViewById<TextView>(R.id.hLangs).text = "${Langs.name(h.src)} → ${Langs.name(h.tgt)}"
            v.findViewById<TextView>(R.id.hInput).text = h.input
            v.findViewById<TextView>(R.id.hOutput).text = h.output
            v.setOnClickListener {
                Prefs.setSource(this, h.src)
                Prefs.setTarget(this, h.tgt)
                updateLangButtons()
                nav.selectedItemId = R.id.nav_text
                input.setText(h.input)
            }
            historyList.addView(v)
        }
    }

    // ---------- tradução de tela (bolha) ----------

    private fun refreshService() {
        val on = TranslateService.running
        serviceStatus.text = if (on) "Ativo · bolha na tela" else "Inativo"
        btnService.text = if (on) "Parar bolha" else "Iniciar bolha"
        permStatus.text = if (Settings.canDrawOverlays(this)) {
            "✔ Permissão “Exibir sobre outros apps” concedida"
        } else {
            "✖ Falta permitir “Exibir sobre outros apps” (o botão Iniciar abre a tela certa)"
        }
    }

    private fun startScreenFlow() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
