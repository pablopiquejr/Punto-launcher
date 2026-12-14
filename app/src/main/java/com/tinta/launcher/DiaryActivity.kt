package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.time.LocalDate

/**
 * Diario de bienestar: al final del día apuntas cómo te has sentido y tres cosas (agradecido, a mejorar,
 * a conseguir). Debajo, el resumen de la semana, el mes o el año: gráfica de puntos del ánimo, días buenos,
 * todo lo bueno por lo que diste las gracias y lo que querías conseguir.
 */
class DiaryActivity : Activity() {
    private val cfg by lazy { Config(this) }
    private lateinit var pal: Palette
    private lateinit var box: LinearLayout
    private var scroll: ScrollView? = null

    /** Día que se está escribiendo (hoy, o uno anterior que tocaste para cambiarlo). */
    private var editing: LocalDate = LocalDate.now()
    private var mood = 0
    private var grateful = ""; private var improve = ""; private var goal = ""
    private var span = Diary.Span.WEEK
    private var spanDay: LocalDate = LocalDate.now()

    /** Si el periodo actual aún está vacío (p. ej. un lunes), empieza por el anterior: es el resumen que apetece ver. */
    private fun startDay(s: Diary.Span): LocalDate {
        val now = LocalDate.now()
        if (Diary.summary(this, s, now).days > 0) return now
        val prev = Diary.shift(s, now, -1)
        return if (Diary.summary(this, s, prev).days > 0) prev else now
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        load(LocalDate.now())
        spanDay = startDay(span)
        build()
        Diary.schedule(this)
        // el aviso necesita permiso de notificaciones (Android 13+): se pide una vez
        if (Build.VERSION.SDK_INT >= 33 && cfg.diaryTime >= 0 && !cfg.diaryAsked &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            cfg.diaryAsked = true
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

    private fun load(d: LocalDate) {
        editing = d
        val e = Diary.get(this, d)
        mood = e?.mood ?: 0; grateful = e?.grateful ?: ""; improve = e?.improve ?: ""; goal = e?.goal ?: ""
    }

    private fun build() {
        pal = Wallpapers.byId(cfg.wallpaper).palette
        SystemBars.apply(window, pal.isLight, pal.bg)
        scroll?.let { sv ->
            val y = sv.scrollY
            box.removeAllViews(); fill(); sv.post { sv.scrollTo(0, y) }
            return
        }
        val sv = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        scroll = sv
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(box)
        setContentView(sv)
        sv.setOnApplyWindowInsetsListener { _, ins ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) { val s = ins.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom }
            else { @Suppress("DEPRECATION") run { top = ins.systemWindowInsetTop; bottom = ins.systemWindowInsetBottom } }
            box.setPadding(px(28f), px(36f) + top, px(28f), px(36f) + bottom); ins
        }
        fill()
    }

    private fun dots(size: Float, color: Int) = DotTextView(this).apply { dot = dp(size); this.color = color; accent = pal.accent }
    private fun para(t: String, size: Float, color: Int, top: Float = 0f, raw: Boolean = false) = DotParagraph(this).apply {
        this.raw = raw; text = t; dot = dp(size); this.color = color; setPadding(0, px(top), 0, 0)
    }
    private fun section(t: String) { box.addView(dots(2f, pal.accent).apply { text = t; setPadding(0, px(30f), 0, px(8f)) }) }
    private fun label(t: String) { box.addView(para(t, 1.8f, pal.dim, 18f), LinearLayout.LayoutParams(-1, -2)) }
    private fun button(t: String, accent: Boolean = false, onClick: () -> Unit) {
        box.addView(dots(2.6f, if (accent) pal.accent else pal.fg).apply {
            text = t; fitWidth = true; setPadding(0, px(14f), 0, px(14f)); setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private val days get() = if (I18n.en) listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
        else listOf("LUNES", "MARTES", "MIERCOLES", "JUEVES", "VIERNES", "SABADO", "DOMINGO")
    private val months get() = if (I18n.en) listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        else listOf("ENE", "FEB", "MAR", "ABR", "MAY", "JUN", "JUL", "AGO", "SEP", "OCT", "NOV", "DIC")
    private fun dayName(d: LocalDate) = "${days[d.dayOfWeek.value - 1]} ${d.dayOfMonth} ${months[d.monthValue - 1]}"
    private fun shortDay(d: LocalDate) = "${days[d.dayOfWeek.value - 1].take(3)} ${d.dayOfMonth}"

    private fun fill() {
        box.addView(dots(5f, pal.fg).apply { text = "< DIARIO"; accentChars = setOf(0); fitWidth = true; setOnClickListener { finish() } },
            LinearLayout.LayoutParams(-1, -2))
        val today = LocalDate.now()
        val whenTxt = when (editing) { today -> "HOY"; today.minusDays(1) -> "AYER"; else -> "" }
        box.addView(dots(2.2f, pal.dim).apply {
            raw = true
            text = (if (whenTxt.isNotEmpty()) I18n.tr(whenTxt) + " · " else "") + dayName(editing)
            setPadding(0, px(10f), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))

        // ---- el día
        label("¿COMO TE HAS SENTIDO?")
        val faces = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(10f), 0, 0) }
        for (m in 1..5) faces.addView(MoodFace(this, m, pal, selected = m == mood).apply {
            setOnClickListener { mood = m; build() }
        }, LinearLayout.LayoutParams(0, px(60f), 1f))
        box.addView(faces, LinearLayout.LayoutParams(-1, -2))
        if (mood > 0) box.addView(dots(2.2f, pal.accent).apply { text = Diary.moodName(mood); align = 1; setPadding(0, px(6f), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))

        label("ALGO POR LO QUE ESTAR AGRADECIDO")
        box.addView(field(grateful) { grateful = it }, LinearLayout.LayoutParams(-1, -2))
        label("ALGO QUE PODRIA HABER MEJORADO")
        box.addView(field(improve) { improve = it }, LinearLayout.LayoutParams(-1, -2))
        label("ALGO QUE QUIERO CONSEGUIR")
        box.addView(field(goal) { goal = it }, LinearLayout.LayoutParams(-1, -2))
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(10f)))
        button(if (Diary.get(this, editing) == null) "GUARDAR EL DIA >" else "GUARDAR CAMBIOS >", accent = true) { save() }
        if (editing != today) button("VOLVER A HOY >") { load(today); build() }

        // ---- resumen
        section("RESUMEN")
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((s, n) in listOf(Diary.Span.WEEK to "SEMANA", Diary.Span.MONTH to "MES", Diary.Span.YEAR to "AÑO")) {
            chips.addView(dots(2.4f, if (s == span) pal.accent else pal.dim).apply {
                text = n; setPadding(0, px(8f), px(26f), px(8f))
                setOnClickListener { span = s; spanDay = startDay(s); build() }
            })
        }
        box.addView(chips)
        summary()

        // ---- días anteriores
        val past = Diary.all(this).filter { it.date != editing }.sortedByDescending { it.date }.take(14)
        if (past.isNotEmpty()) {
            section("DIAS ANTERIORES")
            for (e in past) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(0, px(10f), 0, px(10f))
                    setOnClickListener { load(e.date); build(); scroll?.post { scroll?.smoothScrollTo(0, 0) } }
                }
                r.addView(dots(2.2f, pal.fg).apply { raw = true; text = shortDay(e.date) + " · " + I18n.tr(Diary.moodName(e.mood)) },
                    LinearLayout.LayoutParams(-1, -2))
                if (e.grateful.isNotBlank()) r.addView(para(e.grateful, 1.6f, pal.dim, 6f, raw = true), LinearLayout.LayoutParams(-1, -2))
                box.addView(r, LinearLayout.LayoutParams(-1, -2))
            }
        }

        // ---- aviso
        section("AVISO")
        val t = cfg.diaryTime
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, px(8f), 0, px(8f))
            addView(para("AVISO AL FINAL DEL DIA", 1.8f, pal.dim), LinearLayout.LayoutParams(-1, -2))
            addView(para(if (t < 0) "NO" else "%02d:%02d".format(t / 60, t % 60), 3f, pal.fg, 8f), LinearLayout.LayoutParams(-1, -2))
            addView(para("Te recuerda apuntar el día. Los domingos, a final de mes y de año te avisa de que ya tienes el resumen.",
                1.8f, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
            setOnClickListener { pickTime() }
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(para("Todo se guarda solo en este móvil.", 1.5f, pal.dim, 18f), LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * Campo de texto con la letra de puntos: un EditText invisible recibe el teclado (como el buscador del inicio)
     * y encima se ve lo escrito en puntos, con un cursor «_» mientras escribes.
     */
    private fun field(value: String, onChange: (String) -> Unit): View {
        val frame = android.widget.FrameLayout(this)
        val shown = para("", 2f, pal.fg, raw = true).apply { setPadding(0, px(6f), 0, px(8f)); lineGap = 4 }
        val line = View(this).apply { setBackgroundColor(pal.dim); alpha = 0.6f }
        val edit = EditText(this).apply {
            setText(value)
            alpha = 0f; background = null; isCursorVisible = false; textSize = 10f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        fun render() {
            val t = edit.text.toString()
            val focused = edit.hasFocus()
            shown.color = if (t.isEmpty() && !focused) pal.dim else pal.fg
            shown.text = when { focused -> t + "_"; t.isEmpty() -> I18n.tr("Escribe aquí…"); else -> t }
            line.setBackgroundColor(if (focused) pal.accent else pal.dim)
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: ""); render() }
        })
        // lo que ves es el final del texto: el cursor siempre va al final
        edit.setOnFocusChangeListener { _, f -> if (f) edit.setSelection(edit.text.length); render() }
        edit.setOnClickListener { edit.setSelection(edit.text.length) }
        render()
        frame.addView(shown, android.widget.FrameLayout.LayoutParams(-1, -2))
        frame.addView(edit, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(line, android.widget.FrameLayout.LayoutParams(-1, px(1.5f), Gravity.BOTTOM))
        return frame
    }

    private fun save() {
        if (mood == 0) { Toast.makeText(this, I18n.tr("Elige primero cómo te has sentido"), Toast.LENGTH_SHORT).show(); return }
        Diary.save(this, DiaryEntry(editing, mood, grateful.trim(), improve.trim(), goal.trim()))
        Toast.makeText(this, I18n.tr("Día guardado"), Toast.LENGTH_SHORT).show()
        build()
    }

    private fun pickTime() {
        val opts = listOf(-1, 20 * 60, 21 * 60, 21 * 60 + 30, 22 * 60, 22 * 60 + 30, 23 * 60)
        val names = opts.map { if (it < 0) "No avisar" else "%02d:%02d".format(it / 60, it % 60) }
        Dialogs.builder(this, pal.isLight).setTitle("Aviso al final del día")
            .setSingleChoiceItems(names.toTypedArray(), opts.indexOf(cfg.diaryTime)) { d, w ->
                d.dismiss(); cfg.diaryTime = opts[w]; Diary.schedule(this); build()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    /** Resumen del periodo elegido, con flechas para ir a los anteriores. */
    private fun summary() {
        val s = Diary.summary(this, span, spanDay)
        val title = when (span) {
            Diary.Span.WEEK -> "${s.from.dayOfMonth} ${months[s.from.monthValue - 1]} - ${s.to.dayOfMonth} ${months[s.to.monthValue - 1]}"
            Diary.Span.MONTH -> "${months[s.from.monthValue - 1]} ${s.from.year}"
            Diary.Span.YEAR -> "${s.from.year}"
        }
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        nav.addView(dots(3f, pal.accent).apply { text = "<"; setPadding(0, px(12f), px(18f), px(12f))
            setOnClickListener { spanDay = Diary.shift(span, spanDay, -1); build() } })
        nav.addView(dots(2.6f, pal.fg).apply { raw = true; text = title; align = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
        val canNext = Diary.shift(span, spanDay, 1) <= LocalDate.now() || Diary.range(span, Diary.shift(span, spanDay, 1)).first <= LocalDate.now()
        nav.addView(dots(3f, if (canNext) pal.accent else pal.ghost).apply { text = ">"; setPadding(px(18f), px(12f), 0, px(12f))
            setOnClickListener { if (canNext) { spanDay = Diary.shift(span, spanDay, 1); build() } } })
        box.addView(nav, LinearLayout.LayoutParams(-1, -2))

        box.addView(MoodChart(this, s.bars(), pal), LinearLayout.LayoutParams(-1, px(118f)).apply { topMargin = px(6f) })
        if (s.days == 0) {
            box.addView(para(Diary.message(s, null), 2f, pal.dim, 14f, raw = true), LinearLayout.LayoutParams(-1, -2))
            return
        }
        // unas palabras según cómo ha ido (no solo datos)
        val prev = Diary.summary(this, span, Diary.shift(span, spanDay, -1))
        box.addView(para(Diary.message(s, prev), 2f, pal.fg, 16f, raw = true), LinearLayout.LayoutParams(-1, -2))
        val avg = Math.round(s.average)
        box.addView(dots(3.2f, pal.fg).apply {
            raw = true; text = I18n.tr("MEDIA") + ": " + I18n.tr(Diary.moodName(avg)); setPadding(0, px(16f), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(para("${s.days} DE ${s.possible} DIAS APUNTADOS · ${s.goodDays} DIAS BUENOS", 1.8f, pal.dim, 8f),
            LinearLayout.LayoutParams(-1, -2))
        s.best?.let { b ->
            box.addView(para(I18n.tr("MEJOR DIA") + ": " + shortDay(b.date) + " · " + I18n.tr(Diary.moodName(b.mood)), 1.8f, pal.accent, 6f, raw = true),
                LinearLayout.LayoutParams(-1, -2))
        }
        val (gMax, goMax, iMax) = when (span) { Diary.Span.WEEK -> Triple(7, 7, 7); Diary.Span.MONTH -> Triple(31, 10, 6); Diary.Span.YEAR -> Triple(24, 12, 6) }
        list("COSAS BUENAS QUE PASARON", s.grateful.sortedWith(compareByDescending<DiaryEntry> { it.mood }.thenByDescending { it.date })
            .take(gMax).sortedBy { it.date }) { it.grateful }
        list("LO QUE QUERIAS CONSEGUIR", s.goals.takeLast(goMax)) { it.goal }
        list("PARA SEGUIR MEJORANDO", s.improve.takeLast(iMax)) { it.improve }
    }

    private fun list(title: String, es: List<DiaryEntry>, text: (DiaryEntry) -> String) {
        if (es.isEmpty()) return
        box.addView(para(title, 1.8f, pal.accent, 22f), LinearLayout.LayoutParams(-1, -2))
        for (e in es) {
            box.addView(para(shortDay(e.date) + " · " + text(e), 1.6f, pal.fg, 8f, raw = true), LinearLayout.LayoutParams(-1, -2))
        }
    }
}

/** Carita de puntos del ánimo (1 mal … 5 genial). */
class MoodFace(ctx: Context, private val mood: Int, private val pal: Palette, private val selected: Boolean) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mat = Mat(25).also { Glyph.drawMood(it, mood) }
    override fun onDraw(c: Canvas) {
        // la misma carita que en el Glyph, en una matriz redonda de 25×25
        val n = 25
        val p = minOf(width, height) / n.toFloat()
        val x0 = (width - n * p) / 2f; val y0 = (height - n * p) / 2f
        val on = if (selected) pal.accent else pal.fg
        for (y in 0 until n) for (x in 0 until n) {
            if (Math.hypot((x - 12).toDouble(), (y - 12).toDouble()) > 12.3) continue
            val lit = mat.v[y * n + x] > 0f
            paint.color = if (lit) on else pal.ghost
            paint.alpha = if (lit) (if (selected) 255 else 170) else 255
            c.drawCircle(x0 + x * p + p / 2, y0 + y * p + p / 2, p * (if (lit) 0.46f else 0.34f), paint)
        }
    }
}

/** Gráfica de puntos del ánimo: una columna por día (o por mes en el año), de 0 a 5 puntos de alto. */
class MoodChart(ctx: Context, private val bars: List<Pair<String, Float>>, private val pal: Palette) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        if (bars.isEmpty()) return
        val d = resources.displayMetrics.density
        val labelH = 14f * d
        val colW = width.toFloat() / bars.size
        val pitch = minOf(colW * 0.8f, (height - labelH) / 5.5f, 14f * d)
        val r = pitch * 0.36f
        bars.forEachIndexed { i, (lab, v) ->
            val cx = colW * i + colW / 2f
            val lit = Math.round(v)
            for (k in 0 until 5) {
                val cy = height - labelH - pitch / 2f - k * pitch
                paint.color = when { k >= lit -> pal.ghost; lit >= 4 -> pal.accent; else -> pal.fg }
                c.drawCircle(cx, cy, r, paint)
            }
            // números pequeños de los días (en el mes, uno de cada cinco)
            val every = if (bars.size > 12) 5 else 1
            if ((i % every == 0 || i == bars.size - 1)) {
                val dot = 1.1f * d
                val w = lab.length * (DotFont.W + 1) * dot
                var x = cx - w / 2f
                paint.color = pal.dim
                for (ch in lab) {
                    val g = DotFont.glyph(ch)
                    for (rr in 0 until DotFont.H) for (cc in 0 until DotFont.W) if (g[rr * DotFont.W + cc])
                        c.drawCircle(x + cc * dot + dot / 2, height - labelH + 3 * d + rr * dot, dot * 0.42f, paint)
                    x += (DotFont.W + 1) * dot
                }
            }
        }
    }
}
