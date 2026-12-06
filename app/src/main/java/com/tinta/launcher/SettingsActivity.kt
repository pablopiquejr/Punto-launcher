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
    private var apps: List<App> = emptyList()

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
        dot = dp(size); this.color = color; accent = pal.accent
    }

    private fun build() {
        pal = Wallpapers.byId(cfg.wallpaper).palette
        apps = Apps.load(this)
        SystemBars.apply(window, pal.isLight, pal.bg)

        val scroll = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(28f), px(36f), px(28f), px(36f))
        }
        scroll.addView(box)
        setContentView(scroll)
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

        box.addView(dots(5f, pal.fg).apply {
            text = "< AJUSTES"; accentChars = setOf(0)
            setOnClickListener { finish() }
        })
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(28f)))

        val isDefault = HomeRole.isDefault(this)
        row("LAUNCHER PREDETERMINADO", if (isDefault) "SI" else "NO · ACTIVAR", accent = !isDefault) {
            @Suppress("DEPRECATION")
            try { startActivityForResult(HomeRole.requestIntent(this), 1) } catch (_: Exception) { start(HomeRole.settingsIntent()) }
        }
        section("PANTALLA")
        val wall = Wallpapers.byId(cfg.wallpaper)
        row("FONDO", "${wall.palette.name} · ${wall.pattern.name}") {
            startActivity(Intent(this, WallpaperActivity::class.java))
        }
        row("FONDO ANIMADO", if (cfg.animate) "SI" else "NO") { cfg.animate = !cfg.animate; build() }
        row("FONDO TAMBIEN EN EL SISTEMA", if (cfg.syncSystem) "SI" else "NO") {
            cfg.syncSystem = !cfg.syncSystem
            if (cfg.syncSystem) SystemWallpaper.apply(this)
            build()
        }
        row("TIEMPO EN EL FONDO", if (!cfg.weather) "NO" else if (WeatherRepo.hasPermission(this)) "SI" else "SI · FALTA UBICACION",
            accent = cfg.weather && !WeatherRepo.hasPermission(this)) {
            if (!cfg.weather) {
                cfg.weather = true; cfg.wxTime = 0L
                if (!WeatherRepo.hasPermission(this))
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 2)
            } else if (!WeatherRepo.hasPermission(this)) {
                requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 2)
            } else cfg.weather = false
            build()
        }
        if (cfg.weather) row("AL TOCAR EL TIEMPO", if (cfg.weatherApp.isEmpty()) "NOTHING WEATHER (AUTO)" else appName(cfg.weatherApp)) {
            pickApp("Al tocar el tiempo abrir…", noneLabel = "Nothing Weather (automático)") { cfg.weatherApp = it }
        }
        row("APPS EN INICIO", "${cfg.homeCount}") {
            val nums = (1..12).map { "$it" }
            pick("Apps en inicio", nums, cfg.homeCount - 1) { cfg.homeCount = it + 1 }
        }
        row("LADO", listOf("IZQUIERDA", "CENTRO", "DERECHA")[cfg.align]) {
            pick("Lado de las apps", listOf("Izquierda", "Centro", "Derecha"), cfg.align) { cfg.align = it }
        }
        row("PUNTOS APAGADOS EN LA HORA", if (cfg.ghostDots) "SI" else "NO") { cfg.ghostDots = !cfg.ghostDots; build() }
        row("ABRIR SI SOLO HAY UNA", if (cfg.autoOpen) "SI" else "NO") { cfg.autoOpen = !cfg.autoOpen; build() }
        row("TECLADO AL VOLVER A INICIO", if (cfg.autoKeyboard) "SI" else "NO") { cfg.autoKeyboard = !cfg.autoKeyboard; build() }

        section("TECLADO")
        val kbState = Keyboard.state(this)
        row("TECLADO EN TODO EL MOVIL", when (kbState) { 2 -> "SI"; 1 -> "PASO 2 · ELEGIRLO"; else -> "NO · ACTIVAR" },
            accent = kbState < 2) { Keyboard.makeDefault(this) }

        section("BIENESTAR")
        val blk = Blocker(this)
        row("BLOQUEO DE APPS", if (!blk.enabled) "NO" else if (!Blocker.ready(this)) "SI · FALTAN PERMISOS" else "HOY ${blk.usedMin} DE ${blk.limitMin} MIN",
            accent = blk.enabled && (blk.limitReached || !Blocker.ready(this))) {
            startActivity(Intent(this, BlockerSettingsActivity::class.java))
        }

        section("GESTOS")
        row("DESLIZAR <", appName(cfg.swipeLeft)) { pickApp("Deslizar a la izquierda abre…") { cfg.swipeLeft = it } }
        row("DESLIZAR >", appName(cfg.swipeRight)) { pickApp("Deslizar a la derecha abre…") { cfg.swipeRight = it } }
        row("TOCAR LA HORA", if (cfg.clockApp.isEmpty()) "RELOJ (AUTO)" else appName(cfg.clockApp)) {
            pickApp("Al tocar la hora abrir…", noneLabel = "Reloj del sistema (automático)") { cfg.clockApp = it }
        }

        section("ACTUALIZACIONES")
        val repo = Updater.repo(this)
        row("DESDE GITHUB", if (repo.isEmpty()) "SIN CONFIGURAR · TOCA" else repo, accent = repo.isEmpty()) { askRepo() }
        row("ACTUALIZAR SOLO", if (Updater.auto(this)) "SI · SIN PREGUNTAR" else "NO") {
            Updater.setAuto(this, !Updater.auto(this)); build()
        }
        if (repo.isNotEmpty() && !Updater.canInstall(this))
            row("PERMISO PARA INSTALAR", "NO · ACTIVAR", accent = true) { Updater.openInstallPermission(this) }
        row("BUSCAR ACTUALIZACION", if (Updater.available(this) > 0) "NUEVA VERSION ${Updater.availableName(this)} · TOCA"
            else Updater.status(this).takeIf { it.isNotEmpty() && !it.startsWith("NUEVA") } ?: "VERSION ${BuildConfig.VERSION_NAME} · TOCA") {
            Updater.check(this, manual = true) { if (!isFinishing) build() }
        }

        section("EMERGENCIA")
        row("SALIR DEL LAUNCHER", "OTRO LAUNCHER O AJUSTES", accent = true) { ExitLauncher.show(this, pal.isLight) }
        row("AJUSTES DEL MOVIL", ">") { start(Intent(android.provider.Settings.ACTION_SETTINGS)) }

        box.addView(View(this), LinearLayout.LayoutParams(-1, px(32f)))
        box.addView(dots(1.8f, pal.dim).apply { text = "PUNTO ${versionName()}" })
        box.addView(dots(1.8f, pal.dim).apply { text = "MANTEN PULSADA UNA APP PARA FIJARLA"; setPadding(0, px(8f), 0, 0) })
        box.addView(dots(1.8f, pal.dim).apply { text = "ESCRIBE SALIR PARA ESTE MENU"; setPadding(0, px(8f), 0, 0) })
    }

    private fun askRepo() {
        val input = android.widget.EditText(this).apply {
            setText(Updater.repo(this@SettingsActivity)); hint = "usuario/repositorio"; setSingleLine()
        }
        val box = android.widget.FrameLayout(this).apply { setPadding(px(22f), px(8f), px(22f), 0); addView(input) }
        Dialogs.builder(this, pal.isLight).setTitle("Repositorio de GitHub")
            .setMessage("Punto se actualizará con el APK de la última «release» de este repositorio (tiene que ser público).")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ -> Updater.setRepo(this, input.text.toString()); build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    private fun section(t: String) {
        box.addView(dots(2f, pal.accent).apply { text = t; setPadding(0, px(26f), 0, px(6f)) })
    }

    private fun row(label: String, value: String, accent: Boolean = false, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(12f), 0, px(12f))
            setOnClickListener { onClick() }
        }
        r.addView(dots(2f, pal.dim).apply { text = label })
        r.addView(dots(3.2f, if (accent) pal.accent else pal.fg).apply { text = value; setPadding(0, px(8f), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))
        box.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    private fun appName(key: String) =
        if (key.isEmpty()) "NADA" else apps.firstOrNull { it.key == key }?.label ?: "NO INSTALADA"

    private fun pick(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        Dialogs.builder(this, pal.isLight).setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), selected) { d, w -> onPick(w); d.dismiss(); build() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun pickApp(title: String, noneLabel: String = "Nada", onPick: (String) -> Unit) {
        val names = listOf(noneLabel) + apps.map { it.label }
        Dialogs.builder(this, pal.isLight).setTitle(title)
            .setItems(names.toTypedArray()) { _, w -> onPick(if (w == 0) "" else apps[w - 1].key); build() }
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
            android.widget.Toast.makeText(this, "Sin ubicación no puedo saber el tiempo de tu zona", android.widget.Toast.LENGTH_LONG).show()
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
                android.widget.Toast.makeText(a, "Teclado de puntos activado en todo el móvil", android.widget.Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) { }
        }
        when (state(a)) {
            0 -> {
                Config(a).keyboardPending = true
                android.widget.Toast.makeText(a, "Activa «Punto · teclado» y vuelve atrás", android.widget.Toast.LENGTH_LONG).show()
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
