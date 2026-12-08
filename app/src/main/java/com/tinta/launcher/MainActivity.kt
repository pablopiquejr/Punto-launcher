package com.tinta.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Calendar
import kotlin.math.abs

/**
 * Portada: hora, fecha, batería, unas pocas apps fijadas y una línea de búsqueda.
 * El resto de apps se abren escribiendo su nombre.
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_HOME = 7
        // Entradas especiales que aparecen al buscar
        private val SETTINGS = App("Ajustes de Punto", ComponentName("#", "settings"))
        private const val AUTO_OPEN_MS = 450L
        /** Paso de la cuadrícula madre (el fondo). Los tamaños de punto de Punto son divisiones de él:
         *  12 (hora), 6 (icono del tiempo), 4 (buscador), 3 (fecha y apps), 2,4 / 2 / 1,5 (textos pequeños). */
        const val GRID_DP = 12f
        private val EXIT = App("Salir del launcher", ComponentName("#", "exit"))
    }

    private val cfg by lazy { Config(this) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var pal: Palette
    private var builtRev = -1

    private var apps: List<App> = emptyList()
    private var battery = -1
    private var charging = false

    private lateinit var root: FrameLayout
    private lateinit var clock: DotTextView
    private lateinit var date: DotTextView
    private lateinit var info: DotTextView
    private lateinit var hint: DotTextView
    private lateinit var kbHint: DotTextView
    private lateinit var updBanner: DotTextView
    private lateinit var listLabel: DotTextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: android.widget.ScrollView
    private lateinit var sortRow: LinearLayout
    private val sortChips = mutableListOf<DotTextView>()
    /** Mejor resultado de la búsqueda actual (lo que abre Intro). */
    private var best: App? = null
    private val autoOpen = Runnable { if (searching) best?.let { launch(it) } }
    private lateinit var wallDrawable: WallpaperDrawable
    private lateinit var weather: WeatherView
    private lateinit var glyph: GlyphView
    private val t0 = System.nanoTime()
    private lateinit var query: DotTextView
    private lateinit var input: EditText

    // ---------- Ciclo de vida ----------
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CrashLog.pending(this)) { startActivity(Intent(this, CrashActivity::class.java)); finish(); return }
        buildUi()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        })
        if (intent?.getBooleanExtra("update", false) == true) Updater.check(this, manual = true) { showUpdate() }
        // la mascota saluda cuando desbloqueas el móvil (o se enciende la pantalla sin bloqueo)
        val f = IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlockReceiver, f, Context.RECEIVER_EXPORTED) else registerReceiver(unlockReceiver, f)
    }

    private var greetPending = false
    private var resumed = false
    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_ON &&
                getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) return
            greetPending = true
            if (resumed) greetNow()
        }
    }

    private fun greetNow() {
        if (!greetPending || !::glyph.isInitialized) return
        greetPending = false
        handler.postDelayed({ if (resumed) glyph.greet() }, 350) // tras la animación de desbloqueo
    }

    /** Aviso en inicio cuando GitHub tiene una versión más nueva que la instalada. */
    private fun showUpdate() {
        if (!::updBanner.isInitialized) return
        val name = Updater.availableName(this)
        updBanner.visibility = if (Updater.available(this) > 0) View.VISIBLE else View.GONE
        updBanner.text = "NUEVA VERSION $name >"
    }

    override fun onDestroy() {
        try { unregisterReceiver(batteryReceiver); unregisterReceiver(packageReceiver); unregisterReceiver(unlockReceiver) } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (builtRev != cfg.rev) { recreate(); return } // cambió algún ajuste
        Blocker.sync(this)
        if (Blocker(this).enabled) PuzzlePool.refill(this)
        Updater.onAvailable = { showUpdate() }
        showUpdate()
        Updater.maybeAutoCheck(this)
        apps = Apps.load(this)
        render()
        tick.run()
        handler.removeCallbacks(frame); handler.post(frame)
        updateWeather()
        handler.removeCallbacks(blink); handler.post(blink)
        if (cfg.autoKeyboard) handler.postDelayed({ openKeyboard() }, 150)
        resumed = true
        greetNow()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        Updater.onAvailable = null
        handler.removeCallbacks(tick); handler.removeCallbacks(blink); handler.removeCallbacks(frame)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        reset()
        if (intent.getBooleanExtra("update", false)) Updater.check(this, manual = true) { showUpdate() }
    }

    // Un launcher no se cierra con "atrás"
    @SuppressLint("MissingSuperCall")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = reset()

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_HOME && !HomeRole.isDefault(this)) safeStart(HomeRole.settingsIntent())
    }

    private fun reset() {
        viaButton = false
        pickMode = false
        input.setText("")
        hideKeyboard()
    }

    // ---------- Interfaz ----------
    private fun dots(size: Float, color: Int = pal.fg) = DotTextView(this).apply {
        dot = dp(size * cfg.textScale); this.color = color; accent = pal.accent; align = cfg.align
        grid = true // todo en inicio comparte la cuadrícula de LEDs del fondo
    }

    private fun px(v: Float) = dp(v).toInt()
    private fun rowH() = px(48f * maxOf(1f, cfg.textScale))
    private fun full() = LinearLayout.LayoutParams(-1, -2)

    private fun buildUi() {
        builtRev = cfg.rev
        val wall = Wallpapers.byId(cfg.wallpaper)
        pal = wall.palette
        SystemBars.apply(window, pal.isLight, pal.bg)

        wallDrawable = WallpaperDrawable(wall, dp(GRID_DP), animated = cfg.animate)
        root = FrameLayout(this).apply { background = wallDrawable }
        LedGrid.pitch = dp(GRID_DP)
        // bombillas: una capa de encima que pisa un LED del fondo se queda con él
        LedGrid.reset()
        // sin "bombillas": el fondo ya no apaga LEDs bajo el texto (bulbR = 0); solo se mantienen las
        // posiciones en la cuadrícula, que se recolocan si algo se mueve sin redibujarse
        LedGrid.bulbR = 0f
        LedGrid.thirds = cfg.textScale != 1f
        root.viewTreeObserver.addOnPreDrawListener { LedGrid.revalidate(); true }
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            // mismo origen que usa el fondo: el sobrante repartido a ambos lados
            val p = LedGrid.pitch
            val loc = IntArray(2); v.getLocationInWindow(loc)
            val ox = loc[0] + (v.width - kotlin.math.floor(v.width / p) * p) / 2f
            val oy = loc[1] + (v.height - kotlin.math.floor(v.height / p) * p) / 2f
            if (ox != LedGrid.ox || oy != LedGrid.oy) { LedGrid.ox = ox; LedGrid.oy = oy; invalidateAll(v) }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(28f), px(36f), px(28f), px(8f))
        }

        clock = dots(12f).apply {
            fitWidth = true
            setOnClickListener { Apps.openClock(this@MainActivity) }
            setOnLongClickListener { openSettings(); true }
        }
        date = dots(3f).apply {
            setPadding(0, px(20f), 0, 0)
            setOnClickListener {
                safeStart(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()))
            }
        }
        info = dots(3f, pal.dim).apply { setPadding(0, px(10f), 0, 0) }
        hint = dots(2f, pal.accent).apply {
            setPadding(0, px(24f), 0, 0)
            text = "HACER PUNTO EL LAUNCHER >"
            setOnClickListener { requestDefault() }
            setOnLongClickListener { cfg.hideDefaultHint = true; builtRev = cfg.rev; visibility = View.GONE; true }
        }
        kbHint = dots(2f, pal.accent).apply {
            setPadding(0, px(14f), 0, 0)
            text = "USAR TECLADO DE PUNTOS >"
            setOnClickListener { Keyboard.makeDefault(this@MainActivity) }
            setOnLongClickListener { cfg.hideKeyboardHint = true; builtRev = cfg.rev; visibility = View.GONE; true }
        }
        updBanner = dots(2f, pal.accent).apply {
            setPadding(0, px(14f), 0, 0)
            visibility = View.GONE
            setOnClickListener { Updater.check(this@MainActivity, manual = true) { showUpdate() } }
        }
        listLabel = dots(2f, pal.dim).apply { setPadding(0, px(44f), 0, px(16f)) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Línea de búsqueda: ">" en rojo + lo escrito + cursor; a la derecha, acceso a ajustes
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(18f), 0, px(18f))
            // el filtro de orden solo aparece al abrir el buscador con este botón
            setOnClickListener { viaButton = true; openKeyboard(); render() }
        }
        // flecha con puntos gruesos, como los de ajustes (media cuadrícula entre punto y punto)
        val prompt = BulbGlyph(this, listOf("#.", ".#", "#."), pal.accent, stepFrac = 1f, rFrac = 0.36f).apply { setPadding(0, px(4f), px(12f), px(4f)) }
        query = dots(4f).apply { raw = true; align = 0; radius = 0.46f; cursorBig = true; setPadding(0, px(16f), 0, px(16f)) /* hueco para el cursor de 2×3 bombillas */ }
        val more = BulbDots(this, 3, pal.accent).apply {
            setPadding(px(24f), px(10f), 0, px(10f))
            contentDescription = "Ajustes"
            setOnClickListener { openSettings() }
            if (cfg.hideSettingsButton) visibility = View.GONE
        }
        bar.addView(prompt)
        bar.addView(query, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(more)
        val sep = View(this).apply { setBackgroundColor(pal.dim); alpha = 0.35f }

        // Campo de texto real, invisible: recibe el teclado; lo que se ve es la matriz de puntos
        input = EditText(this).apply {
            alpha = 0f
            isSingleLine = true
            isCursorVisible = false
            background = null
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
            setOnEditorActionListener { _, id, ev ->
                val go = id == EditorInfo.IME_ACTION_GO ||
                    (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
                if (go) best?.let { launch(it) }
                go
            }
            setOnFocusChangeListener { _, _ -> render() }
        }

        col.addView(clock, full())
        col.addView(date, full())
        col.addView(info, full())
        col.addView(hint, full())
        col.addView(kbHint, full())
        col.addView(updBanner, full())
        col.addView(listLabel, full())
        // Zona central: apps fijadas y, si está activado, el icono del tiempo en la esquina opuesta al lado de las apps
        weather = WeatherView(this).apply {
            fg = pal.fg; accent = pal.accent; ghost = pal.ghost; dim = pal.dim
            align = when (cfg.align) { 0 -> 2; 2 -> 0; else -> 1 }
            visibility = View.GONE
            contentDescription = "Tiempo"
            setOnClickListener {
                if (!WeatherRepo.openApp(this@MainActivity)) toast("No encuentro una app del tiempo. Elígela en Ajustes.")
            }
        }
        // Matriz de puntos con juguetes (cara o cruz, dado…): tocar juega, mantener elige otro
        glyph = GlyphView(this).apply {
            fg = pal.fg; accent = pal.accent; ghost = pal.ghost; dim = pal.dim
            align = when (cfg.align) { 0 -> 2; 2 -> 0; else -> 2 }
            pet = cfg.glyphPet
            soundMode = cfg.petSound
            toy = cfg.glyphToy
            contentDescription = "Juguetes de puntos"
            visibility = if (cfg.glyph) View.VISIBLE else View.GONE
            setOnLongClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); pickToy(); true }
        }
        // Selector de orden del buscador: A-Z · RECIENTES · TIPO
        sortRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        AppIndex.Sort.values().forEachIndexed { i, m ->
            val chip = dots(2.2f, pal.dim).apply {
                text = m.label; align = 0
                setPadding(0, px(10f), px(22f), px(10f))
                setOnClickListener { cfg.sortMode = i; scroll.scrollTo(0, 0); render() }
            }
            sortChips += chip
            sortRow.addView(chip)
        }
        col.addView(sortRow, full())
        scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, FrameLayout.LayoutParams(-1, -2))
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateAll(list) }
        }
        val middle = FrameLayout(this)
        middle.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        // Mascota/juguetes y tiempo:
        //  - centrado: uno al lado del otro bajo la hora, antes de los accesos (si solo hay uno, centrado)
        //  - izquierda/derecha: en vertical en el lado vacío, la mascota siempre arriba
        if (cfg.align == 1) {
            glyph.align = 1; weather.align = 1
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                setPadding(0, px(22f), 0, 0)
            }
            row.addView(glyph, LinearLayout.LayoutParams(-2, -2))
            row.addView(weather, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(18f) })
            col.addView(row, col.indexOfChild(listLabel), full())
        } else {
            val end = cfg.align == 0
            glyph.align = if (end) 2 else 0; weather.align = if (end) 2 else 0
            val side = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (end) Gravity.END else Gravity.START
            }
            side.addView(glyph, LinearLayout.LayoutParams(-2, -2))
            side.addView(weather, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(18f) })
            middle.addView(side, FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.TOP or if (end) Gravity.END else Gravity.START
            })
        }
        col.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(sep, LinearLayout.LayoutParams(-1, px(1f)))
        col.addView(bar, full())
        root.addView(input, FrameLayout.LayoutParams(1, 1))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                col.setPadding(px(28f) + s.left, px(36f) + s.top, px(28f) + s.right, px(8f) + s.bottom)
            } else {
                @Suppress("DEPRECATION")
                col.setPadding(px(28f) + insets.systemWindowInsetLeft, px(36f) + insets.systemWindowInsetTop,
                    px(28f) + insets.systemWindowInsetRight, px(8f) + insets.systemWindowInsetBottom)
            }
            insets
        }
        installGestures()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Keyboard.onFocus(this)
    }

    /** El buscador se abrió con el botón ">" (y no tecleando o al volver a inicio). */
    private var viaButton = false
    private val searching get() = ::input.isInitialized && (input.hasFocus() || input.text.isNotEmpty())

    private fun render() {
        if (!::list.isInitialized) return
        updateClock()
        hint.visibility = if (cfg.hideDefaultHint || HomeRole.isDefault(this)) View.GONE else View.VISIBLE
        kbHint.visibility = if (cfg.hideKeyboardHint || Keyboard.state(this) == 2) View.GONE else View.VISIBLE
        val q = input.text.toString()
        query.text = q
        list.removeAllViews()
        best = null
        handler.removeCallbacks(autoOpen)
        showWeather()
        // Al buscar se oculta la hora para dejar sitio a la lista
        val head = if (searching) View.GONE else View.VISIBLE
        clock.visibility = head; date.visibility = head; info.visibility = head
        if (searching) { hint.visibility = View.GONE; kbHint.visibility = View.GONE }
        glyph.visibility = if (cfg.glyph && !searching) View.VISIBLE else View.GONE
        listLabel.setPadding(0, px(if (searching) 4f else 44f), 0, px(if (searching) 4f else 16f))

        if (!searching) {
            // Portada: solo las apps fijadas
            sortRow.visibility = View.GONE
            viaButton = false
            val byKey = apps.associateBy { it.key }
            val shown = cfg.pinned.mapNotNull { byKey[it] }.take(cfg.homeCount)
            listLabel.text = ""
            if (shown.isEmpty()) {
                list.addView(dots(2f, pal.dim).apply { text = "ESCRIBE PARA BUSCAR" }, full())
                list.addView(dots(2f, pal.dim).apply { text = "MANTEN PULSADO PARA FIJAR"; setPadding(0, px(10f), 0, 0) }, full())
            }
            shown.forEach { list.addView(appRow(it, false, pinned = true), LinearLayout.LayoutParams(-1, rowH())) }
            // hueco libre: un "+" para añadir un acceso eligiéndolo con el buscador
            if (shown.size < cfg.homeCount) list.addView(dots(3.2f, pal.accent).apply {
                text = "+"; contentDescription = "Añadir acceso"
                setOnClickListener { pickMode = true; openKeyboard(); render() }
            }, LinearLayout.LayoutParams(-1, rowH()))
            return
        }

        // Buscador: lista completa ordenada, o resultados de lo escrito
        sortRow.visibility = if (viaButton) View.VISIBLE else View.GONE
        val mode = AppIndex.Sort.values()[cfg.sortMode.coerceIn(0, 2)]
        sortChips.forEachIndexed { i, c -> c.color = if (i == mode.ordinal) pal.accent else pal.dim }

        val shown: List<App>
        if (q.isEmpty()) {
            shown = AppIndex.sort(this, apps, mode)
            listLabel.text = if (pickMode) "ELIGE LA APP PARA INICIO" else "${apps.size} APPS"
        } else {
            val scored = (apps + SETTINGS + EXIT).mapNotNull { a -> AppIndex.score(this, a, q)?.let { a to it } }
            best = scored.minByOrNull { it.second }?.first
            // una sola coincidencia: se abre sola tras una pausa corta (si sigues escribiendo, se cancela)
            val only = scored.singleOrNull()?.first
            if (cfg.autoOpen && only != null && only.component.packageName != "#" && q.length >= 2) {
                handler.postDelayed(autoOpen, AUTO_OPEN_MS)
            }
            // dentro de cada nivel de coincidencia se respeta el orden elegido
            val order = AppIndex.sort(this, scored.map { it.first }, mode).withIndex().associate { it.value.key to it.index }
            shown = scored.sortedWith(compareBy({ if (mode == AppIndex.Sort.KIND) AppIndex.kindOf(this, it.first).ordinal else 0 },
                { it.second }, { order[it.first.key] ?: 0 })).map { it.first }.take(80)
            listLabel.text = when {
                shown.isEmpty() -> "SIN RESULTADOS"
                cfg.autoOpen && shown.size == 1 && best!!.component.packageName != "#" && q.length >= 2 ->
                    "ABRIENDO ${DotFont.normalize(best!!.label).take(16)}"
                pickMode -> "FIJAR ${DotFont.normalize(best!!.label).take(18)}"
                else -> "INTRO = ${DotFont.normalize(best!!.label).take(18)}"
            }
        }
        var lastKind: Kind? = null
        shown.forEach { app ->
            if (mode == AppIndex.Sort.KIND && app.component.packageName != "#") {
                val k = AppIndex.kindOf(this, app)
                if (k != lastKind) {
                    lastKind = k
                    list.addView(dots(1.8f, pal.dim).apply { text = k.label; setPadding(0, px(16f), 0, px(6f)) }, full())
                }
            }
            list.addView(appRow(app, highlight = app === best), LinearLayout.LayoutParams(-1, rowH()))
        }
    }

    private fun appRow(app: App, highlight: Boolean, pinned: Boolean = false) = dots(3.2f, if (highlight) pal.accent else pal.fg).apply {
        text = app.label
        setOnClickListener { launch(app) }
        if (!pinned) {
            setOnLongClickListener { if (app.component.packageName != "#") appMenu(app); true }
            return@apply
        }
        // accesos de inicio: mantener pulsado y arrastrar lleva la fila con el dedo hasta donde la
        // sueltes (las demás se apartan); si sueltas sin moverla, sale el menú (quitar, renombrar…)
        tag = app.key
        val row = this
        setOnLongClickListener {
            dragRow = row; dragApp = app; dragMoved = false
            dragStartY = lastRawY
            dragFrom = list.indexOfChild(row); dragTarget = dragFrom
            row.color = pal.accent
            row.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            row.parent?.requestDisallowInterceptTouchEvent(true)
            scroll.requestDisallowInterceptTouchEvent(true)
            true
        }
    }

    /** Mueve la fila arrastrada con el dedo y aparta las demás para dejarle hueco. */
    private fun dragMove(rawY: Float) {
        val v = dragRow ?: return
        val dy = rawY - dragStartY
        if (kotlin.math.abs(dy) > dp(6f)) dragMoved = true
        v.translationY = dy
        val slots = (0 until list.childCount).filter { list.getChildAt(it).tag != null }
        val h = v.height.toFloat().coerceAtLeast(1f)
        val center = v.top + dy + h / 2
        val target = slots.minByOrNull { kotlin.math.abs(list.getChildAt(it).let { c -> c.top + c.height / 2f } - center) } ?: dragFrom
        if (target != dragTarget) {
            dragTarget = target
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        for (i in slots) {
            if (i == dragFrom) continue
            val c = list.getChildAt(i)
            c.translationY = when {
                dragFrom < dragTarget && i in (dragFrom + 1)..dragTarget -> -h
                dragTarget < dragFrom && i in dragTarget until dragFrom -> h
                else -> 0f
            }
        }
    }

    private fun dragEnd(up: Boolean) {
        val v = dragRow ?: return
        dragRow = null
        for (i in 0 until list.childCount) list.getChildAt(i).translationY = 0f
        (v as DotTextView).color = pal.fg
        if (dragMoved) {
            if (dragTarget != dragFrom) { list.removeView(v); list.addView(v, dragTarget) }
            val order = (0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String }
            val rest = cfg.pinned.filter { it !in order }
            cfg.pinned = order + rest; builtRev = cfg.rev
        } else if (up) dragApp?.let { appMenu(it) }
        dragApp = null
    }

    private var dragApp: App? = null
    private var dragStartY = 0f
    private var lastRawY = 0f
    private var dragFrom = 0
    private var dragTarget = 0

    /** Fila de inicio que se está arrastrando para cambiar el orden. */
    private var dragRow: View? = null
    private var dragMoved = false
    /** Se pulsó "+": la app que elijas en el buscador se fija en inicio en vez de abrirse. */
    private var pickMode = false

    // ---------- Reloj, fecha, batería ----------
    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            handler.removeCallbacks(this)
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 30)
        }
    }

    private var blinkOn = true
    /** Animación: ~12 fotogramas por segundo, solo mientras la portada está visible. */
    private val frame = object : Runnable {
        override fun run() {
            val t = (System.nanoTime() - t0) / 1e9f
            if (cfg.animate) { wallDrawable.time = t; root.invalidate() }
            if (weather.visibility == View.VISIBLE) { weather.time = t; weather.invalidate() }
            if (cfg.animate || weather.visibility == View.VISIBLE) handler.postDelayed(this, 83)
        }
    }

    // ---------- Tiempo ----------
    private fun pickToy() {
        val names = Glyph.toys.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } + " — " + it.help }
        Dialogs.builder(this, pal.isLight).setTitle("Juguete de puntos")
            .setSingleChoiceItems(names.toTypedArray(), cfg.glyphToy) { d, w ->
                d.dismiss(); cfg.glyphToy = w; builtRev = cfg.rev; glyph.toy = w
                if (Glyph.toys[w].id == 10) pickPet()
            }
            .setNeutralButton("Quitar de inicio") { _, _ -> cfg.glyph = false; builtRev = cfg.rev; glyph.visibility = View.GONE }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun pickPet() {
        val names = Glyph.pets.map { it.lowercase().replaceFirstChar { c -> c.uppercase() } }
        Dialogs.builder(this, pal.isLight).setTitle("Elige tu mascota")
            .setSingleChoiceItems(names.toTypedArray(), cfg.glyphPet) { d, w ->
                d.dismiss(); cfg.glyphPet = w; builtRev = cfg.rev; glyph.pet = w
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun showWeather() {
        val code = cfg.wxCode
        if (!cfg.weather || code < 0 || searching) { weather.visibility = View.GONE; return }
        weather.sky = Sky.from(code, cfg.wxDay)
        weather.temp = cfg.wxTemp
        val wasHidden = weather.visibility != View.VISIBLE
        weather.visibility = View.VISIBLE
        if (wasHidden) { handler.removeCallbacks(frame); handler.post(frame) }
    }

    private fun updateWeather() {
        showWeather()
        if (cfg.weather && WeatherRepo.isStale(this)) WeatherRepo.refresh(this) { if (!isFinishing) showWeather() }
    }

    private val blink = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            query.cursorOn = blinkOn
            handler.postDelayed(this, 530)
        }
    }

    private val dayNames get() = if (I18n.en) arrayOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
        else arrayOf("DOM", "LUN", "MAR", "MIE", "JUE", "VIE", "SAB")
    private val monthNames get() = if (I18n.en) arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        else arrayOf("ENE", "FEB", "MAR", "ABR", "MAY", "JUN", "JUL", "AGO", "SEP", "OCT", "NOV", "DIC")

    private fun updateClock() {
        val c = Calendar.getInstance()
        val is24 = android.text.format.DateFormat.is24HourFormat(this)
        val h = if (is24) c.get(Calendar.HOUR_OF_DAY) else c.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        clock.text = "%02d:%02d".format(h, c.get(Calendar.MINUTE))
        // puntos apagados de la hora: el mismo color que los LEDs apagados del fondo
        clock.ghost = if (cfg.ghostDots) (if (Wallpapers.byId(cfg.wallpaper).pattern.baseGrid) wallDrawable.offColor else pal.ghost) else null
        clock.accentChars = setOf(2) // los dos puntos, en el color de acento
        date.text = "%s %02d %s".format(dayNames[c.get(Calendar.DAY_OF_WEEK) - 1], c.get(Calendar.DAY_OF_MONTH),
            monthNames[c.get(Calendar.MONTH)])
        info.text = when {
            battery < 0 -> ""
            charging -> "BAT $battery% +"
            else -> "BAT $battery%"
        }
        info.color = if (battery in 0..15 && !charging) pal.accent else pal.dim
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            battery = if (l >= 0) l * 100 / s else -1
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            if (::info.isInitialized) updateClock()
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { apps = Apps.load(c); render() }
    }

    // ---------- Búsqueda y apertura ----------
    private fun launch(app: App) {
        when (app) {
            SETTINGS -> openSettings()
            EXIT -> ExitLauncher.show(this, light = pal.isLight)
            else -> if (pickMode) {
                pickMode = false
                val visible = cfg.pinned.filter { k -> apps.any { it.key == k } }
                if (app.key !in visible) { cfg.pinned = visible + app.key; builtRev = cfg.rev }
                toast("${app.label} en inicio")
                reset(); render(); return
            } else {
                if (!Apps.launch(this, app.key)) apps = Apps.load(this)
                @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            }
        }
        handler.postDelayed({ reset() }, 300)
    }

    private fun openSettings() {
        hideKeyboard()
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun requestDefault() {
        @Suppress("DEPRECATION")
        try { startActivityForResult(HomeRole.requestIntent(this), REQ_HOME) } catch (_: Exception) { safeStart(HomeRole.settingsIntent()) }
    }

    private fun appMenu(app: App) {
        val favs = cfg.pinned
        val idx = favs.indexOf(app.key)
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        if (idx >= 0) {
            opts += "Quitar de inicio" to { cfg.pinned = favs - app.key; builtRev = cfg.rev; render() }
            if (idx > 0) opts += "Subir" to {
                cfg.pinned = favs.toMutableList().apply { removeAt(idx); add(idx - 1, app.key) }; builtRev = cfg.rev; render()
            }
            if (idx < favs.size - 1) opts += "Bajar" to {
                cfg.pinned = favs.toMutableList().apply { removeAt(idx); add(idx + 1, app.key) }; builtRev = cfg.rev; render()
            }
        } else {
            opts += "Fijar en inicio" to {
                val visible = favs.filter { k -> apps.any { it.key == k } }
                if (visible.size >= cfg.homeCount)
                    toast("Inicio ya tiene ${cfg.homeCount} apps. Quita una o sube el número en Ajustes.")
                else { cfg.pinned = visible + app.key; builtRev = cfg.rev; reset(); render() }
            }
        }
        val refresh = { apps = Apps.load(this); builtRev = cfg.rev; render() }
        opts += "Renombrar" to { AppEdit.rename(this, pal.isLight, app, refresh) }
        opts += "Etiquetas para buscar" to { AppEdit.tags(this, pal.isLight, app, refresh) }
        opts += "Usar al deslizar ←" to { cfg.swipeLeft = app.key; builtRev = cfg.rev; toast("Deslizar ← abre ${app.label}") }
        opts += "Usar al deslizar →" to { cfg.swipeRight = app.key; builtRev = cfg.rev; toast("Deslizar → abre ${app.label}") }
        opts += "Información de la app" to {
            safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.component.packageName}")))
        }
        opts += "Desinstalar" to {
            @Suppress("DEPRECATION")
            safeStart(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${app.component.packageName}")))
        }
        Dialogs.builder(this, pal.isLight).setTitle(app.label)
            .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }.show()
    }

    // ---------- Gestos ----------
    private var detector: GestureDetector? = null

    private fun installGestures() {
        detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val s = e1 ?: return false
                val dx = e2.x - s.x
                val dy = e2.y - s.y
                if (abs(dx) > abs(dy) * 1.3f && abs(dx) > dp(70f)) {
                    // ← (el dedo va hacia la izquierda) / → (hacia la derecha)
                    val key = if (dx < 0) cfg.swipeLeft else cfg.swipeRight
                    if (key.isNotEmpty()) {
                        if (!Apps.launch(this@MainActivity, key)) toast("La app ya no está instalada")
                        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
                    } else toast("Elige qué app abrir en Ajustes › Deslizar")
                    return true
                }
                if (abs(dy) > abs(dx) && abs(dy) > dp(60f)) {
                    // En el buscador la lista se desplaza arriba y abajo: deslizar hacia abajo solo cierra
                    // si el gesto empezó con la lista ya arriba del todo (si no, es scroll, no cerrar)
                    if (searching && dy > 0 && !topAtDown) return false
                    if (dy > 0) { if (isKeyboardOpen()) hideKeyboard() else expandNotifications(); return true }
                    // Hacia arriba abre el buscador, salvo si empieza en el borde de abajo (ese gesto es del sistema)
                    // o si ya estás buscando (entonces el gesto desplaza la lista)
                    if (searching || s.y > root.height - dp(110f)) return false
                    openKeyboard(); render()
                    return true
                }
                return false
            }
        })
            // tocar cualquier hueco abre el buscador (sin el filtro de orden, que solo sale con ">")
        root.setOnClickListener { openKeyboard(); render() }
        // mantener pulsado el fondo abre los ajustes
        // mantener pulsado un hueco vacío abre los ajustes: se detecta en dispatchTouchEvent, porque la
        // lista de apps (ScrollView) se queda con los toques y el fondo nunca los recibía
    }

    // ---------- mantener pulsado en un hueco vacío → ajustes
    private var lpX = 0f; private var lpY = 0f; private var lpFired = false
    private val longPress = Runnable {
        if (dragRow == null && !isFinishing) {
            lpFired = true
            root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            openSettings()
        }
    }

    /** ¿Hay algo que se pueda tocar (app, botón, mascota…) bajo el punto de pantalla (x, y)? */
    private fun touchableAt(v: View, x: Float, y: Float): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        if (x < loc[0] || y < loc[1] || x >= loc[0] + v.width || y >= loc[1] + v.height) return false
        if (v !== root && v !== scroll && (v.isClickable || v.isLongClickable)) return true
        if (v is android.view.ViewGroup) for (i in v.childCount - 1 downTo 0) if (touchableAt(v.getChildAt(i), x, y)) return true
        return false
    }

    /** Devuelve true si el gesto ya abrió los ajustes (y hay que tragarse el resto). */
    private fun watchLongPress(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lpFired = false
                handler.removeCallbacks(longPress)
                if (::root.isInitialized && !touchableAt(root, ev.rawX, ev.rawY)) {
                    lpX = ev.rawX; lpY = ev.rawY
                    handler.postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE ->
                if (kotlin.math.hypot(ev.rawX - lpX, ev.rawY - lpY) > android.view.ViewConfiguration.get(this).scaledTouchSlop)
                    handler.removeCallbacks(longPress)
            MotionEvent.ACTION_POINTER_DOWN -> handler.removeCallbacks(longPress)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                if (lpFired) {
                    lpFired = false
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                    return true
                }
            }
        }
        return lpFired
    }

    /** ¿Estaba la lista arriba del todo al poner el dedo? */
    private var topAtDown = true

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastRawY = ev.rawY
        if (ev.actionMasked == MotionEvent.ACTION_DOWN)
            topAtDown = !::scroll.isInitialized || !scroll.canScrollVertically(-1)
        if (dragRow != null) { // arrastrando un acceso: sin gestos, la fila sigue al dedo
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> dragMove(ev.rawY)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragEnd(ev.actionMasked == MotionEvent.ACTION_UP)
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                }
            }
            return true
        }
        if (watchLongPress(ev)) return true
        val fling = detector?.onTouchEvent(ev) == true && ev.action == MotionEvent.ACTION_UP
        if (fling) {
            val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel); cancel.recycle()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!input.hasFocus() && event.isPrintingKey) {
            input.requestFocus(); input.append(event.unicodeChar.toChar().toString()); return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- Utilidades ----------
    /** Volver a dibujar todo (al moverse la lista hay que recolocar los puntos en la rejilla). */
    private fun invalidateAll(v: View) {
        v.invalidate()
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) invalidateAll(v.getChildAt(i))
    }

    private fun openKeyboard() {
        input.requestFocus()
        input.setSelection(input.text.length)
        getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        input.clearFocus()
    }

    /** Solo para pruebas: Robolectric no sabe si el teclado está abierto. */
    internal var keyboardOpenForTest: Boolean? = null

    private fun isKeyboardOpen(): Boolean = keyboardOpenForTest ?: (
        Build.VERSION.SDK_INT >= 30 && root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true)

    private fun toast(s: String) = Toast.makeText(this, I18n.tr(s), Toast.LENGTH_SHORT).show()

    @SuppressLint("WrongConstant")
    private fun expandNotifications() {
        try {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        } catch (_: Exception) { }
    }

    private fun safeStart(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}

object SystemBars {
    fun apply(window: android.view.Window, light: Boolean, bg: Int) {
        window.decorView.setBackgroundColor(bg)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val l = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) l else 0, l)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
    }
}

object Dialogs {
    fun builder(a: Activity, light: Boolean): AlertDialog.Builder = TrBuilder(
        a, if (light) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert else android.R.style.Theme_DeviceDefault_Dialog_Alert
    )

    /** Diálogo que traduce título, mensaje, opciones y botones al idioma de Punto. */
    private class TrBuilder(a: Activity, theme: Int) : AlertDialog.Builder(a, theme) {
        private fun tr(c: CharSequence?) = I18n.tr(c)
        private fun trAll(items: Array<out CharSequence>?) = items?.map { I18n.tr(it) ?: "" }?.toTypedArray()
        override fun setTitle(title: CharSequence?): AlertDialog.Builder = super.setTitle(tr(title))
        override fun setMessage(message: CharSequence?): AlertDialog.Builder = super.setMessage(tr(message))
        override fun setItems(items: Array<out CharSequence>?, listener: android.content.DialogInterface.OnClickListener?): AlertDialog.Builder =
            super.setItems(trAll(items), listener)
        override fun setSingleChoiceItems(items: Array<out CharSequence>?, checkedItem: Int, listener: android.content.DialogInterface.OnClickListener?): AlertDialog.Builder =
            super.setSingleChoiceItems(trAll(items), checkedItem, listener)
        override fun setPositiveButton(text: CharSequence?, listener: android.content.DialogInterface.OnClickListener?): AlertDialog.Builder =
            super.setPositiveButton(tr(text), listener)
        override fun setNegativeButton(text: CharSequence?, listener: android.content.DialogInterface.OnClickListener?): AlertDialog.Builder =
            super.setNegativeButton(tr(text), listener)
        override fun setNeutralButton(text: CharSequence?, listener: android.content.DialogInterface.OnClickListener?): AlertDialog.Builder =
            super.setNeutralButton(tr(text), listener)
    }
}

/** Salida de emergencia: abrir otro launcher instalado o cambiar el predeterminado. */
object ExitLauncher {
    fun show(a: Activity, light: Boolean) {
        val others = HomeRole.others(a)
        val opts = others.map { "Abrir ${it.first}" } + "Cambiar launcher predeterminado" + "Ajustes del móvil"
        Dialogs.builder(a, light).setTitle("Salir de Punto")
            .setItems(opts.toTypedArray()) { _, w ->
                try {
                    when {
                        w < others.size -> a.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                            .setComponent(others[w].second).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        w == others.size -> a.startActivity(HomeRole.settingsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else -> a.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                } catch (_: Exception) {
                    a.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
