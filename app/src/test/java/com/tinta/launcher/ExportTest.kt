package com.tinta.launcher

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [34])
class ExportTest {
    private val ctx = RuntimeEnvironment.getApplication()

    @Test fun guardaLaImagenEnLaGaleria() {
        Generator.dir = ctx.filesDir
        val out = java.io.ByteArrayOutputStream()
        org.robolectric.Shadows.shadowOf(ctx.contentResolver).registerOutputStream(
            android.net.Uri.parse("content://media/external/images/media/1"), out)
        val uri = WallpaperMakerActivity.saveImage(ctx, "negrorojo/" + Generator.id(listOf("musica"), 42))
        assertNotNull(uri)
        assertTrue("se escribe un PNG", out.size() > 100)
    }

    @Test fun elFondoAnimadoDelSistemaArranca() {
        val svc = org.robolectric.Robolectric.buildService(PuntoWallpaperService::class.java).create().get()
        assertNotNull(svc.onCreateEngine())
    }
}

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GifTest {
    private val ctx = RuntimeEnvironment.getApplication()

    @Test fun elGifSeLeeYSeMueve() {
        Generator.dir = ctx.filesDir
        val bytes = GifExport.render(ctx, "negrorojo/" + Generator.id(listOf("mar"), 7), 180, 400)
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/40_fondo.gif").writeBytes(bytes)
        assertTrue("cabecera GIF", String(bytes, 0, 6) == "GIF89a")
        assertTrue("termina bien", bytes.last() == 0x3B.toByte())
        // la decodificación (fotogramas, colores y movimiento) se comprueba aparte con Pillow sobre build/screens/40_fondo.gif
        val ref = WallpaperDrawable(Wallpapers.byId("negrorojo/" + Generator.id(listOf("mar"), 7)), WallpaperDrawable.previewPitch(ctx, 180), cache = false).render(180, 400, 0f)
        java.io.File("build/screens/40_fondo_ref.png").outputStream().use { ref.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
