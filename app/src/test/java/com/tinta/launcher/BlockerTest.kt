package com.tinta.launcher

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Pausas cada X minutos con la app abierta todo el rato, aunque Android apunte tarde algún evento. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BlockerTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val yt = "com.google.android.youtube"

    @Test fun pausaEnCadaCuartoDeHora() {
        val b = Blocker(ctx).apply { enabled = true; intervalMin = 15; limitMin = 300 }
        val svc = Robolectric.buildService(BlockerService::class.java).create().get()
        val cls = BlockerService::class.java
        val step = cls.getDeclaredMethod("step").apply { isAccessible = true }
        val lastTick = cls.getDeclaredField("lastTick").apply { isAccessible = true }
        val lastLaunch = cls.getDeclaredField("lastLaunch").apply { isAccessible = true }
        val usm = shadowOf(ctx.getSystemService(UsageStatsManager::class.java))
        @Suppress("DEPRECATION") val fgEv = UsageEvents.Event.MOVE_TO_FOREGROUND
        @Suppress("DEPRECATION") val bgEv = UsageEvents.Event.MOVE_TO_BACKGROUND

        fun minutes(m: Int) = repeat(m * 12) { // pasos de 5 s
            lastTick.setLong(svc, System.currentTimeMillis() - 5000); lastLaunch.setLong(svc, 0L)
            step.invoke(svc)
        }

        usm.addEvent(yt, System.currentTimeMillis() - 1000, fgEv)
        var pausas = 0
        repeat(4) { k ->
            minutes(15)
            assertTrue("pausa ${k + 1}", b.isLocked(yt)); pausas++
            // sale el reto (Punto delante), se resuelve y se vuelve a YouTube…
            val t = System.currentTimeMillis()
            usm.addEvent(yt, t - 2900, bgEv)
            usm.addEvent(ctx.packageName, t - 2800, fgEv)
            minutes(0); step.invoke(svc)
            b.unlock(yt)
            usm.addEvent(ctx.packageName, t - 2100, bgEv)
            // …pero Android apunta la vuelta a YouTube con fecha de antes de la última lectura
            usm.addEvent(yt, t - 2000, fgEv)
        }
        assertEquals(4, pausas)
        assertTrue("el total suma la hora: ${b.usedMin}", b.usedMin in 59..61)
        assertFalse(b.limitReached)
    }

    @Test fun seSumaElUsoAunqueCierresLaApp() {
        val b = Blocker(ctx).apply { enabled = true; intervalMin = 15; limitMin = 300 }
        val svc = Robolectric.buildService(BlockerService::class.java).create().get()
        val cls = BlockerService::class.java
        val step = cls.getDeclaredMethod("step").apply { isAccessible = true }
        val lastTick = cls.getDeclaredField("lastTick").apply { isAccessible = true }
        val lastLaunch = cls.getDeclaredField("lastLaunch").apply { isAccessible = true }
        val usm = shadowOf(ctx.getSystemService(UsageStatsManager::class.java))
        @Suppress("DEPRECATION") val fgEv = UsageEvents.Event.MOVE_TO_FOREGROUND
        fun minutes(m: Int) = repeat(m * 12) {
            lastTick.setLong(svc, System.currentTimeMillis() - 5000); lastLaunch.setLong(svc, 0L)
            step.invoke(svc)
        }
        usm.addEvent(yt, System.currentTimeMillis() - 1000, fgEv)
        minutes(10)
        assertFalse(b.isLocked(yt))
        // YouTube estuvo cerrada media hora (antes esto ponía la cuenta a cero)
        ctx.getSharedPreferences("tinta_block", 0).edit().putLong("seen_$yt", System.currentTimeMillis() - 30 * 60_000L).commit()
        minutes(4)
        assertFalse("14 min aún no", b.isLocked(yt))
        minutes(1)
        assertTrue("10 + 5 = 15 min de uso: reto", b.isLocked(yt))
        b.unlock(yt)
        assertEquals("tras el reto vuelve a contar desde cero", 0L, b.session(yt))
    }

    @Test fun miniReproductorCuenta() {
        val b = Blocker(ctx).apply { enabled = true; intervalMin = 15; limitMin = 300 }
        val svc = Robolectric.buildService(BlockerService::class.java).create().get()
        val cls = BlockerService::class.java
        val step = cls.getDeclaredMethod("step").apply { isAccessible = true }
        val lastTick = cls.getDeclaredField("lastTick").apply { isAccessible = true }
        val lastLaunch = cls.getDeclaredField("lastLaunch").apply { isAccessible = true }
        val usm = shadowOf(ctx.getSystemService(UsageStatsManager::class.java))
        val audio = shadowOf(ctx.getSystemService(android.media.AudioManager::class.java))
        @Suppress("DEPRECATION") val fgEv = UsageEvents.Event.MOVE_TO_FOREGROUND
        @Suppress("DEPRECATION") val bgEv = UsageEvents.Event.MOVE_TO_BACKGROUND
        fun minutes(m: Int) = repeat(m * 12) {
            lastTick.setLong(svc, System.currentTimeMillis() - 5000); lastLaunch.setLong(svc, 0L)
            step.invoke(svc)
        }
        val t = System.currentTimeMillis()
        usm.addEvent(yt, t - 3000, fgEv)
        minutes(1)                         // abre YouTube
        audio.setIsMusicActive(true)
        minutes(1)                         // empieza el vídeo
        usm.addEvent(yt, System.currentTimeMillis() - 1500, bgEv)       // pasa a mini reproductor…
        usm.addEvent(ctx.packageName, System.currentTimeMillis() - 1400, fgEv) // …encima de Punto
        minutes(13)
        assertTrue("el mini reproductor cuenta: ${b.session(yt) / 60_000} min", b.isLocked(yt))
        assertTrue(b.usedMin in 14..16)
    }

    @Test fun cocheYMapasNuncaSeBloquean() {
        val b = Blocker(ctx).apply { enabled = true; intervalMin = 15; limitMin = 60 }
        for (p in listOf("com.google.android.projection.gearhead", "com.google.android.apps.maps", "com.waze"))
            assertFalse(p, b.controlled(p))
        assertTrue(b.controlled(yt))
        // en modo coche, ni YouTube salta
        val ui = ctx.getSystemService(android.app.UiModeManager::class.java)
        shadowOf(ui).setCurrentModeType(android.content.res.Configuration.UI_MODE_TYPE_CAR)
        val svc = Robolectric.buildService(BlockerService::class.java).create().get()
        val cls = BlockerService::class.java
        val step = cls.getDeclaredMethod("step").apply { isAccessible = true }
        val lastTick = cls.getDeclaredField("lastTick").apply { isAccessible = true }
        val usm = shadowOf(ctx.getSystemService(UsageStatsManager::class.java))
        @Suppress("DEPRECATION") val fgEv = UsageEvents.Event.MOVE_TO_FOREGROUND
        usm.addEvent(yt, System.currentTimeMillis() - 3000, fgEv)
        repeat(20 * 12) { lastTick.setLong(svc, System.currentTimeMillis() - 5000); step.invoke(svc) }
        assertFalse("en el coche no hay pausas", b.isLocked(yt))
        assertFalse(Blocker.gate(ctx, "$yt/.Main"))
    }
}
