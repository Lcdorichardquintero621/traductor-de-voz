package com.traductor.voz

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.DisplayMetrics
import android.view.WindowManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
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

class TranslatorService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_STOP = "stop"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_SRC = "src"      // "auto" o un código de idioma fijo
        const val EXTRA_ZONE = "zone"
        const val EXTRA_AUDIO = "audio"
        const val EXTRA_TOP = "top"
        const val EXTRA_BOT = "bot"
        const val EXTRA_ES = "es"
        @Volatile var running = false
        @Volatile var lastReport = "Sin iniciar"
        @Volatile var langText = "🌐 Idioma: —"
        var onStatus: ((String) -> Unit)? = null
        var onLang: ((String) -> Unit)? = null
    }

    // Escrituras = índice del lector de texto: 0 latino, 1 japonés, 2 chino, 3 coreano, 4 devanagari
    private val h = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private var projection: MediaProjection? = null
    private var projCb: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var capW = 0
    private var capH = 0
    private val recs = arrayOfNulls<TextRecognizer>(5)
    private val translators = HashMap<String, Translator>()
    private val modelReady = HashSet<String>()
    private val downloading = HashSet<String>()
    private var langId: LanguageIdentifier? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var src = "auto"
    private var auto = true
    private var zone = 0
    private var readSpanish = true
    private var customTop = 0.55f
    private var customBot = 0.90f
    @Volatile private var noiseUntil = 0L
    private var pending = 0
    private var audioMode = 0
    private var am: AudioManager? = null
    private var focusReq: AudioFocusRequest? = null
    private var hasFocus = false
    @Volatile private var alive = false
    @Volatile private var ready = false
    @Volatile private var busy = false

    // Elección de lector de texto
    @Volatile private var scriptIdx = 0
    @Volatile private var scanIdx = 0
    @Volatile private var emptyTicks = 0

    // Lectura de subtítulos
    private var lastCand = ""
    private var lastSpoken = ""
    private var stable = 0
    private var emptyCount = 0
    private var lang = "-"
    private var lastLatin = "en"
    private var latinCand = ""
    private var latinVotes = 0
    private var waitLang: String? = null
    private var waitText: String? = null

    // Panel
    private var state = "Iniciando..."
    @Volatile private var screenInfo = "-"
    private var read = "-"
    private var spoken = "-"
    private var voiceInfo = "iniciando..."
    private var readerInfo = "-"
    @Volatile private var brightInfo = ""
    private var lastPublish = 0L

    private fun langName(l: String): String {
        val es = Locale(l).getDisplayLanguage(Locale("es")).replaceFirstChar { it.uppercase() }
        val own = Locale(l).getDisplayLanguage(Locale(l))
        return if (own.isNotBlank() && !own.equals(es, true)) "$es ($own)" else es
    }

    private fun setLangText() {
        val t = if (lang == "-") "🌐 Idioma: buscando subtítulos..."
        else if (lang == "es") "🌐 Detectado: Español → se lee tal cual"
        else "🌐 ${if (auto) "Detectado" else "Fijo"}: ${langName(lang)} → Español"
        langText = t
        onLang?.invoke(t)
    }

    private fun publish(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastPublish < 250) return
        lastPublish = now
        lastReport = "Estado: $state\nPantalla: $screenInfo$brightInfo\nLector: $readerInfo\nVoz en español: $voiceInfo\nLeí: $read\nTraducción: $spoken"
        onStatus?.invoke(lastReport)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onInit(s: Int) {
        val r = tts?.setLanguage(Locale("es"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED || r == null) {
            voiceInfo = "NO HAY voz en español en el teléfono"
        } else {
            voiceInfo = "OK"
            ttsReady = true
            if (audioMode != 2) {
                val usage = if (audioMode == 1) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
                tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { h.post { utteranceEnded() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { h.post { utteranceEnded() } }
            })
            speak("Traductor listo")
        }
        publish(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        cleanup()
        src = intent?.getStringExtra(EXTRA_SRC) ?: "auto"
        auto = src == "auto"
        zone = intent?.getIntExtra(EXTRA_ZONE, 0) ?: 0
        audioMode = intent?.getIntExtra(EXTRA_AUDIO, 0) ?: 0
        customTop = intent?.getFloatExtra(EXTRA_TOP, 0.55f) ?: 0.55f
        customBot = intent?.getFloatExtra(EXTRA_BOT, 0.90f) ?: 0.90f
        noiseUntil = 0L
        readSpanish = true   // los subtítulos en español también se leen en voz alta
        seenLines.clear()
        learningUntil = if (zone == 0 || zone == 4) SystemClock.uptimeMillis() + 7000 else 0L
        am = getSystemService(AudioManager::class.java)
        read = "-"; spoken = "-"; voiceInfo = "iniciando..."; screenInfo = "-"
        lastCand = ""; lastSpoken = ""; stable = 0; emptyCount = 0
        lang = if (auto) "-" else src
        lastLatin = "en"; latinCand = ""; latinVotes = 0
        scriptIdx = if (auto) 0 else scriptOfLang(src); scanIdx = scriptIdx; emptyTicks = 0
        startAsForeground()
        running = true; alive = true; ready = false; busy = false
        setLangText()
        tts = TextToSpeech(this, this)
        if (auto) langId = LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.6f).build())
        try {
            startProjection(code, data)
        } catch (e: Exception) {
            state = "No se pudo iniciar la captura de pantalla: ${e.message}"; publish(true)
            return START_NOT_STICKY
        }
        ready = true
        state = if (learningUntil > 0) "Aprendiendo qué texto es fijo en la pantalla (unos 7 s)..."
            else if (auto) "Buscando subtítulos (idioma automático)..." else "Leyendo subtítulos..."
        publish(true)
        ensureModel(if (auto) "en" else src, null)   // deja lista la traducción más común
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("traduccion", "Traducción", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, TranslatorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "traduccion")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Leyendo subtítulos")
            .setContentText("Toca Detener para terminar")
            .addAction(Notification.Action.Builder(null, "Detener", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    // ---- Captura de pantalla ----
    @Suppress("DEPRECATION")
    private fun screenSize(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        var w = dm.widthPixels; var hg = dm.heightPixels
        val m = maxOf(w, hg)
        if (m > 2600) { val k = 2600f / m; w = (w * k).toInt(); hg = (hg * k).toInt() }
        return Triple(w, hg, dm.densityDpi)
    }

    private fun startProjection(code: Int, data: Intent) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mgr.getMediaProjection(code, data)
        projection = p
        val cb = object : MediaProjection.Callback() { override fun onStop() { h.post { stopSelf() } } }
        projCb = cb
        p.registerCallback(cb, h)
        val (w, hg, d) = screenSize()
        capW = w; capH = hg
        val r = ImageReader.newInstance(w, hg, PixelFormat.RGBA_8888, 2)
        reader = r
        display = p.createVirtualDisplay("subtitulos", w, hg, d,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
        val t = HandlerThread("captura"); t.start()
        thread = t
        bg = Handler(t.looper).also { it.postDelayed(tick, 600) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!alive) return
            try { capture() } catch (_: Exception) { busy = false }
            bg?.postDelayed(this, 400)
        }
    }

    private fun zoneFor(w: Int, hg: Int): Pair<Float, Float> = when (zone) {
        1 -> 0.62f to 0.97f
        2 -> 0.10f to 0.31f
        3 -> 0f to 1f
        4 -> 0f to 1f
        5 -> customTop to maxOf(customBot, customTop + 0.05f).coerceAtMost(1f)
        else -> 0f to 1f   // automática: pantalla completa, solo texto centrado que cambia (vertical y horizontal)
    }

    private fun toBitmap(img: Image): Bitmap {
        val pl = img.planes[0]
        val pad = pl.rowStride - pl.pixelStride * img.width
        val bmp = Bitmap.createBitmap(img.width + pad / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(pl.buffer)
        if (pad == 0) return bmp
        val cut = Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
        bmp.recycle()
        return cut
    }

    private fun capture() {
        val (w, hg, d) = screenSize()
        if (w != capW || hg != capH) {            // se giró la pantalla
            capW = w; capH = hg
            val old = reader
            val nr = ImageReader.newInstance(w, hg, PixelFormat.RGBA_8888, 2)
            reader = nr
            display?.resize(w, hg, d)
            display?.surface = nr.surface
            old?.close()
            return
        }
        val img = reader?.acquireLatestImage() ?: return
        val bmp = try { toBitmap(img) } finally { img.close() }
        run {   // brillo medio: si es casi 0, la app que ves está bloqueando la captura
            var sum = 0L; var n = 0
            val sx = maxOf(1, bmp.width / 24); val sy = maxOf(1, bmp.height / 24)
            var yy = 0
            while (yy < bmp.height) {
                var xx = 0
                while (xx < bmp.width) {
                    val p = bmp.getPixel(xx, yy)
                    sum += ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255)) / 3; n++
                    xx += sx
                }
                yy += sy
            }
            val mean = if (n > 0) sum / n else 0L
            brightInfo = if (mean < 8) "  ⚠ PANTALLA NEGRA (brillo $mean): esa app puede estar bloqueando la captura" else ""
        }
        val (top, bot) = zoneFor(w, hg)
        val y0 = (hg * top).toInt().coerceIn(0, hg - 1)
        val hh = ((hg * bot).toInt() - y0).coerceIn(1, hg - y0)
        val crop = Bitmap.createBitmap(bmp, 0, y0, bmp.width, hh)
        bmp.recycle()
        val smart = zone == 0 || zone == 4
        screenInfo = "${w}x$hg ${if (w > hg) "horizontal" else "vertical"}, zona ${(top * 100).toInt()}-${(bot * 100).toInt()}%" +
            if (smart) ", solo texto centrado" else ""
        if (busy || !ready) { crop.recycle(); return }
        busy = true
        val idx = if (!auto) scriptIdx else if (emptyTicks >= 4) scanIdx else scriptIdx
        recognize(crop, idx, smart) { text, used ->
            crop.recycle(); busy = false
            onOcr(text, used)
        }
    }

    // ---- Lectores de texto ----
    private fun rec(i: Int): TextRecognizer = recs[i] ?: when (i) {
        1 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        2 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        3 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        4 -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }.also { recs[i] = it }

    private fun runRec(crop: Bitmap, idx: Int, smart: Boolean, cb: (String) -> Unit) {
        val w = crop.width; val hh = crop.height
        rec(idx).process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { cb(if (smart) smartText(it, w, hh) else it.text) }
            .addOnFailureListener { cb("") }
    }

    // Texto que no cambia (logos, nombres, botones, títulos) se aprende en los primeros segundos y se ignora
    private class Seen(var first: Long, var last: Long)
    private val seenLines = HashMap<String, Seen>()
    @Volatile private var learningUntil = 0L

    private fun isStatic(key: String, now: Long): Boolean {
        val s = seenLines[key]
        if (s == null) { seenLines[key] = Seen(now, now); return false }
        if (now - s.last > 2000) s.first = now      // desapareció un rato: vuelve a contar como nuevo
        s.last = now
        return now - s.first > 3000
    }

    // Pantalla completa: solo texto CENTRADO, que CAMBIA, y el más bajo (los subtítulos del video)
    private fun smartText(t: com.google.mlkit.vision.text.Text, w: Int, hh: Int): String {
        val now = SystemClock.uptimeMillis()
        if (seenLines.size > 300) seenLines.entries.removeAll { now - it.value.last > 10000 }
        val fresh = t.textBlocks.flatMap { it.lines }.filter { l ->
            val b = l.boundingBox ?: return@filter false
            !isStatic(norm(l.text) + "@" + (b.centerY() * 20 / hh), now)
        }
        if (now < learningUntil) return ""
        val lines = fresh.filter { l ->
            val b = l.boundingBox!!
            val cx = (b.left + b.right) / 2f
            val cy = (b.top + b.bottom) / 2f
            Math.abs(cx - w / 2f) <= 0.2f * w && cy >= 0.08f * hh && cy <= 0.95f * hh
        }.sortedBy { it.boundingBox!!.top }
        if (lines.isEmpty()) return ""
        var group = mutableListOf(lines[0])
        for (i in 1 until lines.size) {
            val prev = lines[i - 1].boundingBox!!; val cur = lines[i].boundingBox!!
            val lh = maxOf(prev.height(), cur.height())
            if (cur.top - prev.bottom > 1.2f * lh) group = mutableListOf()
            group.add(lines[i])
        }
        return group.joinToString("\n") { it.text }
    }

    private fun recognize(crop: Bitmap, idx: Int, smart: Boolean, done: (String, Int) -> Unit) {
        runRec(crop, idx, smart) { t ->
            if (!auto || effScript(t) != 2) { done(t, idx); return@runRec }
            when (idx) {
                1 -> runRec(crop, 2, smart) { t2 -> if (effScript(t2) == 2) done(t2, 2) else done(t, 1) }
                2 -> runRec(crop, 1, smart) { t1 -> if (effScript(t1) == 1) done(t1, 1) else done(t, 2) }
                else -> done(t, idx)
            }
        }
    }

    // Escritura del texto dando prioridad a las líneas no latinas (así el texto de la app no tapa los subtítulos)
    private fun effScript(t: String): Int {
        val lines = t.split("\n").filter { it.isNotBlank() }
        val nl = lines.filter { scriptOf(it) in 1..4 }
        return scriptOf(if (nl.isNotEmpty()) nl.joinToString(" ") else t)
    }

    private fun scriptOfLang(l: String) = when (l) { "ja" -> 1; "zh" -> 2; "ko" -> 3; "hi" -> 4; else -> 0 }

    // 0 latino, 1 japonés (kana), 2 chino (solo Han), 3 coreano, 4 hindi, -1 nada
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
        return when (best) {
            lat -> 0
            cjk -> if (kana > 0) 1 else 2
            hang -> 3
            else -> 4
        }
    }

    // ---- Lectura y traducción ----
    private val timeRe = Regex("\\d{1,2}:\\d{2}(:\\d{2})?")
    private val junkRe = Regex("[^\\p{L}\\p{M}\\p{N} .,!?'¿¡:;-]")
    private val keepSingle = setOf("a", "A", "I", "e", "o", "y", "à", "è", "é")

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun sim(a: String, b: String): Double {
        val x = norm(a); val y = norm(b)
        val m = maxOf(x.length, y.length)
        if (m == 0) return 1.0
        return 1.0 - lev(x, y).toDouble() / m
    }

    // Quita símbolos raros del OCR y letras sueltas (la voz las deletrea)
    private fun tidy(s: String, cjk: Boolean = false): String {
        val t = s.replace(junkRe, " ")
        if (cjk) return t.split(" ").filter { it.isNotBlank() }.joinToString(" ")
        return t.split(" ").filter { w ->
            val core = w.trim('.', ',', '!', '?', ':', ';', '-', '\'', '¿', '¡')
            core.isNotEmpty() && (core.length > 1 || core.any { it.isDigit() } || core in keepSingle)
        }.joinToString(" ")
    }

    // Si todo viene en MAYÚSCULAS la voz deletrea: lo pasamos a minúsculas normales
    private fun fixCase(s: String): String {
        val letters = s.filter { it.isLetter() }
        if (letters.length < 3) return s
        if (letters.count { it.isUpperCase() }.toDouble() / letters.length < 0.7) return s
        val sb = StringBuilder(); var cap = true
        for (c in s.lowercase()) {
            if (cap && c.isLetter()) { sb.append(c.uppercaseChar()); cap = false } else sb.append(c)
            if (c == '.' || c == '!' || c == '?') cap = true
        }
        return sb.toString()
    }

    private fun speakable(es: String): String = tidy(es).split(" ").joinToString(" ") { w ->
        val l = w.filter { it.isLetter() }
        if (l.length >= 2 && l.all { it.isUpperCase() }) w.lowercase() else w
    }

    private fun lineOk(l: String): Boolean {
        val n = l.count { it.isLetter() }
        return n >= 2 || (n >= 1 && l.any { it in '\u0900'..'\u097F' })
    }

    private fun emptyResult(msg: String) {
        read = msg
        emptyCount++; stable = 0; lastCand = ""; emptyTicks++
        if (emptyCount >= 3) lastSpoken = ""
        if (auto && emptyTicks >= 4) scanIdx = (scanIdx + 1) % 5   // busca el idioma probando otros lectores
        publish()
    }

    private fun readerName(i: Int) = listOf("Latino", "Japonés", "Chino", "Coreano", "Hindi").getOrElse(i) { "?" }

    private fun onOcr(raw: String, used: Int) {
        if (!alive) return
        readerInfo = readerName(used) + if (auto) " (automático)" else " (fijo)"
        if (state.startsWith("Aprendiendo") && SystemClock.uptimeMillis() >= learningUntil) {
            state = if (auto) "Buscando subtítulos (idioma automático)..." else "Leyendo subtítulos..."; publish(true)
        }
        val lines = raw.split("\n").map { it.replace(timeRe, "").trim() }.filter { lineOk(it) }
        val latin = lines.filter { scriptOf(it) == 0 }
        val id = langId
        if (!auto || id == null || latin.isEmpty() || readSpanish || !(zone == 3 || zone == 4)) { processLines(raw, lines, used); return }
        // En español = casi siempre texto de la propia app (botones, avisos): se descarta línea por línea
        val results = HashMap<String, String>()
        var left = latin.size
        for (l in latin) {
            id.identifyLanguage(l).addOnCompleteListener { t ->
                results[l] = if (t.isSuccessful) (t.result ?: "und") else "und"
                left--
                if (left == 0) {
                    val kept = lines.filter { scriptOf(it) != 0 || results[it] != "es" }
                    if (kept.isEmpty()) emptyResult("(solo texto en español de la app: ${raw.replace("\n", " / ").take(60)})")
                    else processLines(raw, kept, used)
                }
            }
        }
    }

    private fun processLines(raw: String, lines: List<String>, used: Int) {
        if (!alive) return
        val nonLatin = lines.filter { scriptOf(it) in 1..4 }
        val joined = (if (nonLatin.isNotEmpty()) nonLatin else lines).joinToString(" ")
        val script = scriptOf(joined)
        if (script < 0) { emptyResult(if (raw.isBlank()) "(nada en la zona)" else raw.replace("\n", " / ").take(150)); return }
        // Texto latino lo acepta cualquier lector; los demás solo si el lector es el de su escritura
        if (auto && script != 0 && used != script) { emptyResult("(descartado: ${raw.replace("\n", " / ").take(80)})"); return }
        if (auto && script == 0 && SystemClock.uptimeMillis() < noiseUntil) { emptyResult("(texto de la app ignorado)"); return }
        val cand = fixCase(tidy(joined, script in 1..3))
        if (cand.isBlank()) { emptyResult("(nada en la zona)"); return }
        read = raw.replace("\n", " / ").take(150)
        emptyCount = 0; emptyTicks = 0
        if (auto) { scriptIdx = script; scanIdx = script }
        stable = if (lastCand.isNotEmpty() && sim(cand, lastCand) >= 0.9) stable + 1 else 1
        lastCand = cand
        if (stable >= 2 && sim(cand, lastSpoken) < 0.85) { lastSpoken = cand; identify(cand, script) }
        publish()
    }

    // ---- Idioma ----
    private fun settleLatin(c: String): String {
        if (c == "es") { lastLatin = "es"; latinCand = ""; latinVotes = 0; return "es" }
        val code = c.substringBefore("-")
        if (c == "und" || c.contains("-") || TranslateLanguage.fromLanguageTag(code) == null) return lastLatin
        if (code == lastLatin) { latinVotes = 0; latinCand = ""; return lastLatin }
        if (code == latinCand) latinVotes++ else { latinCand = code; latinVotes = 1 }
        if (latinVotes >= 2) { lastLatin = code; latinCand = ""; latinVotes = 0 }
        return lastLatin
    }

    private fun identify(cand: String, script: Int) {
        if (!auto) { deliver(src, cand); return }
        when (script) {
            1 -> deliver("ja", cand)
            2 -> deliver("zh", cand)
            3 -> deliver("ko", cand)
            4 -> deliver("hi", cand)
            else -> langId?.identifyLanguage(cand)
                ?.addOnSuccessListener { c -> deliver(settleLatin(c), cand) }
                ?.addOnFailureListener { deliver(lastLatin, cand) }
        }
    }

    private fun deliver(l: String, cand: String) {
        if (!alive) return
        if (l == "es") {
            if (readSpanish) {   // el usuario quiere oírlos: se leen tal cual
                lang = "es"; setLangText(); spoken = cand; publish(true); speak(speakable(cand)); return
            }
            if (zone == 3 || zone == 4) noiseUntil = SystemClock.uptimeMillis() + 4000
            spoken = "(ya está en español, no se lee)"; publish(true); return
        }
        lang = l; setLangText()
        if (TranslateLanguage.fromLanguageTag(l) == null) {
            spoken = "(no puedo traducir este idioma: ${langName(l)})"; publish(true); return
        }
        if (l in modelReady) translateNow(l, cand) else ensureModel(l, cand)
    }

    private fun translatorFor(l: String): Translator = translators.getOrPut(l) {
        Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.fromLanguageTag(l)!!)
            .setTargetLanguage(TranslateLanguage.SPANISH).build())
    }

    // Baja el idioma de traducción la primera vez que se necesita
    private fun ensureModel(l: String, text: String?) {
        if (TranslateLanguage.fromLanguageTag(l) == null || l == "es") return
        if (l in modelReady) { if (text != null) translateNow(l, text); return }
        if (text != null) { waitLang = l; waitText = text }
        if (!downloading.add(l)) return
        if (text != null) { state = "Bajando traducción de ${langName(l)} (necesita internet)..."; publish(true) }
        translatorFor(l).downloadModelIfNeeded()
            .addOnSuccessListener {
                modelReady.add(l); downloading.remove(l)
                state = "Leyendo subtítulos..."; publish(true)
                val w = waitText
                if (waitLang == l && w != null) { waitText = null; translateNow(l, w) }
            }
            .addOnFailureListener {
                downloading.remove(l)
                state = "No se pudo bajar la traducción de ${langName(l)}: ${it.message}"; publish(true)
            }
    }

    private fun translateNow(l: String, text: String) {
        translatorFor(l).translate(text)
            .addOnSuccessListener { es -> spoken = es; publish(true); speak(speakable(es)) }
            .addOnFailureListener { spoken = "ERROR al traducir: ${it.message}"; publish(true) }
    }

    // ---- Voz ----
    private fun speak(es: String) {
        if (!ttsReady || es.isBlank()) return
        if (pending > 3) { tts?.stop(); pending = 0 }
        pending++
        updateRate()
        requestDuck()
        tts?.speak(es, TextToSpeech.QUEUE_ADD, null, "u" + System.nanoTime())
    }

    private fun utteranceEnded() {
        pending = maxOf(0, pending - 1); updateRate()
        if (pending == 0) h.postDelayed({ if (pending == 0) releaseDuck() }, 500)
    }

    // Pide a Android que baje el volumen del video mientras habla la traducción
    private fun requestDuck() {
        if (audioMode != 0 || hasFocus) return
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs).setWillPauseWhenDucked(false).setOnAudioFocusChangeListener { }.build()
        focusReq = req
        hasFocus = am?.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun releaseDuck() {
        if (!hasFocus) return
        focusReq?.let { am?.abandonAudioFocusRequest(it) }
        hasFocus = false
    }

    private fun updateRate() { tts?.setSpeechRate((1.0f + 0.12f * maxOf(0, pending - 1)).coerceAtMost(1.4f)) }

    private fun cleanup() {
        alive = false; ready = false
        h.removeCallbacksAndMessages(null)
        bg?.removeCallbacksAndMessages(null)
        thread?.quitSafely(); thread = null; bg = null
        projCb?.let { projection?.unregisterCallback(it) }
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.stop(); projection = null; projCb = null
        for (i in recs.indices) { recs[i]?.close(); recs[i] = null }
        translators.values.forEach { it.close() }
        translators.clear(); modelReady.clear(); downloading.clear()
        waitLang = null; waitText = null
        langId?.close(); langId = null
        releaseDuck()
        tts?.shutdown(); tts = null
        ttsReady = false; pending = 0
    }

    override fun onDestroy() {
        cleanup()
        running = false
        lastReport = "Detenido"
        langText = "🌐 Idioma: —"
        onStatus?.invoke(lastReport)
        onLang?.invoke(langText)
        super.onDestroy()
    }
}
