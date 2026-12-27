package app.igstickers

import app.igstickers.data.Framing
import app.igstickers.render.Geometry
import org.junit.Assert.assertEquals
import org.junit.Test

class GeometryTest {
    private fun tidy(f: Framing) = Geometry.withoutSlivers(f, 728, 508)

    @Test fun cierraUnaRendijaMinima() {
        assertEquals(0f, tidy(Framing(scale = 1f, y = -0.006f)).y, 1e-5f)
        assertEquals(Framing(), tidy(Framing(scale = 0.985f)))
    }

    @Test fun respetaLosHuecosQueSeEligen() {
        for (f in listOf(Framing(scale = 1f, y = 0.05f), Framing(scale = 0.9f), Framing(scale = 0.6978f))) assertEquals(f, tidy(f))
    }

    @Test fun noTocaUnEncuadreSinHuecos() {
        val f = Framing(scale = 1.5f, x = 0.4f, y = -0.2f)
        assertEquals(f, tidy(f))
    }

    @Test fun conUnCuartoDeVueltaElLadoLargoEsVertical() {
        assertEquals(0.2f, tidy(Framing(scale = 1f, y = 0.2f, rotation = 90f)).y, 1e-5f)
        assertEquals(0f, tidy(Framing(scale = 1f, x = 0.01f, rotation = 90f)).x, 1e-3f)
    }

    @Test fun losGirosLibresNoSeAlteran() {
        val f = Framing(scale = 1.2f, y = 0.01f, rotation = 20f)
        assertEquals(f, tidy(f))
    }

    @Test fun escalasDeReferencia() {
        assertEquals(1f, Geometry.coverScale(0f), 1e-5f)
        assertEquals(1.4142f, Geometry.coverScale(45f), 1e-3f)
        assertEquals(508f / 728f, Geometry.containScale(728, 508, 0f), 1e-5f)
    }
}
