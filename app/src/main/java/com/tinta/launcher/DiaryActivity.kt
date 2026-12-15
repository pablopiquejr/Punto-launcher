package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
        // desde la notificación se abre el día pendiente (hoy o ayer)
        val asked = intent?.getStringExtra(Diary.EXTRA_DATE)?.let { try { LocalDate.parse(it) } catch (_: Exception) { null } }
        load(asked?.takeIf { !it.isAfter(LocalDate.now()) } ?: LocalDate.now())
        spanDay = startDay(span)
        // desde la notificación de un resumen se abre ese periodo
        intent?.getStringExtra(DiarySummaries.EXTRA_SPAN)?.let { n -> Diary.Span.entries.firstOrNull { it.name == n } }?.let { sp ->
            span = sp
            intent?.getStringExtra(DiarySummaries.EXTRA_DAY)?.let { try { LocalDate.parse(it) } catch (_: Exception) { null } }?.let { spanDay = it }
        }
        DiarySummaries.listeners.add(onSummary)
        // «Escribir hoy» (el acceso directo): siempre el día de hoy y, si ya pusiste el ánimo, el teclado en lo que falta
        val writeToday = intent?.component?.className == WRITE_TODAY
        if (writeToday) load(LocalDate.now())
        build()
        if (writeToday && mood > 0) firstEmpty?.let { e -> e.post {
            e.requestFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(e, 0)
        } }
        Diary.schedule(this)
        autoModel()
        // el aviso necesita permiso de notificaciones (Android 13+): se pide una vez
        if (Build.VERSION.SDK_INT >= 33 && cfg.diaryTime >= 0 && !cfg.diaryAsked &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            cfg.diaryAsked = true
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

    /** Lo que escribiste en otro día sin elegir aún el ánimo (no se pierde al cambiar de día). */
    private val drafts = HashMap<LocalDate, DiaryEntry>()

    private fun load(d: LocalDate) {
        editing = d
        val e = drafts[d] ?: Diary.get(this, d)
        mood = e?.mood ?: 0; grateful = e?.grateful ?: ""; improve = e?.improve ?: ""; goal = e?.goal ?: ""
    }

    /**
     * Ir a otro día. Lo que habías cambiado no se pierde: si ya elegiste el ánimo se guarda solo;
     * si no, se queda como borrador hasta que vuelvas a ese día.
     */
    private fun goTo(d: LocalDate) {
        val day = minOf(d, LocalDate.now())
        if (day == editing) { scroll?.post { scroll?.smoothScrollTo(0, 0) }; return }
        val cur = DiaryEntry(editing, mood, grateful.trim(), improve.trim(), goal.trim())
        val stored = Diary.get(this, editing)
        val blank = cur.mood == 0 && cur.grateful.isEmpty() && cur.improve.isEmpty() && cur.goal.isEmpty()
        when {
            cur == stored || (stored == null && blank) -> drafts.remove(editing)
            cur.mood > 0 -> {
                Diary.save(this, cur); Diary.refresh(this); DiarySummaries.onDayDone(this, cur.date); drafts.remove(editing)
                Toast.makeText(this, I18n.tr("Guardado") + ": " + shortDay(cur.date), Toast.LENGTH_SHORT).show()
            }
            else -> drafts[editing] = cur
        }
        load(day); build()
        scroll?.post { scroll?.smoothScrollTo(0, 0) }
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
        firstEmpty = null
        box.addView(dots(5f, pal.fg).apply { text = "< DIARIO"; accentChars = setOf(0); fitWidth = true; setOnClickListener { finish() } },
            LinearLayout.LayoutParams(-1, -2))
        val today = LocalDate.now()
        val whenTxt = when (editing) { today -> "HOY"; today.minusDays(1) -> "AYER"; else -> "" }
        // el día que escribes, con flechas para ir al anterior o al siguiente
        val dayNav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4f), 0, 0) }
        dayNav.addView(dots(3f, pal.accent).apply { text = "<"; setPadding(0, px(12f), px(18f), px(12f))
            contentDescription = I18n.tr("Día anterior"); setOnClickListener { goTo(editing.minusDays(1)) } })
        dayNav.addView(dots(2.4f, if (editing == today) pal.fg else pal.accent).apply {
            raw = true; align = 1
            text = (if (whenTxt.isNotEmpty()) I18n.tr(whenTxt) + " · " else "") + dayName(editing)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val canNext = editing < today
        dayNav.addView(dots(3f, if (canNext) pal.accent else pal.ghost).apply { text = ">"; setPadding(px(18f), px(12f), 0, px(12f))
            contentDescription = I18n.tr("Día siguiente"); setOnClickListener { if (canNext) goTo(editing.plusDays(1)) } })
        box.addView(dayNav, LinearLayout.LayoutParams(-1, -2))
        if (editing != today) box.addView(para(I18n.tr("Estás escribiendo") + " " + (if (whenTxt.isNotEmpty()) I18n.tr(whenTxt).lowercase() + ", " else "") +
            dayName(editing).lowercase() + ". " + I18n.tr("Toca > para avanzar o VOLVER A HOY."), 1.6f, pal.dim, 2f, raw = true), LinearLayout.LayoutParams(-1, -2))
        // ¿se te pasó ayer? un atajo claro
        val yesterday = today.minusDays(1)
        if (editing == today && Diary.get(this, yesterday) == null && drafts[yesterday] == null)
            box.addView(dots(2.2f, pal.accent).apply {
                raw = true; fitWidth = true; setPadding(0, px(8f), 0, px(4f))
                text = I18n.tr("¿TE FALTA AYER?") + " " + I18n.tr("ESCRIBIR") + " " + shortDay(yesterday) + " >"
                setOnClickListener { goTo(yesterday) }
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
        if (editing != today) button("VOLVER A HOY >") { goTo(today) }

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
                    setOnClickListener { goTo(e.date) }
                }
                r.addView(dots(2.2f, pal.fg).apply { raw = true; text = shortDay(e.date) + " · " + I18n.tr(Diary.moodName(e.mood)) },
                    LinearLayout.LayoutParams(-1, -2))
                if (e.grateful.isNotBlank()) r.addView(para(e.grateful, 1.6f, pal.dim, 6f, raw = true), LinearLayout.LayoutParams(-1, -2))
                box.addView(r, LinearLayout.LayoutParams(-1, -2))
            }
        }

        // ---- resumen con IA
        section("RESUMEN CON IA")
        aiBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(aiBox, LinearLayout.LayoutParams(-1, -2))
        fillAi()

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
        box.addView(para(if (DiaryAi.mode(this) == DiaryAi.Mode.CLOUD)
            "Todo se guarda solo en este móvil. Para el resumen con Gemini se envía a Google el texto de ese periodo."
            else "Todo se guarda solo en este móvil.", 1.5f, pal.dim, 18f), LinearLayout.LayoutParams(-1, -2))
    }

    // ---------------------------------------------------------------- resumen con IA
    /** Al acabar un resumen en segundo plano, se repinta la pantalla. */
    private val onSummary: () -> Unit = { ui.post { if (!isFinishing && !isDestroyed) build() } }
    private val ui = Handler(Looper.getMainLooper())
    private var aiBox: LinearLayout? = null
    companion object {
        private const val REQ_MODEL = 41
        /** El acceso directo «Escribir hoy» (activity-alias del manifiesto). */
        const val WRITE_TODAY = "com.tinta.launcher.WriteToday"
    }
    private var polling = false
    /** Había una copia o descarga en marcha la última vez que se pintó el apartado. */
    private var wasBusy = false

    override fun onResume() { super.onResume(); if (aiBox != null) refreshAi() }

    override fun onDestroy() { DiarySummaries.listeners.remove(onSummary); ui.removeCallbacksAndMessages(null); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_MODEL || resultCode != RESULT_OK || uri == null) return
        importModel(uri)
    }

    private fun importModel(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        val store = DiaryAi.store(applicationContext)
        ModelJobs.run("GUARDANDO EL MODELO…") { store.import(uri, it) }
        wasBusy = true
        refreshAi()
    }

    private fun pickModel() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_MODEL)
        } catch (_: Exception) {
            Toast.makeText(this, I18n.tr("No hay selector de archivos"), Toast.LENGTH_SHORT).show()
        }
    }

    /** Vuelve a pintar solo el apartado de la IA (sin tocar los campos que estás escribiendo). */
    private fun refreshAi() {
        val b = aiBox ?: return
        val busy = ModelJobs.busy
        // al terminar una copia, el resumen de arriba también cambia
        if (wasBusy && !busy) { wasBusy = false; build(); return }
        b.removeAllViews(); fillAi()
    }

    private fun poll() {
        if (polling) return
        polling = true
        ui.postDelayed({ polling = false; if (!isFinishing && !isDestroyed) refreshAi() }, 1000)
    }

    private fun aiAdd(v: View) { aiBox?.addView(v, LinearLayout.LayoutParams(-1, -2)) }
    private fun aiLink(t: String, color: Int, onClick: () -> Unit) = aiAdd(dots(2.2f, color).apply {
        text = t; setPadding(0, px(12f), 0, px(6f)); setOnClickListener { onClick() }
    })

    private fun bar(p: Float) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; setPadding(0, px(8f), 0, px(4f))
        addView(View(context).apply { setBackgroundColor(pal.accent) }, LinearLayout.LayoutParams(0, px(4f), p.coerceIn(0f, 1f)))
        addView(View(context).apply { setBackgroundColor(pal.ghost) }, LinearLayout.LayoutParams(0, px(4f), 1f - p.coerceIn(0f, 1f)))
    }

    /** Elegir modo (privado / nube / sin IA) y, en el privado, el estado del modelo. */
    private fun fillAi() {
        val mode = DiaryAi.mode(this)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(4f), 0, 0) }
        for ((m, n) in listOf(DiaryAi.Mode.LOCAL to "PRIVADO", DiaryAi.Mode.CLOUD to "NUBE", DiaryAi.Mode.OFF to "SIN IA")) {
            chips.addView(dots(2.4f, if (m == mode) pal.accent else pal.dim).apply {
                text = n; setPadding(0, px(8f), px(24f), px(8f))
                setOnClickListener { chooseMode(m) }
            })
        }
        aiAdd(chips)
        if (mode == DiaryAi.Mode.LOCAL) aiBox?.let { langChips(it, 10f) }
        when (mode) {
            DiaryAi.Mode.LOCAL -> localModel()
            DiaryAi.Mode.CLOUD -> {
                aiAdd(para("La IA de Google (Gemini) escribe el resumen con tu clave. Se envía a Google el texto del periodo que miras.",
                    1.8f, pal.dim, 8f))
                val has = DiaryAi.geminiKey(this).isNotBlank()
                aiAdd(para(if (has) "GEMINI · CON CLAVE" else "GEMINI · SIN CLAVE", 2.6f, if (has) pal.fg else pal.accent, 12f))
                aiLink(if (has) "CAMBIAR CLAVE >" else "PONER CLAVE >", pal.accent) { askGemini() }
            }
            DiaryAi.Mode.OFF -> aiAdd(para("Sin IA: ves el resumen sencillo, hecho con tus datos.", 1.8f, pal.dim, 8f))
        }
    }

    /** WiFi u otra red sin límite de datos (el modelo ocupa cientos de MB). */
    private fun unmetered(): Boolean = try {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    } catch (_: Exception) { false }

    /** Con WiFi descarga sin más; con datos móviles pregunta antes (el modelo ocupa cientos de MB). */
    private fun withData(then: () -> Unit) {
        if (unmetered()) { then(); return }
        Dialogs.builder(this, pal.isLight).setTitle("Estás con datos móviles")
            .setMessage(I18n.tr("El modelo ocupa unos") + " " + LocalModelStore.DEFAULT_SIZE + ". " + I18n.tr("¿Lo descargo ahora con tus datos o espero a que tengas WiFi?"))
            .setPositiveButton("Descargar con datos") { _, _ -> then() }
            .setNegativeButton("Esperar al WiFi", null).show()
    }

    private fun startDownload(link: String) {
        val store = DiaryAi.store(applicationContext)
        ModelJobs.run("DESCARGANDO EL MODELO…") { store.download(link, store.token(), it) }
        wasBusy = true
        refreshAi()
    }

    /**
     * La primera vez, con WiFi, el modelo recomendado se baja solo (no hace falta hacer nada).
     * Si el modelo pide aceptar su licencia, se explica cómo una sola vez.
     */
    private fun autoModel() {
        val store = DiaryAi.store(this)
        val p = getSharedPreferences("tinta_diario", 0)
        if (DiaryAi.mode(this) != DiaryAi.Mode.LOCAL || ModelJobs.busy) return
        if (store.readyModel() != null) { upgradeModel(); return }
        if (p.getBoolean("autoModelTried", false)) return
        if (unmetered()) {
            p.edit().putBoolean("autoModelTried", true).apply()
            startDownload(LocalModelStore.DEFAULT_LINK)
        } else if (!p.getBoolean("autoModelAskedData", false)) {
            // con datos se pregunta una sola vez; si prefieres esperar, se baja solo al tener WiFi
            p.edit().putBoolean("autoModelAskedData", true).apply()
            withData { p.edit().putBoolean("autoModelTried", true).apply(); startDownload(LocalModelStore.DEFAULT_LINK) }
        }
    }

    /**
     * Si tienes el recomendado de antes (Gemma 3 1B, flojo en español), se cambia una vez por el nuevo.
     * Mientras se descarga sigues usando el viejo; al terminar, el nuevo lo sustituye y el viejo se borra.
     */
    private fun upgradeModel() {
        val store = DiaryAi.store(this)
        val p = getSharedPreferences("tinta_diario", 0)
        val key = "upgraded:" + LocalModelStore.DEFAULT_LINK
        if (p.getBoolean(key, false) || !LocalModelStore.isOldDefault(store.link(), store.name())) return
        if (unmetered()) {
            p.edit().putBoolean(key, true).apply()
            startDownload(LocalModelStore.DEFAULT_LINK)
        } else if (!p.getBoolean("$key:askedData", false)) {
            p.edit().putBoolean("$key:askedData", true).apply()
            withData { p.edit().putBoolean(key, true).apply(); startDownload(LocalModelStore.DEFAULT_LINK) }
        }
    }

    private fun localModel() {
        val store = DiaryAi.store(this)
        aiAdd(para("El modelo funciona dentro del móvil, sin internet: nada de lo que escribes sale del teléfono.", 1.8f, pal.dim, 8f))
        val prog = ModelJobs.progress
        val ready = store.readyModel()
        when {
            prog != null -> {
                wasBusy = true
                aiAdd(para(I18n.tr(ModelJobs.label) + " ${(prog * 100).toInt()}%", 2.4f, pal.fg, 12f, raw = true))
                aiAdd(bar(prog))
                aiLink("CANCELAR", pal.dim) { ModelJobs.cancel(); refreshAi() }
                poll()
            }
            ready != null -> {
                aiAdd(para("MODELO LISTO", 2.6f, pal.accent, 12f))
                aiAdd(para(store.name() + " · " + LocalModelStore.mb(ready.length()) + " MB", 1.6f, pal.fg, 6f, raw = true))
                aiLink("CAMBIAR MODELO >", pal.accent) { modelSource() }
                aiLink("BORRAR MODELO", pal.dim) { confirmDelete() }
            }
            else -> {
                aiAdd(para("NO DESCARGADO", 2.6f, pal.accent, 12f))
                if (ModelJobs.gated == null) aiAdd(para(if (unmetered())
                    "Pulsa DESCARGAR y se baja solo el modelo recomendado (Gemma 4 E2B, unos 2,6 GB, bueno en español). También puedes pegar el enlace de otro."
                    else "El modelo recomendado (Gemma 4 E2B, unos 2,6 GB, bueno en español) se baja solo cuando tengas WiFi. También puedes descargarlo ahora con datos (te lo pregunta antes) o pegar el enlace de otro.",
                    1.6f, pal.dim, 6f))
                aiLink("DESCARGAR >", pal.accent) { withData { startDownload(LocalModelStore.DEFAULT_LINK) } }
                aiLink("PEGAR ENLACE >", pal.accent) { askUrl() }
                aiLink("IMPORTAR ARCHIVO >", pal.dim) { pickModel() }
            }
        }
        ModelJobs.gated?.let { page ->
            aiAdd(para("Este modelo pide aceptar su licencia una vez: abre su página, entra con tu cuenta de Hugging Face y pulsa aceptar. Luego crea un token de lectura (Settings > Access Tokens) y pégalo aquí. Después se descarga solo.",
                1.6f, pal.accent, 12f))
            aiLink("ACEPTAR LICENCIA >", pal.accent) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) } catch (_: Exception) { }
            }
            aiLink("PEGAR TOKEN >", pal.accent) { askToken(page) }
        }
        if (prog == null) ModelJobs.error?.let { aiAdd(para(it, 1.6f, pal.accent, 10f, raw = true)) }
    }

    private fun chooseMode(m: DiaryAi.Mode) {
        if (m == DiaryAi.Mode.CLOUD) { askGemini(); return }
        DiaryAi.setMode(this, m); DiarySummaries.errors.clear(); build()
        if (m == DiaryAi.Mode.LOCAL && DiaryAi.store(this).readyModel() == null && !ModelJobs.busy) withData { startDownload(LocalModelStore.DEFAULT_LINK) }
    }

    /** Cambiar el modelo: pegar otro enlace, importar un archivo o volver al recomendado. */
    private fun modelSource() {
        Dialogs.builder(this, pal.isLight).setTitle("Cambiar modelo")
            .setItems(arrayOf("Pegar enlace", "Importar archivo", "Usar el recomendado (Gemma 4 E2B)")) { _, w ->
                when (w) { 0 -> askUrl(); 1 -> pickModel(); else -> withData { startDownload(LocalModelStore.DEFAULT_LINK) } }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun confirmDelete() {
        Dialogs.builder(this, pal.isLight).setTitle("Borrar modelo")
            .setMessage("Se libera el espacio. Para volver a tener el resumen privado tendrás que descargarlo otra vez.")
            .setPositiveButton("Borrar") { _, _ -> DiaryAi.store(this).delete(); ModelJobs.error = null; build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun edit(text: String, hint: String, secret: Boolean) = EditText(this).apply {
        setText(text); this.hint = hint; setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if (secret) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
    }

    private fun column(vararg vs: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(22f), px(8f), px(22f), 0)
        vs.forEach { addView(it) }
    }

    /** Solo con el enlace: la página del modelo en Hugging Face o el enlace a un archivo .litertlm. */
    private fun askUrl() {
        val store = DiaryAi.store(this)
        val url = edit("", "https://huggingface.co/…", false)
        val token = edit(store.token(), I18n.tr("Token (solo si lo pide)"), true)
        Dialogs.builder(this, pal.isLight).setTitle("Pegar enlace del modelo")
            .setMessage("Pega el enlace de la página del modelo en Hugging Face (o de un archivo .litertlm). La app elige el archivo para el móvil y lo descarga. El token solo hace falta si el modelo pide aceptar una licencia. Tu diario no se envía.")
            .setView(column(url, token))
            .setPositiveButton("Descargar") { _, _ ->
                val l = url.text.toString().trim()
                store.setToken(token.text.toString())
                if (LocalModelStore.parseLink(l) == null) { ModelJobs.error = I18n.tr("El enlace tiene que empezar por https://"); refreshAi() }
                else withData { startDownload(l) }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun askToken(page: String) {
        val store = DiaryAi.store(this)
        val token = edit(store.token(), "hf_…", true)
        Dialogs.builder(this, pal.isLight).setTitle("Token de Hugging Face")
            .setMessage("Pega tu token de lectura. Solo se usa para descargar el modelo y se guarda en este móvil.")
            .setView(column(token))
            .setPositiveButton("Descargar") { _, _ ->
                store.setToken(token.text.toString())
                withData { startDownload(if (store.link().isNotBlank()) store.link() else page) }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun askGemini() {
        val key = edit(DiaryAi.geminiKey(this), "AIza…", true)
        val model = edit(DiaryAi.geminiModel(this), I18n.tr("Modelo") + ": " + I18n.tr("el más reciente"), false)
        Dialogs.builder(this, pal.isLight).setTitle("Gemini (Google)")
            .setMessage("Pega tu clave de API de Gemini (gratis en aistudio.google.com). Ojo: con este modo, el texto del periodo que miras se envía a Google y, con la clave gratuita, Google puede usarlo para mejorar sus productos. El modelo puedes dejarlo vacío.")
            .setView(column(key, model))
            .setPositiveButton("Usar Gemini") { _, _ ->
                DiaryAi.setGemini(this, key.text.toString(), model.text.toString())
                if (key.text.isNotBlank()) DiaryAi.setMode(this, DiaryAi.Mode.CLOUD)
                DiarySummaries.errors.clear(); build()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    /** En qué idioma escribe mejor el modelo del móvil (el resumen sale siempre en el idioma de Punto). */
    private fun langChips(into: LinearLayout, top: Float) {
        into.addView(para("ESTE MODELO FUNCIONA MEJOR EN", 1.6f, pal.dim, top), LinearLayout.LayoutParams(-1, -2))
        val lang = DiaryAi.lang(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((l, n) in listOf(DiaryAi.Lang.ES to "ESPAÑOL", DiaryAi.Lang.EN to "INGLES")) {
            row.addView(dots(1.8f, if (l == lang) pal.accent else pal.dim).apply {
                text = n; setPadding(0, px(10f), px(16f), px(10f))
                setOnClickListener { DiaryAi.setLang(this@DiaryActivity, l); DiarySummaries.errors.clear(); build() }
            })
        }
        into.addView(row, LinearLayout.LayoutParams(-1, -2))
        if (DiaryAi.workEn(this) != I18n.en) into.addView(para(if (I18n.en)
            "The AI writes in Spanish: your notes are translated for it and the summary comes back in English."
            else "La IA escribe en inglés: tus notas se le traducen y el resumen vuelve traducido al español.", 1.5f, pal.dim, 4f, raw = true), LinearLayout.LayoutParams(-1, -2))
    }

    /** Botón grande y enmarcado, para que no haya duda de dónde se pide el resumen. */
    private fun bigButton(t: String, enabled: Boolean, onClick: () -> Unit): View {
        val c = if (enabled) pal.accent else pal.dim
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(px(16f), px(16f), px(16f), px(16f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(px(2f), c); cornerRadius = dp(6f); setColor(0)
            }
            addView(dots(2.6f, c).apply { text = t; align = 1; fitWidth = true }, LinearLayout.LayoutParams(-1, -2))
            if (enabled) setOnClickListener { onClick() }
        }
    }

    private fun addBig(v: View) = box.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16f) })

    /**
     * El resumen: el de la IA si ya está escrito y, si no, el sencillo con un botón grande para pedírselo a la IA.
     * La IA escribe en segundo plano ([DiarySummaries]) y, al acabar, llega una notificación con el resumen.
     */
    private fun aiSummary(s: Diary.Summary, prev: Diary.Summary) {
        val simple = Diary.message(s, prev)
        val mode = DiaryAi.mode(this)
        if (!DiaryAi.ready(this)) {
            box.addView(para(simple, 2f, pal.fg, 16f, raw = true), LinearLayout.LayoutParams(-1, -2))
            if (mode == DiaryAi.Mode.LOCAL && !ModelJobs.busy) {
                box.addView(para("Para el resumen privado con IA hace falta descargar el modelo (una sola vez).", 1.6f, pal.dim, 10f), LinearLayout.LayoutParams(-1, -2))
                box.addView(dots(1.8f, pal.accent).apply {
                    text = "DESCARGAR MODELO >"; setPadding(0, px(10f), 0, px(4f))
                    setOnClickListener { withData { startDownload(LocalModelStore.DEFAULT_LINK) } }
                })
            }
            return
        }
        val local = mode == DiaryAi.Mode.LOCAL
        val sig = DiaryAi.signature(s, I18n.en, DiaryAi.author(this))
        val done = DiaryAi.cached(this, sig)
        val busy = DiarySummaries.isRunning(sig)
        if (done != null) {
            val sent = DiaryAi.sent(this, sig)
            val who = I18n.tr(if (local) "ESCRITO POR LA IA DEL MOVIL" else "ESCRITO POR GEMINI") +
                (if (sent?.translated == true) " · " + I18n.tr(if (I18n.en) "ESCRITO EN ESPAÑOL Y TRADUCIDO" else "ESCRITO EN INGLES Y TRADUCIDO") else "")
            box.addView(para(who, 1.5f, pal.dim, 16f, raw = true), LinearLayout.LayoutParams(-1, -2))
            box.addView(para(done, 2f, pal.fg, 8f, raw = true), LinearLayout.LayoutParams(-1, -2))
            if (sent != null) box.addView(dots(1.8f, pal.dim).apply {
                text = "VER LO QUE SE LE ENVIO >"; setPadding(0, px(10f), 0, px(2f))
                setOnClickListener {
                    Dialogs.builder(this@DiaryActivity, pal.isLight).setTitle("Lo que se le envió a la IA")
                        .setMessage(sent.draft + (if (sent.original.isNotBlank()) "\n\n— " + I18n.tr("Lo que escribió antes de traducirlo") + ":\n" + sent.original else ""))
                        .setPositiveButton("OK", null).show()
                }
            })
        } else {
            box.addView(para(simple, 2f, pal.fg, 16f, raw = true), LinearLayout.LayoutParams(-1, -2))
            DiarySummaries.errors[sig]?.let { box.addView(para(it, 1.6f, pal.accent, 10f), LinearLayout.LayoutParams(-1, -2)) }
        }
        when {
            busy -> {
                addBig(bigButton(DiarySummaries.phase[sig] ?: "ESCRIBIENDO EL RESUMEN…", false) {})
                box.addView(para(if (local) "Puede tardar un minuto. Puedes salir: te llega una notificación con el resumen."
                    else "Te llega una notificación con el resumen.", 1.5f, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
            }
            else -> {
                addBig(bigButton(if (done != null) "REGENERAR RESUMEN CON IA" else "GENERAR RESUMEN CON IA", true) {
                DiarySummaries.run(this, span, spanDay)
            }) }
        }
    }

    /**
     * Campo de texto con la letra de puntos: un EditText invisible recibe el teclado (como el buscador del inicio)
     * y encima se ve lo escrito en puntos. Tocando en medio del texto el cursor va a ese sitio.
     */
    /** El primer campo vacío (para «Escribir hoy»: se abre con el teclado ahí). */
    private var firstEmpty: EditText? = null

    private fun field(value: String, onChange: (String) -> Unit): View {
        val frame = android.widget.FrameLayout(this)
        val shown = DotEditView(this).apply {
            dot = dp(2f); color = pal.fg; hintColor = pal.dim; cursorColor = pal.accent
            hint = I18n.tr("Escribe aquí…"); setPadding(0, px(6f), 0, px(10f))
        }
        val line = View(this).apply { setBackgroundColor(pal.dim); alpha = 0.6f }
        lateinit var edit: EditText
        fun render() {
            shown.text = edit.text.toString()
            shown.cursor = if (edit.hasFocus()) edit.selectionStart else -1
            line.setBackgroundColor(if (edit.hasFocus()) pal.accent else pal.dim)
        }
        edit = object : EditText(this) {
            override fun onSelectionChanged(selStart: Int, selEnd: Int) { super.onSelectionChanged(selStart, selEnd); if (isAttachedToWindow) render() }
        }.apply {
            setText(value)
            alpha = 0f; background = null; isCursorVisible = false; textSize = 10f
            isFocusable = true; isFocusableInTouchMode = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: ""); render() }
        })
        edit.setOnFocusChangeListener { _, _ -> render() }
        // el toque lo recibe el texto de puntos: pone el cursor donde tocas y abre el teclado
        shown.onTapAt = { i ->
            edit.requestFocus()
            edit.setSelection(i.coerceIn(0, edit.text.length))
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(edit, 0)
            render()
        }
        shown.onLongPressAt = { i -> editMenu(edit, i) }
        render()
        if (value.isBlank() && firstEmpty == null) firstEmpty = edit
        frame.addView(edit, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(shown, android.widget.FrameLayout.LayoutParams(-1, -2))
        frame.addView(line, android.widget.FrameLayout.LayoutParams(-1, px(1.5f), Gravity.BOTTOM))
        return frame
    }

    /** Al mantener pulsado un campo: pegar lo copiado (de WhatsApp, por ejemplo), copiar o borrar. */
    private fun editMenu(edit: EditText, at: Int) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val clip = try { cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() } catch (_: Exception) { null }
            ?.takeIf { it.isNotBlank() }
        val has = edit.text.isNotEmpty()
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (clip != null) opts += "Pegar" to {
            val pos = (if (edit.hasFocus()) edit.selectionStart else at).coerceIn(0, edit.text.length)
            edit.text.insert(pos, clip.trim())
            edit.requestFocus(); edit.setSelection((pos + clip.trim().length).coerceAtMost(edit.text.length))
        }
        if (has) opts += "Copiar" to {
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Punto", edit.text.toString()))
            Toast.makeText(this, I18n.tr("Copiado"), Toast.LENGTH_SHORT).show()
        }
        if (has) opts += "Borrar todo" to { edit.setText("") }
        if (opts.isEmpty()) { Toast.makeText(this, I18n.tr("No hay nada copiado para pegar"), Toast.LENGTH_SHORT).show(); return }
        Dialogs.builder(this, pal.isLight)
            .setItems(opts.map { it.first }.toTypedArray<CharSequence>()) { d, w -> d.dismiss(); opts[w].second() }
            .show()
    }

    private fun save() {
        if (mood == 0) { Toast.makeText(this, I18n.tr("Elige primero cómo te has sentido"), Toast.LENGTH_SHORT).show(); return }
        val e = DiaryEntry(editing, mood, grateful.trim(), improve.trim(), goal.trim())
        Diary.save(this, e)
        Diary.refresh(this) // si el chequeo está completo, quita la notificación; si no, la actualiza
        DiarySummaries.onDayDone(this, e.date) // último día de la semana, el mes o el año: se escribe su resumen
        val msg = if (Diary.complete(e)) I18n.tr("Día guardado")
            else I18n.tr("Guardado") + ". " + I18n.tr("Te falta") + ": " + Diary.missing(e).joinToString(", ") { I18n.tr(it) }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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

        // toca una columna: ese día se abre arriba para escribirlo o cambiarlo (en el año, abre ese mes)
        val today = LocalDate.now()
        val chart = if (span == Diary.Span.YEAR) MoodChart(this, s.bars(), pal,
                selected = if (editing.year == s.from.year) editing.monthValue - 1 else -1) { i ->
                val m = s.from.withMonth(i + 1)
                if (m <= today) { span = Diary.Span.MONTH; spanDay = m; build() }
            }
            else MoodChart(this, s.bars(), pal, selected = if (editing in s.from..s.to) (editing.toEpochDay() - s.from.toEpochDay()).toInt() else -1,
                future = if (s.to > today) (today.toEpochDay() - s.from.toEpochDay()).toInt() + 1 else Int.MAX_VALUE) { i ->
                val d = s.from.plusDays(i.toLong())
                if (d <= today) goTo(d)
            }
        box.addView(chart, LinearLayout.LayoutParams(-1, px(118f)).apply { topMargin = px(6f) })
        box.addView(para(if (span == Diary.Span.YEAR) "Toca un mes para verlo" else "Toca un día para escribirlo o cambiarlo", 1.5f, pal.dim, 4f),
            LinearLayout.LayoutParams(-1, -2))
        if (s.days == 0) {
            box.addView(para(Diary.message(s, null), 2f, pal.dim, 14f, raw = true), LinearLayout.LayoutParams(-1, -2))
            return
        }
        // unas palabras según cómo ha ido (no solo datos)
        val prev = Diary.summary(this, span, Diary.shift(span, spanDay, -1))
        aiSummary(s, prev)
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
class MoodChart(
    ctx: Context, private val bars: List<Pair<String, Float>>, private val pal: Palette,
    /** Columna del día que estás escribiendo (se marca), o -1. */
    private val selected: Int = -1,
    /** Primera columna que aún no ha llegado (no se puede tocar). */
    private val future: Int = Int.MAX_VALUE,
    private val onTap: ((Int) -> Unit)? = null,
) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { if (onTap != null) { isClickable = true; contentDescription = I18n.tr("Toca un día para escribirlo o cambiarlo") } }

    /** Columna bajo el dedo. */
    fun columnAt(x: Float): Int = if (bars.isEmpty() || width == 0) -1 else (x / (width.toFloat() / bars.size)).toInt().coerceIn(0, bars.size - 1)

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val tap = onTap ?: return super.onTouchEvent(e)
        if (e.action == android.view.MotionEvent.ACTION_UP) {
            val i = columnAt(e.x)
            if (i in 0 until minOf(future, bars.size)) { performClick(); tap(i) }
        }
        return true
    }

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
            if (i == selected) {
                // el día que estás escribiendo: un marco de puntos alrededor de la columna
                paint.color = pal.accent; paint.alpha = 60
                c.drawRoundRect(cx - colW * 0.42f, 0f, cx + colW * 0.42f, height - labelH + 1f * d, 6f * d, 6f * d, paint)
                paint.alpha = 255
            }
            for (k in 0 until 5) {
                val cy = height - labelH - pitch / 2f - k * pitch
                paint.color = when { k >= lit -> pal.ghost; lit >= 4 -> pal.accent; else -> pal.fg }
                c.drawCircle(cx, cy, r, paint)
            }
            // números pequeños de los días (en el mes, uno de cada cinco)
            val every = if (bars.size > 12) 5 else 1
            if ((i % every == 0 || i == bars.size - 1 || i == selected)) {
                val dot = 1.1f * d
                val w = lab.length * (DotFont.W + 1) * dot
                var x = cx - w / 2f
                paint.color = when { i == selected -> pal.accent; i >= future -> pal.ghost; else -> pal.dim }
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

/**
 * Texto editable dibujado con la letra de puntos: parte las líneas sin perder la posición de cada letra,
 * para poder pintar el cursor en su sitio y saber en qué letra has tocado.
 */
class DotEditView(ctx: Context) : View(ctx) {
    var text = ""
        set(v) { field = v; requestLayout(); invalidate() }
    var hint = ""
    /** Posición del cursor en [text] (-1 = sin cursor). */
    var cursor = -1
        set(v) { field = v; invalidate() }
    var dot = 4f
    var color = 0xFFF2F2F2.toInt()
    var hintColor = 0xFF6E6E6E.toInt()
    var cursorColor = 0xFFD71921.toInt()
    var lineGap = 4
    var onTapAt: ((Int) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Líneas como [inicio, fin) dentro del texto mostrado. */
    private var lines: List<IntArray> = listOf(intArrayOf(0, 0))
    private val charW get() = (DotFont.W + 1) * dot
    private val lineH get() = (DotFont.H + lineGap) * dot
    private val showsHint get() = text.isEmpty() && cursor < 0
    private val shown get() = if (showsHint) hint else text

    init { isClickable = true }

    companion object {
        /** Parte [t] en líneas de como mucho [max] letras, cortando por espacios; cada línea es [inicio, fin). */
        fun wrap(t: String, max: Int): List<IntArray> {
            val out = ArrayList<IntArray>()
            var s = 0
            while (true) {
                val nl = t.indexOf('\n', s).let { if (it < 0) t.length else it }
                var a = s
                while (nl - a > max) {
                    val b = t.lastIndexOf(' ', a + max)
                    if (b <= a) { out += intArrayOf(a, a + max); a += max } else { out += intArrayOf(a, b); a = b + 1 }
                }
                out += intArrayOf(a, nl)
                if (nl >= t.length) break
                s = nl + 1
            }
            return out
        }
    }

    private fun maxChars(w: Int) = ((w - paddingLeft - paddingRight + dot) / charW).toInt().coerceAtLeast(1)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        lines = wrap(shown, maxChars(w))
        val n = lines.size
        val h = n * DotFont.H * dot + (n - 1) * lineGap * dot + paddingTop + paddingBottom
        setMeasuredDimension(w, resolveSize(h.toInt(), hSpec))
    }

    /** Línea y columna de la posición [i] del texto. */
    private fun place(i: Int): Pair<Int, Int> {
        for ((k, l) in lines.withIndex()) if (i in l[0]..l[1]) return k to (i - l[0])
        val last = lines.last(); return lines.size - 1 to (last[1] - last[0])
    }

    override fun onDraw(c: Canvas) {
        val t = shown
        paint.color = if (showsHint) hintColor else color
        val r = dot * 0.4f
        for ((k, l) in lines.withIndex()) {
            val top = paddingTop + k * lineH
            for (i in l[0] until l[1]) {
                val g = DotFont.glyph(DotFont.shown(t[i])) // con mayúsculas y minúsculas, para ver lo que escribes
                val x = paddingLeft + (i - l[0]) * charW
                for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[row * DotFont.W + col])
                    c.drawCircle(x + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
            }
        }
        if (cursor >= 0) {
            // cursor parpadeante: una columna de puntos justo antes de la letra
            val on = (android.os.SystemClock.uptimeMillis() / 530) % 2 == 0L
            if (on) {
                val (k, col) = place(cursor.coerceIn(0, text.length))
                paint.color = cursorColor
                val x = paddingLeft + col * charW - dot / 2
                val top = paddingTop + k * lineH
                for (row in -1..DotFont.H) c.drawCircle(x, top + row * dot + dot / 2, r, paint)
            }
            postInvalidateDelayed(530)
        }
    }

    /** Posición del texto que cae en (x, y). */
    fun indexAt(x: Float, y: Float): Int {
        if (showsHint) return 0
        val k = ((y - paddingTop) / lineH).toInt().coerceIn(0, lines.size - 1)
        val l = lines[k]
        val col = Math.round((x - paddingLeft) / charW).coerceIn(0, l[1] - l[0])
        return l[0] + col
    }

    /** Mantener pulsado: pegar, copiar… (el texto de verdad está debajo, invisible, y no recibe el toque). */
    var onLongPressAt: ((Int) -> Unit)? = null
    private var downX = 0f; private var downY = 0f; private var longDone = false
    private val longPress = Runnable {
        longDone = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPressAt?.invoke(indexAt(downX, downY))
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; longDone = false
                postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) removeCallbacks(longPress)
            }
            android.view.MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!longDone) { onTapAt?.invoke(indexAt(e.x, e.y)); performClick() }
            }
            android.view.MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    override fun performLongClick(): Boolean { onLongPressAt?.invoke(text.length); return true }
}
