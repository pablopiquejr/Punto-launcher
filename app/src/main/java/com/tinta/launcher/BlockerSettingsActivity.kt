package com.tinta.launcher

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Ajustes del bloqueo. Lo que hace más estricto el bloqueo es gratis;
 * lo que lo relaja cuesta problemas (3, o 5 para apagarlo o si hoy ya te pasaste del límite).
 */
class BlockerSettingsActivity : Activity() {
    private lateinit var pal: Palette
    private lateinit var b: Blocker
    private lateinit var box: LinearLayout
    private var pending: (() -> Unit)? = null
    private var apps: List<App> = emptyList()
    /** Submenú abierto: null = principal, "ESPECIALES" = temporizadores por app. */
    private var page: String? = null
    /** Cambios de los temporizadores por app aún sin guardar (se guardan todos juntos). */
    private var draft: MutableMap<String, Int>? = null

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()
    private fun dots(size: Float, color: Int) = DotTextView(this).apply { dot = dp(size); this.color = color; accent = pal.accent }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = Blocker(this)
    }

    override fun onResume() {
        super.onResume()
        Blocker.sync(this)
        PuzzlePool.refill(this)
        build()
    }

    private fun build() {
        pal = Wallpapers.byId(Config(this).wallpaper).palette
        if (apps.isEmpty()) apps = Apps.load(this)
        SystemBars.apply(window, pal.isLight, pal.bg)
        val scroll = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(28f), px(36f), px(28f), px(36f)) }
        scroll.addView(box)
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, ins ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) { val s = ins.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom }
            else { @Suppress("DEPRECATION") run { top = ins.systemWindowInsetTop; bottom = ins.systemWindowInsetBottom } }
            box.setPadding(px(28f), px(36f) + top, px(28f), px(36f) + bottom); ins
        }

        if (page == "ESPECIALES") { specials(); return }
        box.addView(dots(5f, pal.fg).apply { text = "< BIENESTAR"; accentChars = setOf(0); fitWidth = true; setOnClickListener { finish() } })
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(22f)))

        // uso de hoy, grande
        val over = b.limitReached
        box.addView(text("HOY", GREY, pal.dim, 0f), LinearLayout.LayoutParams(-1, -2))
        box.addView(dots(6f, if (over) pal.accent else pal.fg).apply {
            text = "${b.usedMin} / ${b.limitMin} MIN"; fitWidth = true; setPadding(0, px(10f), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(UsageBar(this, pal, b.usedMs, b.limitMin * 60_000L), LinearLayout.LayoutParams(-1, px(16f)).apply { topMargin = px(12f) })

        section("BLOQUEO")
        row("BLOQUEO DE APPS", if (b.enabled) "SI" else "NO", accent = !b.enabled) {
            if (!b.enabled) { b.enabled = true; Blocker.sync(this); build() }
            else require(5, "APAGAR EL BLOQUEO") { b.enabled = false; Blocker.sync(this) }
        }
        if (b.enabled && !Blocker.ready(this)) {
            para("FALTAN PERMISOS · MIRA ABAJO", pal.accent)
        }
        row("LIMITE DIARIO", "${b.limitMin} MIN") {
            val opts = listOf(15, 30, 45, 60, 90, 120, 180, 240)
            pick("Límite diario", opts.map { "$it min" }, opts.indexOf(b.limitMin)) { i ->
                val v = opts[i]
                when {
                    v <= b.limitMin -> b.limitMin = v
                    else -> {
                        val n = if (b.exceededToday) 5 else 3
                        require(n, "SUBIR EL LIMITE A $v MIN") { b.limitMin = v }
                    }
                }
            }
        }
        row("PAUSA CADA", "${b.intervalMin} MIN") {
            val opts = listOf(5, 10, 15, 20, 30, 45, 60)
            pick("Pausa con problemas cada…", opts.map { "$it min seguidos" }, opts.indexOf(b.intervalMin)) { i ->
                val v = opts[i]
                if (v <= b.intervalMin) b.intervalMin = v
                else require(3, "PAUSA CADA $v MIN") { b.intervalMin = v }
            }
        }
        row("PROBLEMAS", listOf("MIXTO", "MATEMATICAS", "AJEDREZ · MATE EN 2")[b.problemKind]) {
            pick("Tipo de problemas", listOf("Mixto", "Matemáticas", "Ajedrez (mate en 2)"), b.problemKind) { b.problemKind = it }
        }

        val specialN = b.appLimits.size
        row("BLOQUEOS ESPECIALES", if (specialN == 0) "NINGUNO · AÑADIR >" else "$specialN APPS >") {
            page = "ESPECIALES"; draft = null; build()
        }
        para("Tiempo propio para apps concretas: por ejemplo 5 min a Google y 1 hora a YouTube.")

        section("BLOQUEO DEL MOVIL")
        row("PROBLEMAS AL DESBLOQUEAR", if (b.phoneLock) "SI" else "NO", accent = b.phoneLock && !Blocker.ready(this)) {
            if (!b.phoneLock) { b.phoneLock = true; Blocker.sync(this); build() }
            else require(3, "QUITAR EL BLOQUEO DEL MOVIL") { b.phoneLock = false; Blocker.sync(this) }
        }
        val freeOpts = listOf(0, 30, 60, 90, 120, 180, 240, 300)
        row("USO LIBRE AL DIA", if (b.phoneFreeMin == 0) "NINGUNO · SIEMPRE BLOQUEA" else fmt(b.phoneFreeMin) +
                " · HOY ${fmt((b.phoneUsedMs / 60_000L).toInt())}", accent = b.phoneLock && b.phoneOverFree) {
            pick("Uso libre del móvil al día", freeOpts.map { if (it == 0) "Ninguno (bloquear siempre)" else fmt(it).lowercase() },
                freeOpts.indexOf(b.phoneFreeMin)) { i ->
                val v = freeOpts[i]
                // menos tiempo libre es gratis; más cuesta 3 problemas
                if (v <= b.phoneFreeMin || !b.phoneLock) b.phoneFreeMin = v
                else require(3, "USO LIBRE DEL MOVIL ${fmt(v)}") { b.phoneFreeMin = v }
            }
        }
        para("Durante el uso libre el móvil funciona normal. Cuando lo gastas, cada vez que apagas la pantalla la primera app que abras " +
            "pide 3 problemas sencillos: cuentas de dos cifras o mate en 1. Cuenta todo el tiempo con la pantalla encendida y se reinicia cada día. " +
            "Punto, el teléfono y los ajustes nunca se bloquean, para poder llamar en una emergencia.")

        section("APPS LIBRES")
        para("Cuentan todas las apps menos estas. Liberar una cuesta 3 problemas.")
        val ex = b.exempt
        for (pkg in ex.sortedBy { labelOf(it).lowercase() }) {
            row(labelOf(pkg).uppercase(), "BLOQUEAR >") { b.exempt = b.exempt - pkg; build() }
        }
        row("LIBERAR UNA APP", "+ ELEGIR", accent = true) {
            val candidates = apps.filter { it.component.packageName !in ex && !b.alwaysFree(it.component.packageName) }
                .distinctBy { it.component.packageName }
            Dialogs.builder(this, pal.isLight).setTitle("Liberar para siempre…")
                .setItems(candidates.map { it.label }.toTypedArray()) { _, w ->
                    val a = candidates[w]
                    require(3, "LIBERAR ${a.label.uppercase()}") {
                        b.exempt = b.exempt + a.component.packageName
                        b.unlock(a.component.packageName)
                    }
                }
                .setNegativeButton("Cancelar", null).show()
        }

        section("PERMISOS")
        val usage = Blocker.hasUsageAccess(this)
        row("ACCESO A USO", if (usage) "SI" else "NO · ACTIVAR", accent = !usage) {
            // directo a la ficha de Punto si el móvil lo admite; si no, a la lista
            try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) }
            catch (_: Exception) { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        val overlay = Blocker.hasOverlay(this)
        row("MOSTRAR ENCIMA DE APPS", if (overlay) "SI" else "NO · ACTIVAR", accent = !overlay) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        if (Build.VERSION.SDK_INT >= 33 && !(usage && overlay)) {
            // Android bloquea estos permisos en apps instaladas desde un APK hasta permitir los «ajustes restringidos»
            row("¿SALE GRIS O NO TE DEJA?", "SOLUCIONARLO >", accent = true) { restrictedHelp() }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val notif = Blocker.hasNotifications(this)
            row("AVISO EN NOTIFICACIONES", if (notif) "SI" else "NO · ACTIVAR", accent = false) {
                if (!notif) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
            }
        }

        box.addView(View(this), LinearLayout.LayoutParams(-1, px(28f)))
        for (t in listOf("PUNTO, TELEFONO Y AJUSTES NUNCA SE BLOQUEAN",
                "BAJAR EL LIMITE O LA PAUSA ES GRATIS",
                "SUBIRLOS CUESTA 3 · SI HOY TE PASASTE 5",
                "APAGAR EL BLOQUEO CUESTA 5"))
            box.addView(text(t, GREY, pal.dim, 8f), LinearLayout.LayoutParams(-1, -2))
    }

    // ---------- submenú: temporizadores especiales por app
    private fun specials() {
        val saved = b.appLimits
        val d = draft ?: saved.toMutableMap().also { draft = it }
        box.addView(dots(5f, pal.fg).apply {
            text = "< ESPECIALES"; accentChars = setOf(0); fitWidth = true
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(16f)))
        para("Minutos al día para apps concretas. Al acabarse, esa app se cierra hasta mañana. El límite general sigue contando aparte.")
        if (!b.enabled) para("Activa el bloqueo de apps para que estos temporizadores cuenten.", pal.accent)

        section("APPS")
        for ((pkg, min) in d.entries.sortedBy { labelOf(it.key).lowercase() }) {
            val used = (b.appUsedMs(pkg) / 60_000L).toInt()
            val changed = saved[pkg] != min
            row(labelOf(pkg).uppercase(), "${fmt(min)} · HOY $used MIN" + if (changed) " *" else "", accent = changed) {
                val opts = LIMITS
                pick(labelOf(pkg), opts.map { fmt(it).lowercase() + " al día" } + "Quitar el límite", opts.indexOf(min)) { i ->
                    if (i >= opts.size) d.remove(pkg) else d[pkg] = opts[i]
                }
            }
        }
        for (pkg in saved.keys - d.keys) row(labelOf(pkg).uppercase(), "SE QUITARA *", accent = true) { d[pkg] = saved[pkg]!!; build() }
        row("AÑADIR APP", "+ ELEGIR", accent = true) {
            val candidates = apps.filter { it.component.packageName !in d && !b.alwaysFree(it.component.packageName) }
                .distinctBy { it.component.packageName }
            Dialogs.builder(this, pal.isLight).setTitle("¿Qué app?")
                .setItems(candidates.map { it.label }.toTypedArray()) { _, w ->
                    val pkg = candidates[w].component.packageName
                    pick(candidates[w].label, LIMITS.map { fmt(it).lowercase() + " al día" }, -1) { i -> d[pkg] = LIMITS[i] }
                }
                .setNegativeButton("Cancelar", null).show()
        }

        val dirty = d != saved
        // aflojar (subir un límite o quitarlo) cuesta 3 problemas una sola vez para todos los cambios
        val relaxes = saved.any { (k, v) -> d[k] == null || d[k]!! > v }
        box.addView(View(this), LinearLayout.LayoutParams(-1, px(18f)))
        if (dirty) {
            row("GUARDAR CAMBIOS", if (relaxes) "3 PROBLEMAS PARA TODO >" else "GUARDAR >", accent = true) {
                val apply = { b.appLimits = HashMap(d); draft = null }
                if (relaxes) require(3, "CAMBIAR LOS LIMITES DE APPS") { apply() } else { apply(); build() }
            }
            row("DESCARTAR CAMBIOS", "DESHACER") { draft = null; build() }
        }
        para("Añadir apps o bajar su tiempo es gratis. Subirlo o quitarlo cuesta 3 problemas, una sola vez para todos los cambios al guardar.")
    }

    private fun para(t: String, color: Int = pal.dim) {
        box.addView(text(t, GREY, color, 8f).apply { setPadding(0, px(8f), 0, px(4f)) }, LinearLayout.LayoutParams(-1, -2))
    }

    // dos tamaños: blanco (valores) y gris (etiquetas y explicaciones); lo largo salta de línea
    private fun text(t: String, size: Float, color: Int, topPad: Float) = DotParagraph(this).apply {
        text = t; dot = dp(size); this.color = color; setPadding(0, px(topPad), 0, 0)
    }
    private companion object { const val WHITE = 3f; const val GREY = 1.8f }

    private fun fmt(min: Int) = if (min >= 60 && min % 60 == 0) "${min / 60} H" else if (min > 60) "${min / 60} H ${min % 60} MIN" else "$min MIN"

    private fun back() {
        if (page == null) { finish(); return }
        page = null; draft = null; build()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { back() }

    private fun labelOf(pkg: String) = apps.firstOrNull { it.component.packageName == pkg }?.label
        ?: try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }

    /** Pide [n] problemas y, si se resuelven, aplica el cambio. */
    private fun require(n: Int, reason: String, action: () -> Unit) {
        pending = action
        @Suppress("DEPRECATION")
        startActivityForResult(ChallengeActivity.confirmIntent(this, n, reason), 7)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7 && resultCode == RESULT_OK) pending?.invoke()
        pending = null
        Blocker.sync(this)
        build()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        build()
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) { }
        }
    }

    private fun restrictedHelp() {
        val opts = arrayOf(
            "1 · Reinstalar Punto desde Punto (recomendado)",
            "2 · Permitir ajustes restringidos (⋮ en la ficha de Punto)")
        Dialogs.builder(this, pal.isLight).setTitle("Android bloquea el permiso")
            .setMessage("Pasa porque Punto se instaló desde un archivo APK. Si Punto se reinstala a sí mismo " +
                "(misma versión, se conservan tus ajustes), Android lo trata como instalado desde una tienda y deja " +
                "activar los permisos. Tienes que permitir que Punto instale apps cuando te lo pida.")
            .setItems(opts) { _, w ->
                if (w == 0) {
                    if (!Updater.canInstall(this)) {
                        android.widget.Toast.makeText(this, "Permite a Punto instalar apps, vuelve y pulsa otra vez", android.widget.Toast.LENGTH_LONG).show()
                        Updater.openInstallPermission(this)
                    } else Updater.check(this, manual = true, force = true)
                } else {
                    android.widget.Toast.makeText(this, "Toca ⋮ arriba a la derecha › «Permitir ajustes restringidos». Luego vuelve y activa los permisos.",
                        android.widget.Toast.LENGTH_LONG).show()
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun section(t: String) {
        box.addView(dots(2f, pal.accent).apply { text = t; setPadding(0, px(26f), 0, px(6f)) })
    }

    private fun row(label: String, value: String, accent: Boolean = false, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(12f), 0, px(12f))
            setOnClickListener { onClick() }
        }
        r.addView(text(label, GREY, pal.dim, 0f), LinearLayout.LayoutParams(-1, -2))
        r.addView(text(value, WHITE, if (accent) pal.accent else pal.fg, 8f), LinearLayout.LayoutParams(-1, -2))
        box.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    private val LIMITS = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180)

    private fun pick(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        Dialogs.builder(this, pal.isLight).setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), selected) { d, w -> d.dismiss(); onPick(w); build() }
            .setNegativeButton("Cancelar", null).show()
    }
}

/** Barra de puntos del uso diario: encendidos en proporción al uso; en rojo al pasarse. */
class UsageBar(ctx: android.content.Context, private val pal: Palette, private val used: Long, private val limit: Long) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: android.graphics.Canvas) {
        val d = resources.displayMetrics.density
        val pitch = 8f * d
        val n = (width / pitch).toInt()
        val lit = if (limit <= 0) n else ((used.toDouble() / limit) * n).toInt().coerceIn(0, n)
        for (i in 0 until n) {
            paint.color = when { i >= lit -> pal.ghost; used >= limit -> pal.accent; else -> pal.fg }
            c.drawCircle(i * pitch + pitch / 2, height / 2f, 2.6f * d, paint)
        }
    }
}
