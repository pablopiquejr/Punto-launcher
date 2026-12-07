package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Pantalla de retos, con estética de puntos.
 * - UNLOCK: pausa tras X minutos en una app → resolver 3 problemas para seguir.
 * - CONFIRM: confirmar un cambio en los ajustes del bloqueo (3 o 5 problemas). Devuelve RESULT_OK.
 * - LIMIT: límite diario superado. Sin problemas ni atajos: solo volver al inicio.
 * Los problemas se generan al momento; si fallas, aparece otro distinto.
 */
class ChallengeActivity : Activity() {

    companion object {
        const val MODE = "mode"; const val PKG = "pkg"; const val LAUNCH = "launch"
        const val COUNT = "count"; const val REASON = "reason"
        const val UNLOCK = 0; const val CONFIRM = 1; const val LIMIT = 2
        /** Bloqueo del móvil: problemas sencillos antes de la primera app tras encender la pantalla. */
        const val PHONE = 3
        /** Temporizador especial de una app agotado: hasta mañana. */
        const val APP_LIMIT = 4

        fun phone(ctx: Context, pkg: String, launchKey: String?) = start(ctx, Intent(ctx, ChallengeActivity::class.java)
            .putExtra(MODE, PHONE).putExtra(PKG, pkg).putExtra(LAUNCH, launchKey))

        fun appLimit(ctx: Context, pkg: String) = start(ctx, Intent(ctx, ChallengeActivity::class.java)
            .putExtra(MODE, APP_LIMIT).putExtra(PKG, pkg))

        fun unlock(ctx: Context, pkg: String, launchKey: String?) = start(ctx, Intent(ctx, ChallengeActivity::class.java)
            .putExtra(MODE, UNLOCK).putExtra(PKG, pkg).putExtra(LAUNCH, launchKey))

        fun limit(ctx: Context) = start(ctx, Intent(ctx, ChallengeActivity::class.java).putExtra(MODE, LIMIT))

        fun confirmIntent(ctx: Context, count: Int, reason: String) = Intent(ctx, ChallengeActivity::class.java)
            .putExtra(MODE, CONFIRM).putExtra(COUNT, count).putExtra(REASON, reason)

        private fun start(ctx: Context, i: Intent) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            try { ctx.startActivity(i) } catch (_: Exception) { }
        }

        /** Para las capturas: generador con semilla fija. */
        var randomForTests: kotlin.random.Random? = null
    }

    private lateinit var pal: Palette
    private lateinit var blocker: Blocker
    private var mode = UNLOCK
    private var total = 3
    private var solved = 0
    private var problem: Problem? = null
    private var cur = CharArray(64) { '.' }
    private var step = 0
    private var chessView: ChessView? = null
    /** Cambia con cada problema: las jugadas del rival pendientes de otro problema se descartan. */
    private var gen = 0
    private var answer = ""
    private var hintShown = false
    private val rnd get() = randomForTests ?: kotlin.random.Random.Default
    private val h = Handler(Looper.getMainLooper())

    private lateinit var content: LinearLayout
    private lateinit var progress: ProgressDots
    private lateinit var status: DotTextView

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()
    private fun dots(size: Float, color: Int) = DotTextView(this).apply { dot = dp(size); this.color = color; accent = pal.accent }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = Wallpapers.byId(Config(this).wallpaper).palette
        blocker = Blocker(this)
        SystemBars.apply(window, pal.isLight, pal.bg)
        load(intent)
    }

    // El reto se queda con el sonido: así un vídeo (también en mini reproductor) se para mientras resuelves.
    private var focus: android.media.AudioFocusRequest? = null

    override fun onResume() {
        super.onResume()
        if (mode == CONFIRM || Build.VERSION.SDK_INT < 26 || focus != null) return
        val am = getSystemService(android.media.AudioManager::class.java) ?: return
        val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME).build())
            .setOnAudioFocusChangeListener { }
            .build()
        try { am.requestAudioFocus(req); focus = req } catch (_: Exception) { }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 26) focus?.let { f ->
            try { getSystemService(android.media.AudioManager::class.java)?.abandonAudioFocusRequest(f) } catch (_: Exception) { }
        }
        h.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent); load(intent)
    }

    private fun load(i: Intent) {
        mode = i.getIntExtra(MODE, UNLOCK)
        total = if (mode == CONFIRM) i.getIntExtra(COUNT, 3) else 3
        solved = 0
        build()
    }

    private fun appLabel(pkg: String?): String {
        if (pkg == null) return ""
        Apps.load(this).firstOrNull { it.component.packageName == pkg }?.let { return it.label }
        return try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
    }

    private fun build() {
        val root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(28f), px(36f), px(28f), px(28f)) }
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) { val s = ins.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom }
            else { @Suppress("DEPRECATION") run { top = ins.systemWindowInsetTop; bottom = ins.systemWindowInsetBottom } }
            col.setPadding(px(28f), px(36f) + top, px(28f), px(20f) + bottom); ins
        }

        val pkg = intent.getStringExtra(PKG)
        when (mode) {
            LIMIT, APP_LIMIT -> {
                val app = mode == APP_LIMIT
                col.addView(dots(2f, pal.accent).apply { text = if (app) "LIMITE DE ESTA APP" else "LIMITE DIARIO" })
                if (app) col.addView(dots(4.2f, pal.fg).apply { text = appLabel(pkg); fitWidth = true; setPadding(0, px(12f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                val mins = if (app) blocker.appLimits[pkg] ?: 0 else blocker.limitMin
                col.addView(dots(7f, pal.fg).apply { text = "$mins MIN"; fitWidth = true; setPadding(0, px(16f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                col.addView(dots(2.6f, pal.fg).apply { text = "HOY YA HAS LLEGADO"; setPadding(0, px(22f), 0, 0) })
                col.addView(dots(2.6f, pal.fg).apply { text = "VUELVE MAÑANA"; setPadding(0, px(10f), 0, 0) })
                col.addView(dots(1.8f, pal.dim).apply { text = "PUNTO, TELEFONO Y AJUSTES SIGUEN LIBRES"; fitWidth = true; setPadding(0, px(26f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                col.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
                col.addView(LimitArt(this, pal), LinearLayout.LayoutParams(-1, px(150f)))
                col.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
                col.addView(button("INICIO", pal.accent) { goHome() }, LinearLayout.LayoutParams(-1, px(64f)))
                return
            }
            PHONE -> {
                col.addView(dots(2f, pal.accent).apply { text = "MOVIL BLOQUEADO" })
                col.addView(dots(4.2f, pal.fg).apply { text = "RESUELVE $total"; fitWidth = true; setPadding(0, px(12f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                col.addView(dots(1.8f, pal.dim).apply {
                    val m = blocker.limitMin
                    text = "PASASTE TU LIMITE DE ${if (m % 60 == 0) "${m / 60} H" else "$m MIN"} DE HOY"
                    fitWidth = true; setPadding(0, px(10f), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
            }
            UNLOCK -> {
                col.addView(dots(2f, pal.accent).apply { text = "PAUSA · ${blocker.intervalMin} MIN" })
                col.addView(dots(4.2f, pal.fg).apply { text = appLabel(pkg); fitWidth = true; setPadding(0, px(12f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                col.addView(dots(1.8f, pal.dim).apply { text = "RESUELVE $total PARA SEGUIR"; setPadding(0, px(10f), 0, 0) })
            }
            else -> {
                col.addView(dots(2f, pal.accent).apply { text = "CONFIRMAR CAMBIO" })
                col.addView(dots(2.6f, pal.fg).apply { text = intent.getStringExtra(REASON) ?: ""; fitWidth = true; setPadding(0, px(12f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                col.addView(dots(1.8f, pal.dim).apply { text = "RESUELVE $total PROBLEMAS"; setPadding(0, px(10f), 0, 0) })
            }
        }
        progress = ProgressDots(this, pal, total).also { it.done = solved }
        col.addView(progress, LinearLayout.LayoutParams(-1, px(30f)).apply { topMargin = px(14f) })

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        status = dots(1.8f, pal.dim)
        col.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f); bottomMargin = px(10f) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(button("PISTA", pal.fg) { hint() }, LinearLayout.LayoutParams(0, px(56f), 1f).apply { rightMargin = px(8f) })
        bottom.addView(button(if (mode == CONFIRM) "CANCELAR" else "SALIR", pal.dim) { leave() },
            LinearLayout.LayoutParams(0, px(56f), 1f).apply { leftMargin = px(8f) })
        col.addView(bottom, LinearLayout.LayoutParams(-1, -2))

        newProblem()
    }

    private fun newProblem() {
        gen++
        answer = ""; hintShown = false
        val kind = blocker.problemKind
        val chess = kind == 2 || (kind == 0 && rnd.nextBoolean())
        val easy = mode == PHONE
        if (!chess) { problem = if (easy) Problems.mathEasy(rnd) else Problems.math(rnd); showProblem(); return }
        if (easy) { // mate en 1: se calcula al momento (es rápido) en otro hilo
            if (randomForTests != null) { problem = Problems.mateInOne(rnd); showProblem(); return }
            problem = null
            content.removeAllViews()
            val g = gen
            Thread {
                val p = Problems.mateInOne()
                runOnUiThread { if (g == gen && !isFinishing) { problem = p; showProblem() } }
            }.start()
            return
        }
        if (randomForTests != null) { problem = Problems.chess(rnd); showProblem(); return }
        // los tableros de mate en 2 se preparan de antemano; si no queda ninguno, se calcula uno ahora
        PuzzlePool.take(this)?.let { problem = it; showProblem(); PuzzlePool.refill(this); return }
        problem = null
        content.removeAllViews()
        content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(dots(2.6f, pal.dim).apply { text = "PREPARANDO EL TABLERO..."; align = 1 }, LinearLayout.LayoutParams(-1, -2))
        content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        val g = gen
        Thread {
            val p = Problems.chess(kotlin.random.Random.Default)
            runOnUiThread { if (g == gen && !isFinishing) { problem = p; showProblem() } }
            PuzzlePool.refill(this)
        }.start()
    }



    private fun showProblem() {
        content.removeAllViews()
        when (val p = problem!!) {
            is Problem.Math -> {
                content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
                content.addView(dots(1.8f, pal.dim).apply { text = "CALCULA" })
                content.addView(dots(5.2f, pal.fg).apply { text = p.text; fitWidth = true; setPadding(0, px(12f), 0, 0) },
                    LinearLayout.LayoutParams(-1, -2))
                val ans = dots(5.2f, pal.accent).apply {
                    text = "= $answer"; cursorOn = true; setPadding(0, px(16f), 0, 0); accentChars = emptySet()
                }
                content.addView(ans, LinearLayout.LayoutParams(-1, -2))
                content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
                content.addView(Keypad(this, pal) { k ->
                    when (k) {
                        "⌫" -> answer = answer.dropLast(1)
                        "OK" -> { check(); return@Keypad }
                        else -> if (answer.length < 4) answer += k
                    }
                    ans.text = "= $answer"
                }, LinearLayout.LayoutParams(-1, px(260f)))
            }
            is Problem.Chess -> {
                cur = p.board.copyOf(); step = 0
                content.addView(dots(1.8f, pal.dim).apply {
                    text = "MATE EN ${p.moves} · MUEVEN BLANCAS"; fitWidth = true
                    setPadding(0, px(18f), 0, px(12f))
                }, LinearLayout.LayoutParams(-1, -2))
                val board = ChessView(this, pal, cur) { m -> checkChess(m) }
                chessView = board
                content.addView(board, LinearLayout.LayoutParams(-1, -2))
                content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
            }
        }
    }

    private fun check() {
        val p = problem as? Problem.Math ?: return
        if (answer.isEmpty()) return
        if (answer.toIntOrNull() == p.answer) correct() else wrong("NO ERA ${p.answer} · OTRO")
    }

    /**
     * Se juega cualquier jugada legal y se comprueba en tiempo real:
     * - si da mate, resuelto (aunque no sea la jugada que calculó Punto)
     * - si no da mate y aún quedan jugadas, el rival responde con su mejor defensa y se mira
     *   si todavía hay mate posible; si ya no lo hay, otro problema.
     */
    private fun checkChess(m: ChessEngine.Move) {
        val p = problem as? Problem.Chess ?: return
        val view = chessView ?: return
        val g = gen
        if (ChessEngine.givesMate(cur, m)) {
            cur = ChessEngine.apply(cur, m); view.setBoard(cur, m); view.locked = true; view.hint = -1
            status.color = pal.fg; status.text = "JAQUE MATE"
            h.postDelayed({ if (g == gen) correct() }, 700)
            return
        }
        val left = p.moves - step // jugadas de blancas que quedan, contando esta
        cur = ChessEngine.apply(cur, m)
        view.setBoard(cur, m); view.locked = true; view.hint = -1
        hintShown = false
        if (left <= 1) {
            status.color = pal.accent; status.text = "NO ES MATE"
            h.postDelayed({ if (g == gen) wrong("NO ES MATE · OTRO") }, 900)
            return
        }
        status.color = pal.fg; status.text = "RESPONDE EL RIVAL..."
        h.postDelayed({
            if (g != gen) return@postDelayed
            val r = ChessEngine.bestReply(cur, rnd)
            if (r == null) { wrong("AHOGADO · OTRO"); return@postDelayed } // sin jugadas y sin jaque: tablas
            cur = ChessEngine.apply(cur, r)
            step++
            view.setBoard(cur, r)
            // ¿sigue habiendo mate en las jugadas que quedan? (con una jugada más: mate directo)
            if (ChessEngine.mates(cur, 1).isEmpty()) {
                status.color = pal.accent; status.text = "YA NO HAY MATE"
                h.postDelayed({ if (g == gen) wrong("SE ESCAPO · OTRO") }, 1300)
            } else {
                view.locked = false
                status.color = pal.fg; status.text = "AHORA · DA MATE"
            }
        }, 700)
    }

    private fun correct() {
        solved++
        progress.done = solved
        if (solved >= total) { finishOk(); return }
        flash("BIEN · $solved DE $total", pal.fg)
        newProblem()
    }

    private fun wrong(msg: String) {
        flash(msg, pal.accent)
        newProblem()
    }

    private fun flash(msg: String, color: Int) {
        status.text = msg; status.color = color
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ if (!hintShown) { status.text = ""; status.color = pal.dim } }, 1800)
    }

    private fun hint() {
        val p = problem ?: return
        if (chessView?.locked == true && p is Problem.Chess) return
        hintShown = true
        status.color = pal.dim
        if (p is Problem.Chess) {
            val from = if (step == 0) p.solution.from else ChessEngine.mates(cur, 1).firstOrNull()?.from ?: -1
            chessView?.hint = from
            status.text = if (step == 0) "PISTA · MUEVE ESTA PIEZA" else "PISTA · DA MATE CON ESTA"
        } else status.text = "PISTA · " + p.hint
    }

    private fun finishOk() {
        when (mode) {
            UNLOCK, PHONE -> {
                val pkg = intent.getStringExtra(PKG)
                if (mode == PHONE) blocker.needPhone = false
                else if (pkg != null) blocker.unlock(pkg)
                val key = intent.getStringExtra(LAUNCH)
                finish()
                overridePendingTransitionCompat()
                if (key != null) Apps.launch(this, key)
            }
            else -> { setResult(RESULT_OK); finish() }
        }
    }

    @Suppress("DEPRECATION")
    private fun overridePendingTransitionCompat() = overridePendingTransition(0, 0)

    private fun leave() {
        if (mode == CONFIRM) { setResult(RESULT_CANCELED); finish() } else goHome()
    }

    private fun goHome() {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { leave() }

    private fun button(label: String, color: Int, onClick: () -> Unit) = FrameLayout(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14f); setColor(mix(pal.bg, pal.fg, if (pal.isLight) 0.07f else 0.10f))
        }
        addView(dots(2.6f, color).apply { text = label; align = 1 },
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        setOnClickListener { onClick() }
    }
}

fun mix(a: Int, b: Int, t: Float) = Color.rgb(
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
)

/** Dibuja texto de la matriz 5×7 centrado en (cx, cy). */
fun drawDotText(c: Canvas, paint: Paint, text: String, cx: Float, cy: Float, dot: Float, color: Int) {
    val t = DotFont.normalize(text)
    val w = t.length * (DotFont.W + 1) * dot - dot
    var x = cx - w / 2f
    val top = cy - DotFont.H * dot / 2f
    paint.color = color
    for (ch in t) {
        val g = DotFont.glyph(ch)
        for (r in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[r * DotFont.W + col])
            c.drawCircle(x + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
        x += (DotFont.W + 1) * dot
    }
}

/** Fila de puntos: resueltos en rojo, pendientes como anillo tenue. */
class ProgressDots(ctx: Context, private val pal: Palette, private val total: Int) : View(ctx) {
    var done = 0
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val r = 6f * d
        for (i in 0 until total) {
            val x = r + 1.5f * d + i * 22f * d
            val y = height / 2f
            if (i < done) { paint.style = Paint.Style.FILL; paint.color = pal.accent }
            else { paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f * d; paint.color = if (i == done) pal.fg else pal.dim }
            c.drawCircle(x, y, r, paint)
        }
    }
}

/** Teclado numérico de puntos: 1-9, ⌫, 0, OK. */
class Keypad(ctx: Context, private val pal: Palette, private val onKey: (String) -> Unit) : View(ctx) {
    private val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    private var pressed = -1
    private val keyBg = mix(pal.bg, pal.fg, if (pal.isLight) 0.07f else 0.11f)
    private val keyBg2 = mix(pal.bg, pal.fg, if (pal.isLight) 0.15f else 0.05f)

    private fun rect(i: Int): RectF {
        val gap = 8f * d
        val w = (width - 2 * gap) / 3f; val hh = (height - 3 * gap) / 4f
        val c = i % 3; val r = i / 3
        return RectF(c * (w + gap), r * (hh + gap), c * (w + gap) + w, r * (hh + gap) + hh)
    }

    override fun onDraw(c: Canvas) {
        for (i in keys.indices) {
            val r = rect(i)
            paint.color = when { i == pressed -> pal.fg; i == 11 -> pal.accent; i == 9 -> keyBg2; else -> keyBg }
            c.drawRoundRect(r, 12f * d, 12f * d, paint)
            val col = when { i == pressed -> pal.bg; i == 11 -> Color.WHITE; else -> pal.fg }
            drawDotText(c, paint, keys[i], r.centerX(), r.centerY(), if (keys[i].length > 1) 2.8f * d else 3.4f * d, col)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = keys.indices.firstOrNull { rect(it).contains(e.x, e.y) } ?: -1
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val k = pressed; pressed = -1; invalidate()
                if (k >= 0) { performClick(); onKey(keys[k]) }
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

/**
 * Tablero de ajedrez hecho solo de puntos y en escala de grises: cada casilla es una matriz de 11×11
 * puntos (gris claro o gris oscuro) y las piezas son siluetas 9×9 dentro de esa matriz,
 * blancas o negras: se distinguen solo por el tono. Toca pieza y luego destino.
 */
class ChessView(ctx: Context, private val pal: Palette, private var board: CharArray,
                private val onMove: (ChessEngine.Move) -> Unit) : View(ctx) {
    var hint = -1
        set(v) { field = v; invalidate() }
    /** Mientras "piensa" el rival no se puede tocar. */
    var locked = false
    private var last: ChessEngine.Move? = null
    private var sel = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    private var legal = ChessEngine.legal(board, true)

    // Escala de grises fija (igual con cualquier fondo)
    // puntos de cada casilla y la base gris sobre la que van (así las piezas negras no se pierden)
    private val lightSq = Color.rgb(168, 168, 168)
    private val darkSq = Color.rgb(118, 118, 118)
    private val lightBase = Color.rgb(112, 112, 112)
    private val darkBase = Color.rgb(74, 74, 74)
    private val lightLast = Color.rgb(196, 196, 196)
    private val darkLast = Color.rgb(146, 146, 146)
    private val whitePiece = Color.rgb(255, 255, 255)
    private val blackPiece = Color.rgb(8, 8, 8)

    fun setBoard(b: CharArray, lastMove: ChessEngine.Move?) {
        board = b; last = lastMove; sel = -1
        legal = ChessEngine.legal(board, true)
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val size = MeasureSpec.getSize(w)
        setMeasuredDimension(size, size)
    }

    private val sq get() = width / 8f
    // fila 7 arriba (lado del rival)
    private fun x(s: Int) = (s % 8) * sq
    private fun y(s: Int) = (7 - s / 8) * sq

    override fun onDraw(c: Canvas) {
        val pitch = sq / 11f
        val targets = if (sel >= 0) legal.filter { it.from == sel }.map { it.to }.toSet() else emptySet()
        val lastSq = last?.let { setOf(it.from, it.to) } ?: emptySet()
        for (s in 0 until 64) {
            val dark = (s / 8 + s % 8) % 2 == 0
            val bgCol = when {
                s in lastSq -> if (dark) darkLast else lightLast
                else -> if (dark) darkSq else lightSq
            }
            val p = board[s]
            val g = if (p == '.') null else PIECES[p.uppercaseChar()]
            val pieceCol = if (p.isUpperCase()) whitePiece else blackPiece
            val isTarget = s in targets
            paint.color = if (dark) darkBase else lightBase
            c.drawRect(x(s), y(s), x(s) + sq, y(s) + sq, paint)
            for (r in 0 until 11) for (cc in 0 until 11) {
                val inGlyph = g != null && r in 1..9 && cc in 1..9 && g[r - 1][cc - 1] == '#'
                val cx = x(s) + cc * pitch + pitch / 2; val cy = y(s) + r * pitch + pitch / 2
                when {
                    inGlyph -> { paint.color = pieceCol; c.drawCircle(cx, cy, pitch * 0.5f, paint) }
                    // destino vacío posible: 3×3 puntos blancos en el centro
                    isTarget && g == null && r in 4..6 && cc in 4..6 -> { paint.color = whitePiece; c.drawCircle(cx, cy, pitch * 0.40f, paint) }
                    // captura posible: marco de puntos blancos
                    isTarget && g != null && (r == 0 || r == 10 || cc == 0 || cc == 10) -> { paint.color = whitePiece; c.drawCircle(cx, cy, pitch * 0.34f, paint) }
                    else -> { paint.color = bgCol; c.drawCircle(cx, cy, pitch * 0.28f, paint) }
                }
            }
        }
        // selección (blanco) y pista (rojo, el único color del tablero)
        for ((s, col) in listOf(hint to pal.accent, sel to whitePiece)) if (s >= 0) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f * d; paint.color = col
            c.drawRoundRect(RectF(x(s) + 1.5f * d, y(s) + 1.5f * d, x(s) + sq - 1.5f * d, y(s) + sq - 1.5f * d), 5 * d, 5 * d, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP || locked) return true
        val f = (e.x / sq).toInt().coerceIn(0, 7); val r = 7 - (e.y / sq).toInt().coerceIn(0, 7)
        val s = r * 8 + f
        when {
            board[s].isUpperCase() -> sel = if (sel == s) -1 else s
            sel >= 0 && legal.any { it.from == sel && it.to == s } -> { val m = ChessEngine.Move(sel, s); sel = -1; onMove(m) }
            else -> sel = -1
        }
        invalidate(); performClick()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object {
        /** Siluetas 9×9: cruz (rey), corona de 3 puntas (dama), almenas (torre), mitra con corte (alfil),
         *  cabeza de caballo mirando a la izquierda y peón pequeño de cabeza redonda. */
        val PIECES = mapOf(
            'K' to listOf("....#....", "..#####..", "....#....", ".#######.", ".#######.", "..#####..", "...###...", "..#####..", ".#######."),
            'Q' to listOf("#...#...#", "##.###.##", ".#######.", "..#####..", "...###...", "...###...", "..#####..", ".#######.", ".#######."),
            'R' to listOf(".#.#.#.#.", ".#######.", "..#####..", "..#####..", "..#####..", "..#####..", "..#####..", ".#######.", ".#######."),
            'B' to listOf("....#....", "...###...", "..##.##..", "..#.###..", "..#####..", "...###...", "....#....", "..#####..", ".#######."),
            'N' to listOf("...##....", "..####...", ".######..", "##.#####.", "....####.", "...#####.", "..#####..", ".#######.", ".#######."),
            'P' to listOf(".........", ".........", ".........", "...###...", "...###...", "....#....", "...###...", "..#####..", ".#######."),
        )
    }
}

/** Dibujo del aviso de límite: un reloj de arena de puntos, con la arena en rojo. */
class LimitArt(ctx: Context, private val pal: Palette) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rows = listOf(
        "###########", ".#.......#.", "..#.....#..", "...#...#...", "....#.#....", ".....#.....",
        "....#.#....", "...#.o.#...", "..#.ooo.#..", ".#.ooooo.#.", "###########")
    override fun onDraw(c: Canvas) {
        val pitch = height / (rows.size + 1f)
        val ox = (width - rows[0].length * pitch) / 2f
        for ((r, row) in rows.withIndex()) for ((i, ch) in row.withIndex()) {
            if (ch == '.') continue
            paint.color = if (ch == 'o') pal.accent else pal.fg
            c.drawCircle(ox + i * pitch + pitch / 2, pitch / 2 + r * pitch, pitch * 0.36f, paint)
        }
    }
}
