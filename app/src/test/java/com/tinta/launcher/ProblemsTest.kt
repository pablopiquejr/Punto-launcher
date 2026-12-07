package com.tinta.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class ProblemsTest {
    @Test
    fun easyHintsNeverGiveTheAnswer() {
        val rnd = Random(3)
        repeat(3000) {
            val p = Problems.mathEasy(rnd)
            assertEquals(p.text, eval(p.text), p.answer)
            val nums = Regex("\\d+").findAll(p.hint).map { it.value.toInt() }.toList()
            assertTrue("${p.text} → ${p.hint}", p.answer !in nums)
            assertTrue("${p.text} → ${p.hint}", ("PISTA · " + p.hint).length <= 28)
        }
    }

    @Test
    fun mathIsMentalAndExact() {
        val rnd = Random(7)
        val seen = HashSet<String>()
        repeat(2000) {
            val p = Problems.math(rnd)
            seen += p.text
            assertTrue(p.answer in 1..2999)
            // los números que se suman o restan son de 3 cifras
            Regex("\\d+").findAll(p.text).map { it.value }.let { if ('+' in p.text || '-' in p.text) assertTrue(p.text, it.any { n -> n.length == 3 }) }
            val ops = p.text.count { it == '+' || it == '-' || it == '×' || it == '÷' }
            assertEquals(p.text, 2, ops)
            assertEquals(p.text, eval(p.text), p.answer)
        }
        assertTrue("variedad: ${seen.size}", seen.size > 1500)
    }

    @Test
    fun chessHasUniqueMate() {
        val rnd = Random(11)
        val t0 = System.currentTimeMillis()
        val out = StringBuilder()
        repeat(40) { i ->
            val p = ChessEngine.mateInOne(rnd)
            assertTrue(ChessEngine.givesMate(p.board, p.solution))
            val mates = ChessEngine.legal(p.board, true).count { ChessEngine.givesMate(p.board, it) }
            assertEquals(1, mates)
            if (i < 3) {
                for (r in 7 downTo 0) out.append(String(p.board, r * 8, 8)).append('\n')
                out.append("sol ${p.solution}\n\n")
            }
        }
        val ms = (System.currentTimeMillis() - t0) / 40
        out.append("media ms/problema: $ms\n")
        File("build/screens").mkdirs()
        File("build/screens/ajedrez.txt").writeText(out.toString())
        assertTrue("demasiado lento: $ms ms", ms < 1500)
    }

    @Test
    fun chessMateInTwo() {
        val rnd = Random(5)
        val out = StringBuilder()
        val times = ArrayList<Long>()
        repeat(30) { i ->
            val t0 = System.currentTimeMillis()
            val p = ChessEngine.mateInTwo(rnd, 20_000)!!
            times += System.currentTimeMillis() - t0
            assertTrue(ChessEngine.mates(p.board).isEmpty())
            assertTrue(ChessEngine.forcesMate(p.board, p.solution))
            assertEquals(1, ChessEngine.legal(p.board, true).count { ChessEngine.forcesMate(p.board, it) })
            if (i < 4) {
                for (r in 7 downTo 0) out.append(String(p.board, r * 8, 8)).append('\n')
                out.append("clave ${p.solution}\n\n")
            }
        }
        out.append("ms: ${times.sorted()}\nmedia ${times.average()}\n")
        File("build/screens").mkdirs()
        File("build/screens/ajedrez2.txt").writeText(out.toString())
    }

    @Test
    fun chessIsAlwaysMateInTwoAndPoolRoundTrips() {
        val rnd = Random(3)
        repeat(10) {
            val p = Problems.chess(rnd)
            assertEquals(2, p.moves)
            val back = PuzzlePool.decode(PuzzlePool.encode(p))!!
            assertTrue(back.board.contentEquals(p.board))
            assertEquals(p.solution, back.solution)
            assertTrue(ChessEngine.forcesMate(back.board, back.solution))
        }
    }

    // Evaluador simple con precedencia para comprobar las respuestas
    private fun eval(s: String): Int = Parser(s.replace(" ", "")).expr()

    private class Parser(val t: String) {
        var i = 0
        fun expr(): Int {
            var v = term()
            while (i < t.length && (t[i] == '+' || t[i] == '-')) { val op = t[i++]; val r = term(); v = if (op == '+') v + r else v - r }
            return v
        }
        fun term(): Int {
            var v = num()
            while (i < t.length && (t[i] == '×' || t[i] == '÷')) {
                val op = t[i++]; val r = num()
                if (op == '÷') { assertEquals("división exacta en $t", 0, v % r); v /= r } else v *= r
            }
            return v
        }
        fun num(): Int {
            if (t[i] == '(') { i++; val v = expr(); i++; return v }
            val st = i; while (i < t.length && t[i].isDigit()) i++
            return t.substring(st, i).toInt()
        }
    }
}
