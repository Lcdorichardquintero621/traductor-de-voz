package com.traductor.voz

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.speech.tts.TextToSpeech
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

/** Prueba todo el recorrido (leer, idioma, traducir, hablar) con una imagen, sin captura de pantalla en vivo. */
class ImageTest(private val act: Activity) {
    private class Ln(val text: String, val box: Rect, val reader: Int)

    private val names = listOf("Latino", "Japonés", "Chino", "Coreano", "Hindi")
    private var tts: TextToSpeech? = null
    /** Zona (arriba, abajo) donde parecen estar los subtítulos en la imagen probada */
    var suggestion: Pair<Float, Float>? = null

    fun close() { tts?.shutdown(); tts = null }

    private fun make(i: Int): TextRecognizer = when (i) {
        1 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        2 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        3 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        4 -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    // 0 latino, 1 japonés, 2 chino, 3 coreano, 4 hindi, -1 nada
    private fun scriptOf(t: String): Int {
        var kana = 0; var han = 0; var hang = 0; var dev = 0; var lat = 0
        for (c in t) {
            when {
                c in '\u3040'..'\u30FF' -> kana++
                c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' -> han++
                c in '\uAC00'..'\uD7AF' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F' -> hang++
                c in '\u0900'..'\u097F' -> dev++
                c in '\u1E00'..'\u1EFF' -> lat++
                c.isLetter() && c.code < 0x250 -> lat++
            }
        }
        val cjk = kana + han
        val best = maxOf(lat, cjk, hang, dev)
        if (best == 0) return -1
        return when (best) { lat -> 0; cjk -> if (kana > 0) 1 else 2; hang -> 3; else -> 4 }
    }

    fun run(uri: Uri, zone: Int, cTop: Float, cBot: Float, show: (String, Bitmap?) -> Unit) {
        val bmp: Bitmap? = try {
            act.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) { null }
        if (bmp == null) { show("No pude abrir esa imagen.", null); return }
        val w = bmp.width; val h = bmp.height
        val zn: Pair<Float, Float> = when (zone) {
            1 -> 0.62f to 0.97f
            2 -> 0.10f to 0.31f
            3, 4 -> 0f to 1f
            5 -> cTop to maxOf(cBot, cTop + 0.05f).coerceAtMost(1f)
            else -> if (w > h) 0.62f to 0.97f else 0.10f to 0.31f
        }
        suggestion = null
        show("⏳ Leyendo la imagen (${w}x$h)... puede tardar unos segundos", null)
        ocrAll(bmp, 0, ArrayList()) { all -> analyze(bmp, all, zn.first, zn.second, zone == 4, show) }
    }

    private fun ocrAll(bmp: Bitmap, i: Int, acc: MutableList<Ln>, done: (List<Ln>) -> Unit) {
        if (i > 4) { done(acc); return }
        val r = make(i)
        r.process(InputImage.fromBitmap(bmp, 0)).addOnCompleteListener { t ->
            if (t.isSuccessful) t.result?.textBlocks?.forEach { b ->
                b.lines.forEach { l -> l.boundingBox?.let { bb -> acc.add(Ln(l.text, bb, i)) } }
            }
            r.close()
            ocrAll(bmp, i + 1, acc, done)
        }
    }

    private fun lowestGroup(l: List<Ln>): List<Ln> {
        if (l.isEmpty()) return l
        val s = l.sortedBy { it.box.top }
        var g = mutableListOf(s[0])
        for (i in 1 until s.size) {
            val p = s[i - 1].box; val c = s[i].box
            val lh = maxOf(p.height(), c.height())
            if (c.top - p.bottom > 1.2f * lh) g = mutableListOf()
            g.add(s[i])
        }
        return g
    }

    private fun analyze(bmp: Bitmap, all: List<Ln>, top: Float, bot: Float, smart: Boolean, show: (String, Bitmap?) -> Unit) {
        val w = bmp.width; val h = bmp.height
        fun inside(l: Ln): Boolean {
            val cy = l.box.exactCenterY(); val cx = l.box.exactCenterX()
            if (cy < top * h || cy > bot * h) return false
            if (smart) return Math.abs(cx - w / 2f) <= 0.2f * w && cy >= 0.12f * h && cy <= 0.90f * h
            return true
        }
        val seen = HashSet<String>()
        val rows = all.filter { scriptOf(it.text) >= 0 }.filter { seen.add(it.text.trim()) }
        val good = rows.filter { inside(it) && (scriptOf(it.text) == 0 || scriptOf(it.text) == it.reader) }
        val grouped = if (smart) lowestGroup(good) else good
        val nl = grouped.filter { scriptOf(it.text) in 1..4 }
        val chosen = if (nl.isNotEmpty()) nl else grouped

        // Zona sugerida: texto centrado más bajo (donde suelen ir los subtítulos quemados)
        val cand0 = rows.filter { it.text.count { c -> c.isLetter() } >= 2 && (scriptOf(it.text) == 0 || scriptOf(it.text) == it.reader) }
            .filter {
                val cx = it.box.exactCenterX(); val cy = it.box.exactCenterY()
                Math.abs(cx - w / 2f) <= 0.2f * w && cy >= 0.12f * h && cy <= 0.90f * h
            }
        val grp = lowestGroup(cand0)
        suggestion = if (grp.isEmpty()) null else
            (grp.minOf { it.box.top }.toFloat() / h - 0.04f).coerceAtLeast(0f) to
                (grp.maxOf { it.box.bottom }.toFloat() / h + 0.04f).coerceAtMost(1f)

        // Vista previa: franja amarilla = zona que lee; verde = texto que usa; rojo = texto que ignora
        val k = 540f / w
        val prev = Bitmap.createScaledBitmap(bmp, 540, (h * k).toInt(), true).copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(prev)
        cv.drawRect(0f, top * prev.height, prev.width.toFloat(), bot * prev.height,
            Paint().apply { color = Color.argb(70, 255, 200, 0); style = Paint.Style.FILL })
        val okP = Paint().apply { color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 3f }
        val noP = Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 2f }
        rows.forEach { l ->
            cv.drawRect(RectF(l.box.left * k, l.box.top * k, l.box.right * k, l.box.bottom * k), if (l in chosen) okP else noP)
        }

        val sb = StringBuilder()
        sb.append("🖼 Imagen ${w}x$h · zona ${(top * 100).toInt()}–${(bot * 100).toInt()} %")
        if (smart) sb.append(" · solo texto centrado")
        sb.append("\n\nLo que ve la app (✓ lo usa, ✗ lo ignora):\n")
        if (rows.isEmpty()) sb.append("(no se leyó ningún texto en toda la imagen)\n")
        rows.sortedBy { it.box.top }.take(16).forEach { l ->
            sb.append("${if (l in chosen) "✓" else "✗"} [${names[l.reader]} ${(l.box.exactCenterY() * 100 / h).toInt()} %] ${l.text.take(60)}\n")
        }
        suggestion?.let { sb.append("\n💡 Los subtítulos parecen estar entre el ${(it.first * 100).toInt()} % y el ${(it.second * 100).toInt()} % de la altura. Toca el botón verde de abajo para usar esa zona.\n") }
        if (chosen.isEmpty()) {
            sb.append("\n⚠ No hay ningún subtítulo dentro de la zona. Mira la imagen: si los recuadros caen fuera de la franja amarilla, cambia la zona.")
            show(sb.toString(), prev); return
        }
        val cand = chosen.joinToString(" ") { it.text }.replace(Regex("\\s+"), " ").trim()
        sb.append("\nTexto elegido: $cand\n")
        show(sb.toString(), prev)

        when (scriptOf(cand)) {
            1 -> finish("ja", cand, sb, prev, show)
            2 -> finish("zh", cand, sb, prev, show)
            3 -> finish("ko", cand, sb, prev, show)
            4 -> finish("hi", cand, sb, prev, show)
            else -> LanguageIdentification.getClient().identifyLanguage(cand)
                .addOnSuccessListener { c -> finish(if (c == "und" || c.contains("-")) "en" else c, cand, sb, prev, show) }
                .addOnFailureListener { finish("en", cand, sb, prev, show) }
        }
    }

    private fun langName(c: String) = Locale(c).getDisplayLanguage(Locale("es")).replaceFirstChar { it.uppercase() }

    private fun finish(code: String, cand: String, sb: StringBuilder, prev: Bitmap, show: (String, Bitmap?) -> Unit) {
        sb.append("Idioma detectado: ${langName(code)}\n")
        if (code == "es") { sb.append("Ya está en español, no hace falta traducir."); show(sb.toString(), prev); return }
        val tag = TranslateLanguage.fromLanguageTag(code)
        if (tag == null) { sb.append("No puedo traducir este idioma."); show(sb.toString(), prev); return }
        show(sb.toString() + "⏳ Preparando la traducción (la primera vez baja el idioma, con internet)...", prev)
        val tr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(tag).setTargetLanguage(TranslateLanguage.SPANISH).build())
        tr.downloadModelIfNeeded()
            .addOnSuccessListener {
                tr.translate(cand)
                    .addOnSuccessListener { es ->
                        sb.append("Traducción: $es\n🔊 Hablando...")
                        show(sb.toString(), prev); speak(es); tr.close()
                    }
                    .addOnFailureListener { sb.append("ERROR al traducir: ${it.message}"); show(sb.toString(), prev) }
            }
            .addOnFailureListener { sb.append("No pude bajar la traducción: ${it.message}"); show(sb.toString(), prev) }
    }

    private fun speak(es: String) {
        tts?.shutdown()
        var t: TextToSpeech? = null
        t = TextToSpeech(act) { st ->
            if (st == TextToSpeech.SUCCESS) { t?.language = Locale("es"); t?.speak(es, TextToSpeech.QUEUE_FLUSH, null, "prueba") }
        }
        tts = t
    }
}
