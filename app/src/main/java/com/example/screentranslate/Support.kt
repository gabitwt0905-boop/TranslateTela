package com.example.screentranslate

import android.content.Context
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

data class HistoryItem(val src: String, val tgt: String, val input: String, val output: String)

object Langs {
    const val AUTO = "auto"
    private val ptBR = Locale("pt", "BR")

    fun name(tag: String): String {
        if (tag == AUTO) return "Detectar idioma"
        val n = Locale.forLanguageTag(tag).getDisplayLanguage(ptBR)
        return if (n.isNullOrBlank()) tag else n.replaceFirstChar { it.uppercase() }
    }

    val all: List<Pair<String, String>> by lazy {
        val collator = Collator.getInstance(ptBR)
        TranslateLanguage.getAllLanguages()
            .map { it to name(it) }
            .sortedWith(Comparator { a, b -> collator.compare(a.second, b.second) })
    }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("tradutor", Context.MODE_PRIVATE)

    fun source(c: Context): String = sp(c).getString("source", Langs.AUTO) ?: Langs.AUTO
    fun target(c: Context): String =
        sp(c).getString("target", TranslateLanguage.PORTUGUESE) ?: TranslateLanguage.PORTUGUESE

    fun setSource(c: Context, v: String) {
        sp(c).edit().putString("source", v).apply()
    }

    fun setTarget(c: Context, v: String) {
        sp(c).edit().putString("target", v).apply()
    }

    fun history(c: Context): MutableList<HistoryItem> {
        val out = mutableListOf<HistoryItem>()
        try {
            val arr = JSONArray(sp(c).getString("history", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(HistoryItem(o.getString("s"), o.getString("t"), o.getString("i"), o.getString("o")))
            }
        } catch (e: Exception) {
            // histórico corrompido: começa vazio
        }
        return out
    }

    fun saveHistory(c: Context, list: List<HistoryItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("s", it.src).put("t", it.tgt).put("i", it.input).put("o", it.output))
        }
        sp(c).edit().putString("history", arr.toString()).apply()
    }
}

object Engine {
    private val translators = mutableMapOf<String, Translator>()
    private val langId by lazy { LanguageIdentification.getClient() }

    fun get(src: String, tgt: String): Translator =
        translators.getOrPut("$src>$tgt") {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(src)
                    .setTargetLanguage(tgt)
                    .build()
            )
        }

    /** Devolve o código do idioma detectado, ou null se não reconhecido. */
    fun detect(text: String, cb: (String?) -> Unit) {
        langId.identifyLanguage(text)
            .addOnSuccessListener { code ->
                cb(if (code == "und") null else TranslateLanguage.fromLanguageTag(code))
            }
            .addOnFailureListener { cb(null) }
    }
}
