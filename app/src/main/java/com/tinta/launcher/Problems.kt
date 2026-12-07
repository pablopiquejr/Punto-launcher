package com.tinta.launcher

import kotlin.random.Random

/** Un problema que hay que resolver para desbloquear. Se generan al momento: nunca hay una lista fija. */
sealed class Problem {
    abstract val hint: String

    /** Operación con 2 operadores y 3 números, pensada para hacerse de cabeza. */
    data class Math(val text: String, val answer: Int, override val hint: String) : Problem()

    /** Mate en [moves] (1 o 2), juegan blancas. Primera jugada única; luego cualquier mate vale. */
    data class Chess(val board: CharArray, val solution: ChessEngine.Move, override val hint: String, val moves: Int = 2) : Problem()
}

object Problems {
    /** kind: 0 mixto, 1 solo matemáticas, 2 solo ajedrez */
    fun next(kind: Int, rnd: Random = Random.Default): Problem = when (kind) {
        1 -> math(rnd)
        2 -> chess(rnd)
        else -> if (rnd.nextBoolean()) math(rnd) else chess(rnd)
    }

    /** Siempre mate en 2: sigue buscando hasta encontrar uno (en un móvil, de décimas a pocos segundos). */
    fun chess(rnd: Random = Random.Default): Problem.Chess {
        while (true) {
            ChessEngine.mateInTwo(rnd, 60_000)?.let { return Problem.Chess(it.board, it.solution, "MUEVE ESTA PIEZA", moves = 2) }
        }
    }

    /** Mate en 1 (para el bloqueo del móvil: rápido de resolver). */
    fun mateInOne(rnd: Random = Random.Default): Problem.Chess =
        ChessEngine.mateInOne(rnd).let { Problem.Chess(it.board, it.solution, "MUEVE ESTA PIEZA", moves = 1) }

    /**
     * Una sola operación con números de dos cifras (para el bloqueo del móvil).
     * La pista ayuda a partir la cuenta pero nunca da el resultado.
     */
    fun mathEasy(rnd: Random = Random.Default): Problem.Math {
        val p = mathEasyRaw(rnd)
        // si por casualidad algún número de la pista coincide con el resultado, pista sin números
        val leaks = Regex("\\d+").findAll(p.hint).any { it.value.toInt() == p.answer }
        return if (!leaks) p else p.copy(hint = when {
            '+' in p.text -> "SUMA LAS DECENAS"
            '-' in p.text -> "RESTA LAS DECENAS"
            '×' in p.text -> "DECENAS Y UNIDADES"
            else -> "PRUEBA CON EL 10"
        })
    }

    private fun mathEasyRaw(rnd: Random): Problem.Math = when (rnd.nextInt(4)) {
        0 -> { val a = r(rnd, 12, 89); val b = r(rnd, 12, 89)
            Problem.Math("$a + $b", a + b, "${a / 10 * 10} + ${b / 10 * 10} Y ${a % 10} + ${b % 10}") }
        1 -> { val b = r(rnd, 11, 79); val a = b + r(rnd, 6, 98 - b).coerceAtLeast(6)
            Problem.Math("$a - $b", a - b, "QUITA ${b / 10 * 10} Y LUEGO ${b % 10}") }
        2 -> { val a = r(rnd, 12, 39); val b = r(rnd, 2, 6)
            Problem.Math("$a × $b", a * b,
                if (a % 10 == 0) "${a / 10} × $b Y AÑADE 0" else "${a / 10 * 10} × $b MAS ${a % 10} × $b") }
        else -> { val b = r(rnd, 2, 6); val q = r(rnd, 11, 19)
            Problem.Math("${b * q} ÷ $b", q, "PRUEBA CON $b × 10") }
    }

    // ---------- Matemáticas ----------
    private fun r(rnd: Random, a: Int, b: Int) = rnd.nextInt(a, b + 1)

    /**
     * Dos operadores, tres números. Los que se suman o restan son de 3 cifras;
     * los que se multiplican o dividen, pequeños, para que se pueda hacer de cabeza.
     */
    fun math(rnd: Random = Random.Default): Problem.Math {
        while (true) {
            val p = when (rnd.nextInt(10)) {
                0 -> { // abc + def - ghi
                    val a = r(rnd, 120, 790); val b = r(rnd, 105, 690); val c = r(rnd, 100, a + b - 20).coerceAtMost(999)
                    Problem.Math("$a + $b - $c", a + b - c, "PRIMERO $a + $b = ${a + b}")
                }
                1 -> { // abc - def + ghi
                    val b = r(rnd, 110, 580); val a = b + r(rnd, 30, 400); val c = r(rnd, 105, 870)
                    Problem.Math("$a - $b + $c", a - b + c, "PRIMERO $a - $b = ${a - b}")
                }
                2 -> { // abc + d × e
                    val a = r(rnd, 105, 880); val b = r(rnd, 3, 9); val c = r(rnd, 4, 12)
                    Problem.Math("$a + $b × $c", a + b * c, "PRIMERO $b × $c = ${b * c}")
                }
                3 -> { // abc - d × e
                    val b = r(rnd, 3, 9); val c = r(rnd, 4, 12); val a = b * c + r(rnd, 100, 820)
                    Problem.Math("$a - $b × $c", a - b * c, "PRIMERO $b × $c = ${b * c}")
                }
                4 -> { // ab × c + def
                    val a = r(rnd, 11, 25); val b = r(rnd, 3, 9); val c = r(rnd, 105, 760)
                    Problem.Math("$a × $b + $c", a * b + c, "PRIMERO $a × $b = ${a * b}")
                }
                5 -> { // abc - ab × c   (a × b < abc)
                    val x = r(rnd, 11, 25); val y = r(rnd, 3, 8); val a = x * y + r(rnd, 60, 700)
                    if (a > 999) continue
                    Problem.Math("$a - $x × $y", a - x * y, "PRIMERO $x × $y = ${x * y}")
                }
                6 -> { // (abc + def) × c   la suma da decenas redondas
                    val sum = r(rnd, 23, 45) * 10; val a = r(rnd, 100, sum - 100); val b = sum - a
                    if (b < 100) continue
                    val c = r(rnd, 2, 4)
                    Problem.Math("($a + $b) × $c", sum * c, "PRIMERO $a + $b = $sum")
                }
                7 -> { // (abc - def) × c
                    val b = r(rnd, 110, 870); val a = b + r(rnd, 12, 48); if (a > 999) continue
                    val c = r(rnd, 3, 9)
                    Problem.Math("($a - $b) × $c", (a - b) * c, "PRIMERO $a - $b = ${a - b}")
                }
                8 -> { // (abc + def) ÷ c
                    val c = r(rnd, 2, 6); val q = r(rnd, 40, 160); if (c * q < 220) continue
                    val a = r(rnd, 100, c * q - 100); val b = c * q - a
                    if (b < 100 || a > 999 || b > 999) continue
                    Problem.Math("($a + $b) ÷ $c", q, "PRIMERO $a + $b = ${a + b}")
                }
                else -> { // ab ÷ c + def
                    val b = r(rnd, 3, 9); val q = r(rnd, 4, 15); val c = r(rnd, 105, 880)
                    Problem.Math("${b * q} ÷ $b + $c", q + c, "PRIMERO ${b * q} ÷ $b = $q")
                }
            }
            if (p.answer in 1..2999) return p
        }
    }
}

/** Motor de ajedrez mínimo (sin enroque ni al paso), suficiente para generar y comprobar mates en 1. */
object ChessEngine {
    data class Move(val from: Int, val to: Int)
    class Puzzle(val board: CharArray, val solution: Move)

    // Casilla = fila * 8 + columna; fila 0 = primera fila (lado de las blancas)
    private fun white(c: Char) = c in 'A'..'Z'
    private fun black(c: Char) = c in 'a'..'z'
    private fun own(c: Char, w: Boolean) = if (w) white(c) else black(c)
    private fun enemy(c: Char, w: Boolean) = if (w) black(c) else white(c)

    private val KNIGHT = arrayOf(intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(-1, 2), intArrayOf(-2, 1),
        intArrayOf(1, -2), intArrayOf(2, -1), intArrayOf(-1, -2), intArrayOf(-2, -1))
    private val KING = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1),
        intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
    private val ROOK_D = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
    private val BISHOP_D = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))

    private fun sq(r: Int, f: Int) = if (r in 0..7 && f in 0..7) r * 8 + f else -1

    /** ¿Está la casilla atacada por el bando byWhite? */
    fun attacked(b: CharArray, s: Int, byWhite: Boolean): Boolean {
        val r = s / 8; val f = s % 8
        for (d in KNIGHT) { val t = sq(r + d[0], f + d[1]); if (t >= 0 && b[t] == (if (byWhite) 'N' else 'n')) return true }
        for (d in KING) { val t = sq(r + d[0], f + d[1]); if (t >= 0 && b[t] == (if (byWhite) 'K' else 'k')) return true }
        val pr = if (byWhite) r - 1 else r + 1
        for (df in intArrayOf(-1, 1)) { val t = sq(pr, f + df); if (t >= 0 && b[t] == (if (byWhite) 'P' else 'p')) return true }
        for ((dirs, pieces) in listOf(ROOK_D to "RQ", BISHOP_D to "BQ")) {
            for (d in dirs) {
                var rr = r + d[0]; var ff = f + d[1]
                while (rr in 0..7 && ff in 0..7) {
                    val c = b[rr * 8 + ff]
                    if (c != '.') {
                        if (own(c, byWhite) && c.uppercaseChar() in pieces) return true
                        break
                    }
                    rr += d[0]; ff += d[1]
                }
            }
        }
        return false
    }

    fun king(b: CharArray, w: Boolean) = b.indexOf(if (w) 'K' else 'k')
    fun inCheck(b: CharArray, w: Boolean) = king(b, w).let { it >= 0 && attacked(b, it, !w) }

    fun apply(b: CharArray, m: Move): CharArray {
        val n = b.copyOf()
        var p = n[m.from]
        if (p == 'P' && m.to / 8 == 7) p = 'Q'
        if (p == 'p' && m.to / 8 == 0) p = 'q'
        n[m.to] = p; n[m.from] = '.'
        return n
    }

    private fun pseudo(b: CharArray, w: Boolean): List<Move> {
        val out = ArrayList<Move>(48)
        for (s in 0 until 64) {
            val c = b[s]
            if (!own(c, w)) continue
            val r = s / 8; val f = s % 8
            when (c.uppercaseChar()) {
                'P' -> {
                    val dir = if (w) 1 else -1
                    val one = sq(r + dir, f)
                    if (one >= 0 && b[one] == '.') {
                        out += Move(s, one)
                        val start = if (w) 1 else 6
                        val two = sq(r + 2 * dir, f)
                        if (r == start && two >= 0 && b[two] == '.') out += Move(s, two)
                    }
                    for (df in intArrayOf(-1, 1)) { val t = sq(r + dir, f + df); if (t >= 0 && enemy(b[t], w)) out += Move(s, t) }
                }
                'N', 'K' -> for (d in if (c.uppercaseChar() == 'N') KNIGHT else KING) {
                    val t = sq(r + d[0], f + d[1]); if (t >= 0 && !own(b[t], w)) out += Move(s, t)
                }
                else -> {
                    val dirs = when (c.uppercaseChar()) { 'R' -> ROOK_D; 'B' -> BISHOP_D; else -> ROOK_D + BISHOP_D }
                    for (d in dirs) {
                        var rr = r + d[0]; var ff = f + d[1]
                        while (rr in 0..7 && ff in 0..7) {
                            val t = rr * 8 + ff
                            if (own(b[t], w)) break
                            out += Move(s, t)
                            if (b[t] != '.') break
                            rr += d[0]; ff += d[1]
                        }
                    }
                }
            }
        }
        return out
    }

    fun legal(b: CharArray, w: Boolean): List<Move> = pseudo(b, w).filter { m ->
        // no se puede capturar el rey
        b[m.to].uppercaseChar() != 'K' && !inCheck(apply(b, m), w)
    }

    fun isMate(b: CharArray, sideToMoveWhite: Boolean) = inCheck(b, sideToMoveWhite) && legal(b, sideToMoveWhite).isEmpty()

    /** ¿Esta jugada de las blancas da mate? */
    fun givesMate(b: CharArray, m: Move): Boolean =
        legal(b, true).contains(m) && isMate(apply(b, m), false)

    /** Jugadas de las blancas que dan mate inmediato (para en cuanto encuentra [limit]). */
    fun mates(b: CharArray, limit: Int = 99): List<Move> {
        val out = ArrayList<Move>(2)
        for (m in legal(b, true)) {
            val n = apply(b, m)
            if (inCheck(n, false) && legal(n, false).isEmpty()) { out += m; if (out.size >= limit) break }
        }
        return out
    }

    /** ¿La jugada [m1] de las blancas fuerza mate en la siguiente, responda lo que responda el negro? */
    fun forcesMate(b: CharArray, m1: Move): Boolean {
        val n = apply(b, m1)
        val replies = legal(n, false)
        if (replies.isEmpty()) return false // ahogado (o mate en 1, que no se busca aquí)
        return replies.all { r -> mates(apply(n, r), 1).isNotEmpty() }
    }

    /**
     * Respuesta del negro tras la primera jugada: la que deja menos mates posibles
     * (la defensa más tozuda), al azar entre las igualadas.
     */
    fun bestReply(b: CharArray, rnd: kotlin.random.Random): Move? {
        val replies = legal(b, false)
        if (replies.isEmpty()) return null
        val scored = replies.map { it to mates(apply(b, it)).size }
        val min = scored.minOf { it.second }
        val best = scored.filter { it.second == min }
        return best[rnd.nextInt(best.size)].first
    }

    /** Posición aleatoria legal y "de ataque": rey negro cerca de su borde, blancas con 2-4 piezas. Juegan blancas. */
    private fun randomPosition(rnd: kotlin.random.Random, attackers: IntRange): CharArray? {
        val b = CharArray(64) { '.' }
        fun free(rMin: Int, rMax: Int): Int {
            while (true) { val s = rnd.nextInt(rMin, rMax + 1) * 8 + rnd.nextInt(8); if (b[s] == '.') return s }
        }
        val bkR = if (rnd.nextInt(4) == 0) 6 else 7
        val bkF = rnd.nextInt(8)
        b[bkR * 8 + bkF] = 'k'
        for (df in -1..1) {
            val f = bkF + df
            if (f !in 0..7 || rnd.nextInt(10) < 3) continue
            val r = if (rnd.nextInt(6) == 0) bkR - 2 else bkR - 1
            if (r in 1..6 && b[r * 8 + f] == '.') b[r * 8 + f] = 'p'
        }
        repeat(rnd.nextInt(0, 4)) { b[free(2, 7)] = "rrbbnnqp"[rnd.nextInt(8)] }
        b[free(0, 2)] = 'K'
        repeat(rnd.nextInt(attackers.first, attackers.last + 1)) { b[free(0, 7)] = "QRRBBNNQ"[rnd.nextInt(8)] }
        repeat(rnd.nextInt(0, 3)) { b[free(1, 6)] = 'P' }

        if ((0 until 8).any { b[it].uppercaseChar() == 'P' || b[56 + it].uppercaseChar() == 'P' }) return null
        val wk = king(b, true); val bk = king(b, false)
        if (kotlin.math.abs(wk / 8 - bk / 8) <= 1 && kotlin.math.abs(wk % 8 - bk % 8) <= 1) return null
        if (inCheck(b, false) || inCheck(b, true)) return null
        return b
    }

    /**
     * Mate en 1 (juegan blancas) con UNA sola jugada ganadora y al menos otros dos jaques posibles.
     */
    fun mateInOne(rnd: kotlin.random.Random): Puzzle {
        repeat(200_000) {
            val b = randomPosition(rnd, 2..3) ?: return@repeat
            var mate: Move? = null; var mates = 0; var checks = 0
            for (m in legal(b, true)) {
                val n = apply(b, m)
                if (!inCheck(n, false)) continue
                checks++
                if (legal(n, false).isEmpty()) { mates++; mate = m; if (mates > 1) break }
            }
            if (mates == 1 && checks >= 3) return Puzzle(b, mate!!)
        }
        return fallback()
    }

    /**
     * Mate en 2 (juegan blancas): sin mate inmediato, con UNA sola primera jugada que lo fuerza,
     * y el negro con al menos 2 respuestas (para que haya que pensar la defensa).
     * Devuelve null si no lo encuentra antes de [deadlineMs].
     */
    fun mateInTwo(rnd: kotlin.random.Random, deadlineMs: Long = 4000): Puzzle? {
        val end = System.currentTimeMillis() + deadlineMs
        while (System.currentTimeMillis() < end) {
            repeat(50) {
                val b = randomPosition(rnd, 2..4) ?: return@repeat
                if (mates(b, 1).isNotEmpty()) return@repeat
                var key: Move? = null; var keys = 0
                for (m in legal(b, true)) {
                    if (forcesMate(b, m)) { keys++; key = m; if (keys > 1) break }
                }
                if (keys == 1 && legal(apply(b, key!!), false).size >= 2) return Puzzle(b, key)
            }
        }
        return null
    }

    // Reserva (prácticamente imposible llegar aquí): mate del pasillo clásico
    private fun fallback(): Puzzle {
        val b = CharArray(64) { '.' }
        b[62] = 'k'; b[53] = 'p'; b[54] = 'p'; b[55] = 'p'; b[6] = 'K'; b[0] = 'R'
        return Puzzle(b, Move(0, 56))
    }
}
