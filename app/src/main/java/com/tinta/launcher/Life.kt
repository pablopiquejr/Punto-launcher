package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.abs
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.random.Random

/**
 * Fondo especial: el juego de la vida de Conway, simulado en tiempo real sobre los puntos del fondo.
 * Cada fondo es "vida-<n>": el dibujo inicial que hizo el usuario, guardado en filesDir/vida_<n>.bin.
 * Reglas: una casilla viva con 2 o 3 vecinas sigue viva; una muerta con 3 vecinas nace. Los bordes se
 * tocan (lo que sale por un lado entra por el otro). Si todo muere o se queda quieto, vuelve a empezar.
 */
object Life {
    /** Segundos por generación. */
    const val STEP = 0.35f

    class Seed(val w: Int, val h: Int, val cells: BooleanArray)

    private fun file(dir: File?, n: String) = dir?.let { File(it, "vida_$n.bin") }

    fun load(dir: File?, n: String): Seed? {
        val f = file(dir, n) ?: return null
        if (!f.exists()) return null
        return try {
            DataInputStream(f.inputStream().buffered()).use { s ->
                val w = s.readInt(); val h = s.readInt()
                val b = ByteArray(w * h); s.readFully(b)
                Seed(w, h, BooleanArray(w * h) { b[it].toInt() != 0 })
            }
        } catch (_: Exception) { null }
    }

    fun save(ctx: Context, seed: Seed): String {
        val n = System.currentTimeMillis().toString()
        DataOutputStream(File(ctx.filesDir, "vida_$n.bin").outputStream().buffered()).use { o ->
            o.writeInt(seed.w); o.writeInt(seed.h)
            o.write(ByteArray(seed.cells.size) { if (seed.cells[it]) 1 else 0 })
        }
        // se guardan solo el último dibujo y el que esté en uso
        val inUse = Config(ctx).wallpaper.substringAfter('/').removePrefix("vida-")
        ctx.filesDir.listFiles { f -> f.name.startsWith("vida_") }?.forEach {
            val k = it.name.removePrefix("vida_").removeSuffix(".bin")
            if (k != n && k != inUse) it.delete()
        }
        return n
    }

    fun pattern(id: String): Pattern? {
        val seed = load(Generator.dir, id.removePrefix("vida-")) ?: return null
        val sim = Sim(seed)
        var cols = seed.w; var rows = seed.h
        return Pattern(id, "JUEGO DE LA VIDA") { _, _, _, c, r, _ ->
            // si la rejilla que se pinta no es la del dibujo (miniaturas), se escala
            val x = if (cols == seed.w) c else c * seed.w / cols
            val y = if (rows == seed.h) r else r * seed.h / rows
            sim.level(x, y)
        }.apply {
            prepare = { cs, rs, t -> cols = cs; rows = rs; sim.advanceTo(t) }
        }
    }

    /** Simulación: avanza las generaciones que tocan según el tiempo del fondo. */
    class Sim(private val seed: Seed) {
        val w = seed.w; val h = seed.h
        var cur = seed.cells.copyOf(); private set
        private var nxt = BooleanArray(w * h)
        /** Rastro de las que acaban de morir (se apagan poco a poco). */
        private val fade = ByteArray(w * h)
        private var done = 0L
        private var lastT = -1f
        private var h1 = 0L; private var h2 = 0L; private var still = 0

        fun reset() { cur = seed.cells.copyOf(); fade.fill(0); still = 0; h1 = 0; h2 = 0 }

        fun advanceTo(t: Float) {
            if (t < lastT - 0.5f) { reset(); done = (t / STEP).toLong() }
            lastT = t
            val target = (t / STEP).toLong()
            if (target - done > 40) done = target - 40 // tras una pausa larga no se recupera todo de golpe
            while (done < target) { step(); done++ }
        }

        fun step() {
            var alive = 0
            var hash = 1469598103934665603L
            for (y in 0 until h) {
                val ym = (y - 1 + h) % h * w; val y0 = y * w; val yp = (y + 1) % h * w
                for (x in 0 until w) {
                    val xm = (x - 1 + w) % w; val xp = (x + 1) % w
                    var n = 0
                    if (cur[ym + xm]) n++; if (cur[ym + x]) n++; if (cur[ym + xp]) n++
                    if (cur[y0 + xm]) n++; if (cur[y0 + xp]) n++
                    if (cur[yp + xm]) n++; if (cur[yp + x]) n++; if (cur[yp + xp]) n++
                    val i = y0 + x
                    val was = cur[i]
                    val now = n == 3 || (was && n == 2)
                    nxt[i] = now
                    if (now) { alive++; hash = (hash xor i.toLong()) * 1099511628211L }
                    if (was && !now) fade[i] = 3 else if (fade[i] > 0) fade[i]--
                }
            }
            val t = cur; cur = nxt; nxt = t
            // todo muerto o quieto (o parpadeando en ciclo de 2): se vuelve a empezar tras un momento
            still = if (alive == 0 || hash == h1 || hash == h2) still + 1 else 0
            h2 = h1; h1 = hash
            if (still > 14) reset()
        }

        fun alive(x: Int, y: Int) = x in 0 until w && y in 0 until h && cur[y * w + x]

        fun level(x: Int, y: Int): Float {
            if (x !in 0 until w || y !in 0 until h) return 0f
            val i = y * w + x
            return if (cur[i]) 1f else fade[i] * 0.09f
        }
    }

    /** Qué hace cada figura de [figures], en el mismo orden. */
    val figureInfo = listOf(
        "nave pequeña que avanza en diagonal",
        "nave que cruza en horizontal",
        "oscilador grande (late cada 3 pasos)",
        "crece mucho durante un buen rato",
        "caótica: tarda en calmarse",
        "oscilador alargado (15 pasos)",
    )

    /** Figuras clásicas para poner de un toque: (nombre, celdas x,y). */
    val figures: List<Pair<String, List<Pair<Int, Int>>>> by lazy {
        val pulsar = ArrayList<Pair<Int, Int>>()
        for (a in listOf(0, 5, 7, 12)) for (b in listOf(2, 3, 4, 8, 9, 10)) { pulsar += b to a; pulsar += a to b }
        listOf(
            "PLANEADOR" to listOf(1 to 0, 2 to 1, 0 to 2, 1 to 2, 2 to 2),
            "NAVE" to listOf(1 to 0, 4 to 0, 0 to 1, 0 to 2, 4 to 2, 0 to 3, 1 to 3, 2 to 3, 3 to 3),
            "PULSAR" to pulsar,
            "BELLOTA" to listOf(1 to 0, 3 to 1, 0 to 2, 1 to 2, 4 to 2, 5 to 2, 6 to 2),
            "R PENTOMINO" to listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1, 1 to 2),
            "PENTADECATLON" to listOf(0 to 1, 1 to 1, 2 to 0, 2 to 2, 3 to 1, 4 to 1, 5 to 1, 6 to 1, 7 to 0, 7 to 2, 8 to 1, 9 to 1),
        )
    }
}

/**
 * Editor del juego de la vida: las mismas casillas que el fondo de inicio. Tocar o arrastrar enciende
 * (o apaga, si empiezas sobre una viva); PROBAR lo simula aquí mismo y USAR lo pone de fondo.
 */
class LifeActivity : Activity() {
    private val cfg by lazy { Config(this) }
    private lateinit var pal: Palette
    private lateinit var board: Board
    private lateinit var playBtn: DotTextView
    private lateinit var figBtn: DotTextView
    private var figIdx = 0
    private val handler = Handler(Looper.getMainLooper())
    private var sim: Life.Sim? = null
    private val tick = object : Runnable {
        override fun run() {
            val s = sim ?: return
            s.step(); board.invalidate()
            handler.postDelayed(this, (Life.STEP * 1000).toLong())
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = Wallpapers.byId(cfg.wallpaper).palette
        SystemBars.apply(window, pal.isLight, pal.bg)
        val root = FrameLayout(this)
        board = Board(this)
        root.addView(board, FrameLayout.LayoutParams(-1, -1))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor((pal.bg and 0x00FFFFFF) or (0xE6 shl 24))
        }
        fun btn(t: String, accent: Boolean = false, onClick: () -> Unit) = DotTextView(this).apply {
            dot = dp(2.4f); color = if (accent) pal.accent else pal.fg; accent(this); text = t; align = 0
            setPadding(0, px(12f), px(20f), px(12f)); setOnClickListener { onClick() }
        }
        bar.addView(DotParagraph(this).apply {
            dot = dp(1.5f); color = pal.dim; setPadding(0, px(12f), 0, px(4f))
            text = "TOCA O ARRASTRA PARA DAR VIDA A LAS CASILLAS. CADA PUNTO VIVO CON 2 O 3 VECINOS SIGUE VIVO; UNO MUERTO CON 3 NACE. " +
                "CON + ARRASTRA LA FIGURA A SU SITIO Y SUELTA."
        })
        val row1 = LinearLayout(this)
        playBtn = btn("PROBAR") { togglePlay() }
        row1.addView(btn("<", true) { finish() })
        row1.addView(playBtn)
        row1.addView(btn("AZAR") { stop(); board.cancelPlacing(); board.randomize(); board.invalidate() })
        row1.addView(btn("BORRAR") { stop(); board.cancelPlacing(); board.cells.fill(false); board.invalidate() })
        val row2 = LinearLayout(this)
        // un botón añade la figura elegida y el otro abre la lista para cambiarla
        figBtn = btn("+ " + Life.figures[figIdx].first) {
            stop()
            // primer toque: aparece la figura en un hueco libre y se puede arrastrar; segundo: se queda ahí
            if (board.placing == null) { if (board.startPlacing(Life.figures[figIdx].second)) figBtn.text = "PONER AQUÍ" }
            else board.commit()
        }
        row2.addView(figBtn)
        row2.addView(btn("CAMBIAR", true) { pickFigure() })
        bar.addView(row1); bar.addView(row2)
        bar.addView(btn("USAR DE FONDO >", true) { use() })
        root.addView(bar, FrameLayout.LayoutParams(-1, -2).apply { gravity = android.view.Gravity.BOTTOM })
        root.setOnApplyWindowInsetsListener { _, insets ->
            val b = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            bar.setPadding(px(24f), 0, px(24f), b + px(8f))
            insets
        }
        setContentView(root)
    }

    private fun accent(v: DotTextView) { v.accent = pal.accent }

    /** Lista de figuras: la elegida se queda en el botón "+" para añadirla las veces que quieras. */
    private fun pickFigure() {
        val names = Life.figures.mapIndexed { i, f -> (if (i == figIdx) "● " else "   ") + f.first + " — " + Life.figureInfo[i] }
        Dialogs.builder(this, pal.isLight).setTitle("Figura para añadir")
            .setItems(names.toTypedArray()) { _, w ->
                figIdx = w
                if (board.placing != null) board.startPlacing(Life.figures[w].second) // cambia la que estás colocando
                else figBtn.text = "+ " + Life.figures[w].first
            }.show()
    }

    private fun togglePlay() { board.cancelPlacing(); if (sim != null) stop() else play() }

    /** Fin de colocar una figura: el botón vuelve a "+ FIGURA". */
    private fun placed() { figBtn.text = "+ " + Life.figures[figIdx].first }

    private fun play() {
        if (board.cells.none { it }) { Toast.makeText(this, I18n.tr("Enciende alguna casilla primero"), Toast.LENGTH_SHORT).show(); return }
        sim = Life.Sim(Life.Seed(board.cols, board.rows, board.cells.copyOf()))
        playBtn.text = "PARAR"
        handler.postDelayed(tick, (Life.STEP * 1000).toLong())
        board.invalidate()
    }

    private fun stop() {
        if (sim == null) return
        sim = null; handler.removeCallbacks(tick); playBtn.text = "PROBAR"; board.invalidate()
    }

    override fun onPause() { super.onPause(); stop() }

    private fun use() {
        stop(); board.commit()
        if (board.cells.none { it }) { Toast.makeText(this, I18n.tr("Enciende alguna casilla primero"), Toast.LENGTH_SHORT).show(); return }
        val n = Life.save(this, Life.Seed(board.cols, board.rows, board.cells.copyOf()))
        cfg.wallpaper = "${cfg.wallpaper.substringBefore('/')}/vida-$n"
        cfg.animate = true // la gracia es verlo moverse
        if (cfg.syncSystem) SystemWallpaper.apply(this)
        Toast.makeText(this, I18n.tr("Juego de la vida puesto de fondo"), Toast.LENGTH_SHORT).show()
        finish()
    }

    /** Rejilla editable con la misma geometría que el fondo de inicio. */
    inner class Board(ctx: Context) : View(ctx) {
        private val pitch = dp(MainActivity.GRID_DP)
        var cols = 0; var rows = 0
        var cells = BooleanArray(0)
        private var offX = 0f; private var offY = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var paintMode = true
        private var last = -1

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val nc = (w / pitch).toInt() + 1; val nr = (h / pitch).toInt() + 1
            offX = (w - (nc - 1) * pitch) / 2f; offY = (h - (nr - 1) * pitch) / 2f
            if (nc == cols && nr == rows) return
            val old = cells; val oc = cols; val or = rows
            cols = nc; rows = nr; cells = BooleanArray(nc * nr)
            if (oc > 0) { for (y in 0 until minOf(or, nr)) for (x in 0 until minOf(oc, nc)) cells[y * nc + x] = old[y * oc + x] }
            else loadCurrent()
        }

        /** Si el fondo actual ya es un juego de la vida, se parte de su dibujo. */
        private fun loadCurrent() {
            val pid = cfg.wallpaper.substringAfter('/', "")
            if (!pid.startsWith("vida-")) return
            val s = Life.load(filesDir, pid.removePrefix("vida-")) ?: return
            for (y in 0 until rows) for (x in 0 until cols) {
                val sx = if (s.w == cols) x else x * s.w / cols; val sy = if (s.h == rows) y else y * s.h / rows
                if (sx < s.w && sy < s.h) cells[y * cols + x] = s.cells[sy * s.w + sx]
            }
        }

        fun randomize() {
            val r = Random(System.nanoTime())
            for (i in cells.indices) cells[i] = r.nextFloat() < 0.22f
        }

        // ---- colocar figuras: vista previa que sigue al dedo y nunca se monta sobre otra
        var placing: List<Pair<Int, Int>>? = null; private set
        private var px0 = 0; private var py0 = 0
        private var placeOk = true

        private fun size(fig: List<Pair<Int, Int>>) = (fig.maxOf { it.first } + 1) to (fig.maxOf { it.second } + 1)

        /** ¿Cabe [fig] con su esquina en (x0, y0) sin tocar ninguna casilla viva (ni siquiera de lado)? */
        fun free(fig: List<Pair<Int, Int>>, x0: Int, y0: Int): Boolean {
            val (fw, fh) = size(fig)
            if (x0 < 0 || y0 < 0 || x0 + fw > cols || y0 + fh > rows) return false
            // un margen de una casilla para que no se toquen y se estropeen al arrancar
            for (y in y0 - 1..y0 + fh) for (x in x0 - 1..x0 + fw) {
                if (x !in 0 until cols || y !in 0 until rows) continue
                if (cells[y * cols + x]) return false
            }
            return true
        }

        /** El hueco libre más cercano a (x0, y0), o null si no queda sitio. */
        fun nearestFree(fig: List<Pair<Int, Int>>, x0: Int, y0: Int): Pair<Int, Int>? {
            if (free(fig, x0, y0)) return x0 to y0
            for (d in 1..maxOf(cols, rows)) {
                var best: Pair<Int, Int>? = null; var bd = Int.MAX_VALUE
                for (y in y0 - d..y0 + d) for (x in x0 - d..x0 + d) {
                    if (maxOf(abs(x - x0), abs(y - y0)) != d || !free(fig, x, y)) continue
                    val dd = (x - x0) * (x - x0) + (y - y0) * (y - y0)
                    if (dd < bd) { bd = dd; best = x to y }
                }
                if (best != null) return best
            }
            return null
        }

        /** Empieza a colocar [fig]: aparece en un hueco libre (por encima de los botones). */
        fun startPlacing(fig: List<Pair<Int, Int>>): Boolean {
            val (fw, fh) = size(fig)
            val r = Random(System.nanoTime())
            val maxY = maxOf(1, (rows * 0.62f).toInt() - fh)
            val spot = nearestFree(fig, r.nextInt(0, maxOf(1, cols - fw)), r.nextInt(0, maxY))
            if (spot == null) { Toast.makeText(context, I18n.tr("No queda sitio libre para la figura"), Toast.LENGTH_SHORT).show(); return false }
            placing = fig; px0 = spot.first; py0 = spot.second; placeOk = true
            invalidate(); return true
        }

        /** Deja la figura donde está la vista previa (o en el hueco libre más cercano). */
        fun commit() {
            val fig = placing ?: return
            val spot = nearestFree(fig, px0, py0)
            if (spot == null) Toast.makeText(context, I18n.tr("No queda sitio libre para la figura"), Toast.LENGTH_SHORT).show()
            else for ((x, y) in fig) cells[(spot.second + y) * cols + spot.first + x] = true
            placing = null; placed(); invalidate()
        }

        fun cancelPlacing() { if (placing != null) { placing = null; placed(); invalidate() } }

        /** Para pruebas y para AZAR: pone [fig] directamente en un hueco libre. */
        fun stamp(fig: List<Pair<Int, Int>>) { if (startPlacing(fig)) commit() }

        private fun moveGhost(x: Float, y: Float) {
            val fig = placing ?: return
            val (fw, fh) = size(fig)
            val c = Math.round((x - offX) / pitch); val r = Math.round((y - offY) / pitch)
            px0 = (c - fw / 2).coerceIn(0, maxOf(0, cols - fw)); py0 = (r - fh / 2).coerceIn(0, maxOf(0, rows - fh))
            placeOk = free(fig, px0, py0)
            invalidate()
        }

        private fun cellAt(x: Float, y: Float): Int {
            val c = Math.round((x - offX) / pitch); val r = Math.round((y - offY) / pitch)
            return if (c in 0 until cols && r in 0 until rows) r * cols + c else -1
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (sim != null) { if (e.action == MotionEvent.ACTION_DOWN) stop(); return true }
            if (placing != null) {
                // colocando: la figura sigue al dedo y se queda al soltar
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> moveGhost(e.x, e.y)
                    MotionEvent.ACTION_UP -> { moveGhost(e.x, e.y); commit() }
                    MotionEvent.ACTION_CANCEL -> invalidate()
                }
                return true
            }
            val i = cellAt(e.x, e.y)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (i >= 0) { paintMode = !cells[i]; cells[i] = paintMode; last = i; invalidate() } }
                MotionEvent.ACTION_MOVE -> {
                    // también las casillas intermedias, por si el dedo va rápido
                    for (k in 0 until e.historySize) cellAt(e.getHistoricalX(k), e.getHistoricalY(k)).let { if (it >= 0) cells[it] = paintMode }
                    if (i >= 0 && i != last) { cells[i] = paintMode; last = i }
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(pal.bg)
            val s = sim
            for (r in 0 until rows) for (x in 0 until cols) {
                val on = if (s != null) s.alive(x, r) else cells[r * cols + x]
                val cx = offX + x * pitch; val cy = offY + r * pitch
                if (on) { paint.color = pal.hot; paint.alpha = 255; c.drawCircle(cx, cy, pitch * 0.36f, paint) }
                else { paint.color = pal.dot; paint.alpha = 40; c.drawCircle(cx, cy, pitch * 0.18f, paint) }
            }
            // vista previa de la figura que estás colocando: en color si cabe, tenue si toca otra
            placing?.let { fig ->
                paint.color = if (placeOk) pal.accent else pal.dim; paint.alpha = if (placeOk) 255 else 160
                for ((x, y) in fig) c.drawCircle(offX + (px0 + x) * pitch, offY + (py0 + y) * pitch, pitch * 0.36f, paint)
            }
        }
    }
}
