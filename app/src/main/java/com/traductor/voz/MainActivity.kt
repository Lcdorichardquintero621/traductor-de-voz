package com.traductor.voz

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*

class MainActivity : Activity() {
    // Colores tomados de la imagen de las aves
    private val BG = Color.parseColor("#DBF5C9")
    private val INK = Color.parseColor("#25303F")
    private val RED = Color.parseColor("#FD360D")
    private val BLUE = Color.parseColor("#1D5EC4")
    private val TEAL = Color.parseColor("#247066")
    private val YELLOW = Color.parseColor("#F0CE14")
    private val PURPLE = Color.parseColor("#AF5FBE")
    private val LEAF = Color.parseColor("#9CC38D")

    private lateinit var btn: Button
    private lateinit var status: TextView
    private lateinit var banner: TextView
    private lateinit var testImg: ImageView
    private lateinit var testOut: TextView
    private var imageTest: ImageTest? = null
    private lateinit var useZoneBtn: Button
    private var zoneSpinner: Spinner? = null
    private var topBar: SeekBar? = null
    private var botBar: SeekBar? = null
    private var readEs = true
    private val langs = listOf("auto" to "Idioma: automático (recomendado)", "en" to "Subtítulos en inglés", "ja" to "Subtítulos en japonés 日本語",
        "zh" to "Subtítulos en chino 中文", "ko" to "Subtítulos en coreano 한국어",
        "hi" to "Subtítulos en hindi हिन्दी", "vi" to "Subtítulos en vietnamita",
        "id" to "Subtítulos en indonesio", "pt" to "Subtítulos en portugués",
        "fr" to "Subtítulos en francés", "it" to "Subtítulos en italiano", "de" to "Subtítulos en alemán")
    private val zones = listOf("Zona: automática (vertical y horizontal)", "Zona: horizontal (pantalla completa)",
        "Zona: vertical (video arriba)", "Zona: toda la pantalla",
        "Zona: pantalla completa, solo texto centrado (Facebook, TikTok)", "Zona: personalizada (yo elijo)")
    private val audios = listOf("Audio: bajar el volumen del anime mientras habla (recomendado)",
        "Audio: voz por el volumen de alarma (independiente)", "Audio: sin cambios")
    private var selAudio = 0
    private var selLang = 0
    private var selZone = 0
    private var seekTop = 55
    private var seekBot = 90
    private var customBox: LinearLayout? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun box(fill: Int, stroke: Int, radius: Int, strokeDp: Int = 2) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); setStroke(dp(strokeDp), stroke)
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun ring(res: Int, color: Int): View {
        val img = ImageView(this).apply { setImageResource(res); scaleType = ImageView.ScaleType.CENTER_CROP }
        return FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(3), color) }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(img, FrameLayout.LayoutParams(dp(64), dp(64)))
        }
    }

    private fun spinner(items: List<String>, onSel: (Int) -> Unit): View {
        val sp = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { onSel(pos) }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        return LinearLayout(this).apply {
            background = box(Color.WHITE, LEAF, 14)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            addView(sp, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(24), dp(18), dp(24)) }

        // Cabecera: aves + nombre de la app
        val title = SpannableString("Traductor de Película").apply {
            setSpan(ForegroundColorSpan(RED), 0, 9, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(BLUE), 9, 13, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(TEAL), 13, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ring(R.drawable.ave1, YELLOW))
        header.addView(TextView(this).apply {
            text = title; textSize = 24f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(ring(R.drawable.ave2, RED))
        // Arriba: menú de engranaje con la versión y el registro de cambios
        val gearRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        gearRow.addView(TextView(this).apply {
            text = "v${VersionLog.VERSION}"; textSize = 13f; setTextColor(TEAL); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(10), 0)
        })
        gearRow.addView(TextView(this).apply {
            text = "⚙"; textSize = 26f; setTextColor(TEAL); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(2), TEAL) }
            setOnClickListener { showVersionMenu() }
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        root.addView(gearRow, lp())
        root.addView(header, lp(4))

        root.addView(TextView(this).apply {
            text = "♪ Subtítulos que hablan español ♫"; textSize = 14f; setTextColor(PURPLE)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }, lp(8))

        root.addView(TextView(this).apply {
            text = "1. Toca Empezar y acepta compartir TODA la pantalla.\n" +
                "2. Abre tu video con subtítulos (en vertical o en horizontal, de cualquier app).\n" +
                "3. Espera unos 7 segundos mientras la app aprende qué texto de la pantalla es fijo. Después lee cada subtítulo, también los que ya están en español, y te lo dice en voz alta."
            textSize = 14f; setTextColor(INK)
            background = box(Color.WHITE, YELLOW, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }, lp(16))

        root.addView(spinner(langs.map { it.second }) { selLang = it }, lp(14))
        val zv = spinner(zones) { selZone = it; customBox?.visibility = if (it == 5) View.VISIBLE else View.GONE }
        zoneSpinner = (zv as LinearLayout).getChildAt(0) as Spinner
        root.addView(zv, lp(8))

        // Zona personalizada: 0 % es arriba y 100 % es abajo
        val lbl = TextView(this).apply { textSize = 13f; setTextColor(INK) }
        fun upd() { lbl.text = "Leer desde el $seekTop % hasta el $seekBot % de la altura de la pantalla (0 % = arriba, 100 % = abajo)" }
        fun bar(start: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
            max = 100; progress = start
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { onChange(p); upd() }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val zoneBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(Color.WHITE, LEAF, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
            addView(lbl)
            addView(TextView(this@MainActivity).apply { text = "Desde (arriba)"; textSize = 12f; setTextColor(INK) })
            addView(bar(seekTop) { seekTop = it }.also { topBar = it })
            addView(TextView(this@MainActivity).apply { text = "Hasta (abajo)"; textSize = 12f; setTextColor(INK) })
            addView(bar(seekBot) { seekBot = it }.also { botBar = it })
        }
        customBox = zoneBox
        upd()
        root.addView(zoneBox, lp(8))
        root.addView(spinner(audios) { selAudio = it }, lp(8))

        btn = Button(this).apply {
            textSize = 18f; isAllCaps = false; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            stateListAnimator = null
            setOnClickListener { if (TranslatorService.running) stopSvc() else start() }
        }
        root.addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)).apply { topMargin = dp(16) })

        val testBtn = Button(this).apply {
            text = "🧪 Probar con una captura (ver qué lee la app)"; isAllCaps = false; textSize = 14f
            setTextColor(TEAL); stateListAnimator = null
            background = box(Color.WHITE, TEAL, 24)
            setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }, 30) }
        }
        root.addView(testBtn, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        testImg = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        testOut = TextView(this).apply {
            textSize = 13f; typeface = Typeface.MONOSPACE; setTextColor(INK)
            background = box(Color.WHITE, LEAF, 16); setPadding(dp(12), dp(10), dp(12), dp(10)); visibility = View.GONE
        }
        root.addView(testImg, lp(10))
        root.addView(testOut, lp(8))
        useZoneBtn = Button(this).apply {
            isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE); stateListAnimator = null
            background = box(TEAL, TEAL, 24, 0); visibility = View.GONE
            setOnClickListener {
                val z = tag as? Pair<*, *> ?: return@setOnClickListener
                seekTop = ((z.first as Float) * 100).toInt(); seekBot = ((z.second as Float) * 100).toInt()
                topBar?.progress = seekTop; botBar?.progress = seekBot
                zoneSpinner?.setSelection(5)
                Toast.makeText(this@MainActivity, "Zona guardada: $seekTop %–$seekBot %", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(useZoneBtn, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })

        banner = TextView(this).apply {
            textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(INK); gravity = Gravity.CENTER
            background = box(Color.parseColor("#FFF3B0"), YELLOW, 18)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        root.addView(banner, lp(16))

        root.addView(TextView(this).apply {
            text = "🎬 Lo que está pasando"; textSize = 14f; setTextColor(TEAL); typeface = Typeface.DEFAULT_BOLD
        }, lp(18))
        status = TextView(this).apply {
            textSize = 14f; typeface = Typeface.MONOSPACE; setTextColor(INK)
            background = box(Color.WHITE, LEAF, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        root.addView(status, lp(6))

        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })
    }

    override fun onResume() {
        super.onResume()
        TranslatorService.onStatus = { status.text = it; refresh() }
        TranslatorService.onLang = { banner.text = it }
        status.text = TranslatorService.lastReport
        banner.text = TranslatorService.langText
        refresh()
    }

    override fun onPause() {
        super.onPause()
        TranslatorService.onStatus = null
        TranslatorService.onLang = null
    }

    override fun onDestroy() { imageTest?.close(); super.onDestroy() }

    private fun showVersionMenu() {
        val body = TextView(this).apply {
            textSize = 14f; setTextColor(INK); setPadding(dp(20), dp(8), dp(20), dp(8))
            text = VersionLog.ENTRIES.joinToString("\n\n") { "Versión ${it.first}\n${it.second}" }
        }
        AlertDialog.Builder(this)
            .setTitle("⚙  Versión ${VersionLog.VERSION}")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun refresh() {
        val on = TranslatorService.running
        btn.text = if (on) "■  Detener" else "▶  Empezar"
        val c = if (on) RED else TEAL
        btn.background = box(c, c, 28, 0)
    }

    private fun start() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1); return
        }
        launchCapture()
    }

    private fun launchCapture() {
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mgr.createScreenCaptureIntent(), 20)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        launchCapture()
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 30) {
            val uri = data?.data
            if (res == RESULT_OK && uri != null) {
                imageTest?.close()
                val t = ImageTest(this); imageTest = t
                testOut.visibility = View.VISIBLE
                t.run(uri, selZone, seekTop / 100f, seekBot / 100f) { text, bmp ->
                    testOut.text = text
                    val sg = t.suggestion
                    if (sg != null) {
                        useZoneBtn.tag = sg
                        useZoneBtn.text = "✅ Usar esta zona para leer en vivo (${(sg.first * 100).toInt()}–${(sg.second * 100).toInt()} %)"
                        useZoneBtn.visibility = View.VISIBLE
                    } else useZoneBtn.visibility = View.GONE
                    if (bmp != null) { testImg.setImageBitmap(bmp); testImg.visibility = View.VISIBLE }
                }
            }
            return
        }
        if (req != 20) return
        if (res == RESULT_OK && data != null) {
            startForegroundService(Intent(this, TranslatorService::class.java)
                .putExtra(TranslatorService.EXTRA_CODE, res)
                .putExtra(TranslatorService.EXTRA_DATA, data)
                .putExtra(TranslatorService.EXTRA_SRC, langs[selLang].first)
                .putExtra(TranslatorService.EXTRA_ZONE, selZone)
                .putExtra(TranslatorService.EXTRA_TOP, seekTop / 100f)
                .putExtra(TranslatorService.EXTRA_BOT, seekBot / 100f)
                .putExtra(TranslatorService.EXTRA_AUDIO, selAudio)
                .putExtra(TranslatorService.EXTRA_ES, readEs))
            TranslatorService.running = true
            refresh()
        } else {
            Toast.makeText(this, "Necesito el permiso para capturar la pantalla", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopSvc() {
        stopService(Intent(this, TranslatorService::class.java))
        refresh()
    }
}
