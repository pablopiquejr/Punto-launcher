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
