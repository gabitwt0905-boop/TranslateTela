package com.example.screentranslate

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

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
                finish() // volte para o app que quer traduzir
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Tradutor de tela\n\nIniciar cria uma bolha flutuante. " +
                "Toque nela em qualquer app para traduzir o texto da tela para português."
            textSize = 16f
            gravity = Gravity.CENTER
        })
        root.addView(Button(this).apply {
            text = "Iniciar"
            setOnClickListener { start() }
        })
        setContentView(root)

        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            // Permissão "Exibir sobre outros apps"
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
