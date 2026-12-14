package com.tinta.launcher

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView

/** Ajustes, con la misma estética de puntos. Cada fila: etiqueta tenue + valor; tocar para cambiar. */
class SettingsActivity : Activity() {

    private val cfg by lazy { Config(this) }
    private lateinit var pal: Palette
    private lateinit var box: LinearLayout
    private var scroll: ScrollView? = null
    private var apps: List<App> = emptyList()
    /** Apartado abierto (null = lista de apartados). */
    private var page: String? = null
    private var resetScroll = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
    }

    override fun onResume() {
        super.onResume()
        // tras volver del selector de fondos o del diálogo de launcher, repintar
        build()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()

    private fun dots(size: Float, color: Int) = DotTextView(this).apply {
        dot = dp(size * cfg.textScale); this.color = color; accent = pal.accent
    }

    private fun build() {
        pal = Wallpapers.byId(cfg.wallpaper).palette
        apps = Apps.load(this)
        SystemBars.apply(window, pal.isLight, pal.bg)

        // al cambiar un ajuste se repinta la lista pero sin moverse del sitio
        scroll?.let { sv ->
            sv.setBackgroundColor(pal.bg)
            val y = if (resetScroll) 0 else sv.scrollY
            resetScroll = false
            box.removeAllViews()
            fill()
            sv.post { sv.scrollTo(0, y) }
            return
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        this.scroll = scroll
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(28f), px(36f), px(28f), px(36f))
        }
        scroll.addView(box)
        setContentView(scroll)
        fill()
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val s = insets.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom
            } else {
                @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
            }
            box.setPadding(px(28f), px(36f) + top, px(28f), px(36f) + bottom)
            insets
        }
    }

    private fun fill() {

        box.addView(dots(5f, pal.fg).apply {
            text = "< " + (page ?: "AJUSTES"); accentChars = setOf(0); fitWidth = true
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(28f)))

        // si GitHub tiene una versión nueva, se ve nada más entrar
        if (page == null && Updater.available(this) > 0) updateRow()

        // idioma: siempre en los dos idiomas, para encontrarlo aunque no entiendas el que está puesto
        if (page == null) row("IDIOMA · LANGUAGE", if (I18n.en) "ENGLISH" else "ESPAÑOL") {
            I18n.set(this, if (I18n.en) "es" else "en"); build()
        }

        val isDefault = HomeRole.isDefault(this)
        if (page == null)
        row("LAUNCHER PREDETERMINADO", if (isDefault) "SI" else "NO · ACTIVAR", accent = !isDefault,
            info = "Hace que el botón de inicio del móvil abra Punto.") {
            @Suppress("DEPRECATION")
            try { startActivityForResult(HomeRole.requestIntent(this), 1) } catch (_: Exception) { start(HomeRole.settingsIntent()) }
        }
        if (page == null) row("DIARIO DE BIENESTAR", "ESCRIBIR HOY >",
            info = "Cada día: cómo te has sentido, algo por lo que estar agradecido, algo a mejorar y algo que quieres conseguir. " +
                "Con resumen de la semana, el mes y el año. También lo encuentras al buscar «diario» y puedes fijarlo en inicio.") {
            startActivity(Intent(this, DiaryActivity::class.java))
        }
        section("PANTALLA", "FONDO, LETRA, MASCOTA, TIEMPO Y APPS EN INICIO") {
            val wall = Wallpapers.byId(cfg.wallpaper)
            row("FONDO", "${wall.palette.name} · ${wall.pattern.name}", info = "Colores y dibujo de puntos del fondo.") {
                startActivity(Intent(this, WallpaperActivity::class.java))
            }
            row("CREAR FONDO", "TEMAS O FOTO >", info = "Elige temas (musica, espacio, mar...) y colores y Punto dibuja un fondo original. Tambien convierte tus fotos en puntos.") {
                startActivity(Intent(this, WallpaperMakerActivity::class.java))
            }
            val scales = listOf(0.75f, 1f, 1.3f, 1.6f)
            val scaleNames = listOf("PEQUEÑA", "NORMAL", "GRANDE", "ENORME")
            val si = scales.indexOfFirst { kotlin.math.abs(it - cfg.textScale) < 0.01f }.coerceAtLeast(1)
            row("TAMAÑO DE LETRA", scaleNames[si],
                info = "Agranda o reduce los textos de inicio y de ajustes. En normal los puntos encajan justo con los del fondo.") {
                pick("Tamaño de letra", scaleNames, si) { cfg.textScale = scales[it] }
            }
            row("JUGUETES DE PUNTOS", if (cfg.glyph) Glyph.toys.getOrNull(cfg.glyphToy)?.name ?: "SI" else "NO",
                info = "Circulo de puntos en inicio, como el de los Nothing: cara o cruz, dado, bola magica, caritas, botella, reloj, bateria... Toca para jugar, manten pulsado para cambiar.") {
                val names = listOf("No mostrar") + Glyph.toys.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
                pick("Juguetes de puntos", names, if (cfg.glyph) cfg.glyphToy + 1 else 0) {
                    if (it == 0) cfg.glyph = false else { cfg.glyph = true; cfg.glyphToy = it - 1 }
                }
            }
            row("MASCOTA", Glyph.pets[cfg.glyphPet.coerceIn(0, Glyph.pets.size - 1)],
                info = "El animalito del juguete MASCOTA (el perro es un shiba inu). Parpadea, se duerme de noche y salta si lo tocas.") {
                pick("Mascota", Glyph.pets.map { it.lowercase().replaceFirstChar { c -> c.uppercase() } }, cfg.glyphPet) {
                    cfg.glyphPet = it; cfg.glyph = true; cfg.glyphToy = Glyph.toys.indexOfFirst { t -> t.id == 10 }
                }
            }
            row("JUEGO DE LA VIDA", "DIBUJAR >", info = "Fondo especial: tocas las casillas que empiezan vivas y el fondo simula el juego de la vida de Conway en tiempo real. Si todo muere o se para, vuelve a empezar.") {
                startActivity(Intent(this, LifeActivity::class.java))
            }
            val soundNames = listOf("NUNCA", "AL TOCARLA", "AL TOCARLA Y AL SALUDAR")
            row("SONIDO DE LA MASCOTA", soundNames[cfg.petSound.coerceIn(0, 2)],
                info = "Ladra, maulla, pia... segun el animal. Solo suena con el movil en modo sonido, nunca en silencio ni vibracion. Al desbloquear siempre te saluda contenta.") {
                pick("Sonido de la mascota", listOf("Nunca", "Al tocarla", "Al tocarla y al saludarte al desbloquear"), cfg.petSound) { cfg.petSound = it }
            }
            row("BOTON DE AJUSTES EN INICIO", if (cfg.hideSettingsButton) "NO" else "SI",
                info = "Los tres puntos rojos de abajo. Si los quitas, la única forma de entrar a ajustes es mantener pulsado un hueco vacío de la pantalla de inicio (funciona siempre, también con los puntos puestos).") {
                cfg.hideSettingsButton = !cfg.hideSettingsButton; build()
            }
            row("FONDO ANIMADO", if (cfg.animate) "SI" else "NO", info = "El dibujo del fondo se mueve despacio. Gasta algo más de batería.") {
                cfg.animate = !cfg.animate; build()
            }
            row("FONDO EN EL SISTEMA", if (cfg.syncSystem) "SI" else "NO",
                info = "Pone el mismo fondo en la pantalla de bloqueo y detrás de las apps. Con el fondo animado encendido también se mueve allí (Android pide confirmarlo una vez).") {
                cfg.syncSystem = !cfg.syncSystem
                if (cfg.syncSystem) SystemWallpaper.apply(this)
                build()
            }
            row("TIEMPO EN EL FONDO", if (!cfg.weather) "NO" else if (WeatherRepo.hasPermission(this)) "SI" else "SI · FALTA UBICACION",
                accent = cfg.weather && !WeatherRepo.hasPermission(this),
                info = "Muestra el tiempo de tu zona con un icono animado de puntos. Necesita la ubicación aproximada.") {
                if (!cfg.weather) {
                    cfg.weather = true; cfg.wxTime = 0L
                    if (!WeatherRepo.hasPermission(this))
                        requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 2)
                } else if (!WeatherRepo.hasPermission(this)) {
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 2)
                } else cfg.weather = false
                build()
            }
            if (cfg.weather) row("AL TOCAR EL TIEMPO", if (cfg.weatherApp.isEmpty()) "AUTO" else appName(cfg.weatherApp),
                info = "App que se abre al tocar el tiempo. En automático usa la del tiempo de tu móvil (Nothing, Pixel, Samsung, Xiaomi…).") {
                pickApp("Al tocar el tiempo abrir…", noneLabel = "La del tiempo del móvil (automático)") { cfg.weatherApp = it }
            }
            row("APPS EN INICIO", "${cfg.homeCount}", info = "Cuántas apps fijadas caben en la pantalla de inicio.") {
                val nums = (1..12).map { "$it" }
                pick("Apps en inicio", nums, cfg.homeCount - 1) { cfg.homeCount = it + 1 }
            }
            row("LADO", listOf("IZQUIERDA", "CENTRO", "DERECHA")[cfg.align], info = "Hacia dónde se alinean la hora y las apps.") {
                pick("Lado de las apps", listOf("Izquierda", "Centro", "Derecha"), cfg.align) { cfg.align = it }
            }
            row("PUNTOS APAGADOS HORA", if (cfg.ghostDots) "SI" else "NO",
                info = "Deja ver tenues los puntos apagados de los números de la hora, como un panel de LEDs.") {
                cfg.ghostDots = !cfg.ghostDots; build()
            }

        }
        section("BUSCADOR", "ABRIR SOLA, TECLADO AL VOLVER, NOMBRES Y ETIQUETAS") {
            row("ABRIR SOLA SI SOLO HAY UNA", if (cfg.autoOpen) "SI" else "NO",
                info = "Al buscar, si lo que escribes solo encaja con una app, se abre sola sin pulsar nada.") {
                cfg.autoOpen = !cfg.autoOpen; build()
            }
            row("TECLADO AL VOLVER", if (cfg.autoKeyboard) "SI" else "NO",
                info = "Cada vez que vuelves a inicio se abre el teclado para buscar directamente.") {
                cfg.autoKeyboard = !cfg.autoKeyboard; build()
            }
            val renamed = cfg.names.size; val tagged = cfg.tags.size
            row("NOMBRES Y ETIQUETAS", if (renamed + tagged == 0) "NINGUNA · TOCA" else "$renamed NOMBRES · $tagged ETIQUETAS",
                info = "Cambia el nombre de una app o ponle palabras para encontrarla (p. ej. «banco» para la app de tu banco). " +
                    "También manteniendo pulsada una app.") {
                pickApp("¿Qué app?", noneLabel = null) { key ->
                    apps.firstOrNull { it.key == key }?.let { AppEdit.menu(this, pal.isLight, it) { build() } }
                }
            }

        }
        section("TECLADO", "TECLADO DE PUNTOS EN TODO EL MOVIL, SUGERENCIAS Y CORRECTOR") {
            val kbState = Keyboard.state(this)
            row("TECLADO EN TODO EL MOVIL", when (kbState) { 2 -> "SI"; 1 -> "PASO 2 · ELEGIRLO"; else -> "NO · ACTIVAR" },
                accent = kbState < 2, info = "Usa el teclado de puntos de Punto también en el resto de apps.") { Keyboard.makeDefault(this) }
            row("SUGERENCIAS", if (cfg.kbSuggest) "SI" else "NO",
                info = "Tres palabras encima de las teclas: la que estás escribiendo terminada, corregida o la siguiente que sueles poner. Usa el corrector del móvil (el de Google si lo tienes) y aprende de lo que escribes, solo en este móvil.") {
                cfg.kbSuggest = !cfg.kbSuggest; build()
            }
            row("DICTADO POR VOZ", if (cfg.kbVoice) "SI" else "NO",
                info = "Micrófono a la derecha de la barra de sugerencias: tócalo y habla, el texto va saliendo mientras hablas. " +
                    "Usa el reconocimiento de voz del móvil (el de Google). La primera vez pide permiso para el micrófono.") {
                cfg.kbVoice = !cfg.kbVoice; build()
            }
            if (cfg.kbSuggest) row("CORRECTOR AUTOMATICO", if (cfg.kbAutocorrect) "SI" else "NO",
                info = "Al pulsar espacio corrige la palabra si está mal escrita y pone las tildes que faltan. Si no la querías, borra justo después y vuelve a lo que escribiste.") {
                cfg.kbAutocorrect = !cfg.kbAutocorrect; build()
            }
            if (cfg.kbSuggest) {
                val g = Keyboard.spellChecker(this)
                row("CORRECTOR DE GOOGLE", when (g) { 2 -> "ACTIVO"; 1 -> "ACTIVAR"; else -> "NO HAY" }, accent = g == 1,
                    info = "El teclado de puntos usa el corrector ortográfico del sistema, el mismo que usa Google, para corregir y sugerir. " +
                        "Tócalo para abrir los ajustes del móvil y activarlo (Corrector ortográfico · Google).") { Keyboard.openSpellSettings(this) }
            }
            if (cfg.kbSuggest) row("OLVIDAR PALABRAS", "BORRAR", info = "Borra las palabras que el teclado ha aprendido de lo que escribes.") {
                Predictor.forget(java.io.File(filesDir, "teclado.txt"))
                android.widget.Toast.makeText(this, I18n.tr("Palabras aprendidas borradas"), android.widget.Toast.LENGTH_SHORT).show()
            }

        }
        // Bienestar va directo a su pantalla (antes había que tocar dos veces)
        if (page == null) {
            val blk = Blocker(this)
            val st = when {
                !blk.enabled -> "APAGADO"
                !Blocker.ready(this) -> "FALTAN PERMISOS"
                else -> "HOY ${blk.usedMin} DE ${blk.limitMin} MIN"
            }
            nav("BIENESTAR", "$st · LIMITE DIARIO, PAUSAS Y TEMPORIZADORES POR APP") {
                startActivity(Intent(this, BlockerSettingsActivity::class.java))
            }
        }
        section("GESTOS", "QUE ABRE DESLIZAR O TOCAR LA HORA") {
            row("DESLIZAR <", appName(cfg.swipeLeft), info = "App que se abre al deslizar el dedo hacia la izquierda en inicio.") {
                pickApp("Deslizar a la izquierda abre…") { cfg.swipeLeft = it }
            }
            row("DESLIZAR >", appName(cfg.swipeRight), info = "App que se abre al deslizar el dedo hacia la derecha en inicio.") {
                pickApp("Deslizar a la derecha abre…") { cfg.swipeRight = it }
            }
            row("TOCAR LA HORA", if (cfg.clockApp.isEmpty()) "AUTO" else appName(cfg.clockApp),
                info = "App que se abre al tocar la hora. En automático usa el reloj de tu móvil.") {
                pickApp("Al tocar la hora abrir…", noneLabel = "Reloj del sistema (automático)") { cfg.clockApp = it }
            }

        }
        section("ACTUALIZACIONES", "BUSCAR E INSTALAR VERSIONES NUEVAS") {
            if (Updater.available(this) == 0L) updateRow()
            row("ACTUALIZAR SOLO", if (Updater.auto(this)) "SI · SIN PREGUNTAR" else "NO",
                info = "Si hay versión nueva se instala sola al volver a inicio. Si no, te avisa y tú decides.") {
                Updater.setAuto(this, !Updater.auto(this)); build()
            }
            val repo = Updater.repo(this)
            if (repo.isNotEmpty() && !Updater.canInstall(this))
                row("PERMISO PARA INSTALAR", "NO · ACTIVAR", accent = true,
                    info = "Android tiene que dejar a Punto instalar sus propias actualizaciones.") { Updater.openInstallPermission(this) }
            row("DESDE GITHUB", if (repo.isEmpty()) "SIN CONFIGURAR · TOCA" else repo, accent = repo.isEmpty(),
                info = "Repositorio del que se descargan las versiones nuevas.") { askRepo() }

        }
        section("EMERGENCIA", "OTRO LAUNCHER Y AJUSTES DEL MOVIL") {
            row("SALIR DEL LAUNCHER", "OTRO LAUNCHER", accent = true,
                info = "Por si algo falla: abre otro launcher o cambia el predeterminado.") { ExitLauncher.show(this, pal.isLight) }
            row("AJUSTES DEL MOVIL", ">", info = "Abre los ajustes de Android.") { start(Intent(android.provider.Settings.ACTION_SETTINGS)) }

        }
        if (page != null) return
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(32f)))
        box.addView(para("PUNTO ${versionName()}", GREY, pal.dim, 0f), LinearLayout.LayoutParams(-1, -2))
        box.addView(para("MANTEN PULSADA UNA APP: FIJAR, RENOMBRAR, ETIQUETAS", GREY, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
        box.addView(para("ESCRIBE SALIR PARA ESTE MENU", GREY, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
    }

    private fun askRepo() {
        val input = android.widget.EditText(this).apply {
            setText(Updater.repo(this@SettingsActivity)); hint = "usuario/repositorio"; setSingleLine()
        }
        val box = android.widget.FrameLayout(this).apply { setPadding(px(22f), px(8f), px(22f), 0); addView(input) }
        Dialogs.builder(this, pal.isLight).setTitle("Repositorio de GitHub")
            .setMessage("Punto se actualizará con descargar/punto.apk de este repositorio (tiene que ser público).")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ -> Updater.setRepo(this, input.text.toString()); build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    /** En la lista principal, cada apartado es una fila que abre su submenú; dentro, solo sus ajustes. */
    private fun section(t: String, summary: String, body: () -> Unit) {
        when (page) {
            null -> nav(t, summary) { page = t; resetScroll = true; build() }
            t -> body()
        }
    }

    private fun back() {
        if (page == null) finish() else { page = null; resetScroll = true; build() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { back() }

    /** Buscar e instalar la versión nueva de GitHub; los ajustes, apps fijadas y fondo se conservan. */
    private fun updateRow() {
        val avail = Updater.available(this) > 0
        val st = Updater.status(this).takeIf { it.isNotEmpty() && !it.startsWith("NUEVA") && !it.startsWith("AL DIA") }
        row(if (avail) "VERSION NUEVA" else "ACTUALIZAR PUNTO",
            if (avail) "INSTALAR ${Updater.availableName(this)} >" else st ?: "BUSCAR · TIENES ${BuildConfig.VERSION_NAME}",
            accent = avail,
            info = "Busca en GitHub la última versión y la instala encima. Se conservan todos tus ajustes, " +
                "apps fijadas, nombres, etiquetas y fondo.") {
            Updater.check(this, manual = true) { if (!isFinishing) build() }
        }
    }

    // Solo dos tamaños de letra en las filas: el blanco (lo importante) y el gris (lo que lo explica).
    // Los textos largos saltan de línea en vez de encogerse, así todos miden lo mismo.
    private fun para(t: String, size: Float, color: Int, topPad: Float) = DotParagraph(this).apply {
        text = t; dot = dp(size * cfg.textScale); this.color = color; setPadding(0, px(topPad), 0, 0)
    }

    private fun row(label: String, value: String, accent: Boolean = false, info: String? = null, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(12f), 0, px(12f))
            setOnClickListener { onClick() }
        }
        r.addView(para(label, GREY, pal.dim, 0f), LinearLayout.LayoutParams(-1, -2))
        r.addView(para(value, WHITE, if (accent) pal.accent else pal.fg, 8f), LinearLayout.LayoutParams(-1, -2))
        if (info != null) r.addView(para(info, GREY, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
        box.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    /** Fila de un apartado: nombre corto en blanco y debajo, en gris, lo que contiene. */
    private fun nav(name: String, summary: String, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(14f), 0, px(14f))
            setOnClickListener { onClick() }
        }
        r.addView(para("$name >", WHITE, pal.fg, 0f), LinearLayout.LayoutParams(-1, -2))
        r.addView(para(summary, GREY, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
        box.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    private companion object { const val WHITE = 3f; const val GREY = 1.8f }

    private fun appName(key: String) =
        if (key.isEmpty()) "NADA" else apps.firstOrNull { it.key == key }?.label ?: "NO INSTALADA"

    private fun pick(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        Dialogs.builder(this, pal.isLight).setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), selected) { d, w -> onPick(w); d.dismiss(); build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun pickApp(title: String, noneLabel: String? = "Nada", onPick: (String) -> Unit) {
        val off = if (noneLabel == null) 0 else 1
        val names = listOfNotNull(noneLabel) + apps.map { if (it.label != it.orig) "${it.label} (${it.orig})" else it.label }
        Dialogs.builder(this, pal.isLight).setTitle(title)
            .setItems(names.toTypedArray()) { _, w -> onPick(if (w < off) "" else apps[w - off].key); build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun start(i: Intent) {
        try { startActivity(i) } catch (_: Exception) { }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) { Keyboard.onFocus(this); build() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2 && !WeatherRepo.hasPermission(this)) {
            android.widget.Toast.makeText(this, I18n.tr("Sin ubicación no puedo saber el tiempo de tu zona"), android.widget.Toast.LENGTH_LONG).show()
        }
        build()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && !HomeRole.isDefault(this)) start(HomeRole.settingsIntent())
    }
}

object Keyboard {
    private fun imm(ctx: android.content.Context) =
        ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)

    private fun myId(ctx: android.content.Context): String? =
        imm(ctx)?.inputMethodList?.firstOrNull { it.packageName == ctx.packageName }?.id

    /** 0 = no activado, 1 = activado pero no es el teclado del sistema, 2 = es el teclado del sistema */
    fun state(ctx: android.content.Context): Int {
        val imm = imm(ctx) ?: return 0
        val mine = imm.enabledInputMethodList.firstOrNull { it.packageName == ctx.packageName } ?: return 0
        val current = android.provider.Settings.Secure.getString(ctx.contentResolver,
            android.provider.Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        return if (current == mine.id) 2 else 1
    }

    /** Corrector ortográfico del sistema (el de Google): 2 = activo, 1 = desactivado. */
    fun spellChecker(ctx: android.content.Context): Int {
        val tsm = ctx.getSystemService(android.content.Context.TEXT_SERVICES_MANAGER_SERVICE) as? android.view.textservice.TextServicesManager ?: return 1
        return try {
            if (android.os.Build.VERSION.SDK_INT >= 31) { if (tsm.isSpellCheckerEnabled && tsm.currentSpellCheckerInfo != null) 2 else 1 }
            else {
                val s = tsm.newSpellCheckerSession(null, null, object : android.view.textservice.SpellCheckerSession.SpellCheckerSessionListener {
                    @Deprecated("Deprecated in Java") override fun onGetSuggestions(r: Array<out android.view.textservice.SuggestionsInfo>?) {}
                    override fun onGetSentenceSuggestions(r: Array<out android.view.textservice.SentenceSuggestionsInfo>?) {}
                }, true)
                if (s != null) { s.close(); 2 } else 1
            }
        } catch (_: Exception) { 1 }
    }

    /** Abre la pantalla del corrector ortográfico del móvil (o la de teclados si la marca la esconde). */
    fun openSpellSettings(a: android.app.Activity) {
        val tries = listOf(
            android.content.Intent().setClassName("com.android.settings", "com.android.settings.Settings\$SpellCheckersSettingsActivity"),
            android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS),
            android.content.Intent(android.provider.Settings.ACTION_LOCALE_SETTINGS))
        for (i in tries) try { a.startActivity(i); return } catch (_: Exception) { }
    }

    fun canSwitchSilently(ctx: android.content.Context) =
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Pone el teclado de Punto como teclado de todo el móvil.
     * Con el permiso concedido por ADB lo hace directamente; si no, guía en dos pasos
     * (activarlo en Ajustes y elegirlo), que es lo único que Android permite a una app.
     */
    fun makeDefault(a: android.app.Activity) {
        val id = myId(a) ?: return
        val cr = a.contentResolver
        if (canSwitchSilently(a)) {
            try {
                val S = android.provider.Settings.Secure.ENABLED_INPUT_METHODS
                val enabled = android.provider.Settings.Secure.getString(cr, S) ?: ""
                if (enabled.split(':').none { it.substringBefore(';') == id })
                    android.provider.Settings.Secure.putString(cr, S, if (enabled.isEmpty()) id else "$enabled:$id")
                android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD, id)
                android.widget.Toast.makeText(a, I18n.tr("Teclado de puntos activado en todo el móvil"), android.widget.Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) { }
        }
        when (state(a)) {
            0 -> {
                Config(a).keyboardPending = true
                android.widget.Toast.makeText(a, I18n.tr("Activa «Punto · teclado» y vuelve atrás"), android.widget.Toast.LENGTH_LONG).show()
                try { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)) } catch (_: Exception) { }
            }
            else -> imm(a)?.showInputMethodPicker()
        }
    }

    /** Llamar al volver a tener el foco: si veníamos de activarlo, abrir el selector de teclado. */
    fun onFocus(a: android.app.Activity) {
        val cfg = Config(a)
        if (cfg.keyboardPending && state(a) == 1) {
            cfg.keyboardPending = false
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ imm(a)?.showInputMethodPicker() }, 300)
        } else if (state(a) == 2) cfg.keyboardPending = false
    }
}
