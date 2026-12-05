package com.example.screentranslate

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View

data class TranslatedBlock(val box: Rect, val text: String)

/** Desenha a tradução por cima de cada bloco de texto original. */
class ResultOverlay(
    context: Context,
    private val blocks: List<TranslatedBlock>
) : View(context) {

    private val bgPaint = Paint().apply { color = 0xF0141E28.toInt() }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private fun sp(v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onDraw(canvas: Canvas) {
        for (b in blocks) {
            val r = b.box
            canvas.drawRect(r, bgPaint)

            // Reduz a fonte até o texto caber na caixa original
            val width = r.width().coerceAtLeast(1)
            var layout: StaticLayout? = null
            var size = 20
            while (size >= 8) {
                textPaint.textSize = sp(size.toFloat())
                val l = StaticLayout.Builder
                    .obtain(b.text, 0, b.text.length, textPaint, width)
                    .build()
                layout = l
                if (l.height <= r.height()) break
                size--
            }

            canvas.save()
            canvas.translate(r.left.toFloat(), r.top.toFloat())
            layout?.draw(canvas)
            canvas.restore()
        }
    }
}
