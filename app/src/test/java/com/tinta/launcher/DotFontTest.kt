package com.tinta.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DotFontTest {
    private fun ok(name: String, expect: String) {
        assertTrue("debe ir en puntos: $name", DotFont.canRender(name))
        assertEquals(expect, DotFont.normalize(name))
    }

    @Test fun nombresConCaracteresRaros() {
        ok("Trade Republic", "TRADE REPUBLIC")          // espacio duro
        ok("Trade Republic", "TRADE REPUBLIC")          // espacio fino
        ok("‎Trade Republic​", "TRADE REPUBLIC")   // marcas invisibles
        ok("Trade Republic®", "TRADE REPUBLIC®")          // tiene dibujo: se queda
        ok("Trade Republic ➜", "TRADE REPUBLIC")          // sin dibujo: fuera
        ok("Netflix™", "NETFLIX™")
        ok("McDonald’s", "MCDONALD'S")
        ok("Wi‑Fi – Ajustes", "WI-FI - AJUSTES")
        ok("ﬁnanzas", "FINANZAS")
        ok("Ｂａｎｋ", "BANK")
        ok("Café 🍵", "CAFE")
        ok("España", "ESPAÑA")
        ok("Mañana", "MAÑANA")
        ok("WhatsApp", "WHATSAPP")
    }

    @Test fun otrosAlfabetosSiguenConLetraNormal() {
        assertFalse(DotFont.canRender("微信"))
        assertFalse(DotFont.canRender("Яндекс"))
        assertFalse(DotFont.canRender("🍵"))
    }
}
