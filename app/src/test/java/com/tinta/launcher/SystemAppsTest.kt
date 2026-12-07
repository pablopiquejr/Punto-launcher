package com.tinta.launcher

import android.content.ComponentName
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemAppsTest {
    private val ctx: android.content.Context = RuntimeEnvironment.getApplication()
    private fun app(label: String, pkg: String) = App(label, ComponentName(pkg, "$pkg.Main"))
    private val base = listOf(app("YouTube", "com.google.android.youtube"), app("Gmail", "com.google.android.gm"))

    private fun weather(vararg extra: App) = SystemApps.weatherApp(ctx, base + extra)?.component?.packageName
    private fun clock(vararg extra: App) = SystemApps.clockApp(ctx, base + extra)?.component?.packageName

    @Test fun tiempoDeCadaMarca() {
        assertEquals("com.nothing.weather", weather(app("Weather", "com.nothing.weather")))
        assertEquals("com.sec.android.daemonapp", weather(app("Tiempo", "com.sec.android.daemonapp")))
        assertEquals("com.miui.weather2", weather(app("Tiempo", "com.miui.weather2")))
        assertEquals("com.google.android.apps.weather", weather(app("Tiempo", "com.google.android.apps.weather")))
        // una de fábrica gana a una descargada
        assertEquals("com.vivo.weather", weather(app("AccuWeather", "com.accuweather.android"), app("Tiempo", "com.vivo.weather")))
        // marca desconocida: por el nombre
        assertEquals("com.raro.meteo", weather(app("Météo", "com.raro.meteo")))
        assertEquals("com.otra.x", weather(app("El Tiempo", "com.otra.x")))
        assertNull(weather())
    }

    @Test fun relojDeCadaMarca() {
        assertEquals("com.sec.android.app.clockpackage", clock(app("Reloj", "com.sec.android.app.clockpackage")))
        assertEquals("com.google.android.deskclock", clock(app("Reloj", "com.google.android.deskclock")))
        assertEquals("com.android.BBKClock", clock(app("Reloj", "com.android.BBKClock")))
        assertEquals("com.raro.reloj", clock(app("Reloj", "com.raro.reloj")))
        assertNull(clock())
    }

    @Test fun renombradaSeBuscaPorSuNombreOriginal() {
        // si la renombras, se busca por su nombre original
        val renamed = App("Mi cosa", ComponentName("com.raro.meteo", "x.Main"), orig = "Weather")
        assertEquals("com.raro.meteo", SystemApps.weatherApp(ctx, base + renamed)?.component?.packageName)
    }
}
