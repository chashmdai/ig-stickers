package app.igstickers.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePlanTest {
    private val video = SourceInfo(SourceKind.VIDEO, 728, 508, 7_040_000, 30.26f, false)

    private fun gif(vararg delays: Int) = animatedInfo(100, 100, delays, false)

    @Test fun conservaLaDuracionAlMuestrear() {
        for (fps in listOf(10f, 12f, 15f, 24f, 30f)) {
            val plan = FramePlan.build(video, 0, 3_000_000, fps, LoopMode.DIRECT, 0)
            assertEquals("$fps", 3000, plan.durationMs)
            assertEquals((3 * fps).toInt(), plan.frames.size)
        }
    }

    @Test fun lasMuestrasNoSalenDelTramo() {
        val plan = FramePlan.build(video, 1_000_000, 2_500_000, 20f, LoopMode.DIRECT, 0)
        // La primera muestra es el fotograma del origen que se ve en el instante elegido.
        assertTrue(plan.samplesUs.first() in 966_000..1_000_000)
        assertTrue(plan.samplesUs.last() < 2_500_000)
    }

    @Test fun alMoverElTramoSeReutilizanLasMuestras() {
        val a = FramePlan.build(video, 0, 2_000_000, 20f, LoopMode.DIRECT, 0).samplesUs.toSet()
        val b = FramePlan.build(video, 33_046, 2_000_000, 20f, LoopMode.DIRECT, 0).samplesUs
        val step = 1_000_000 / video.frameRate
        assertTrue(b.all { kotlin.math.abs(it / step - Math.round(it / step)) < 0.01 })
        assertTrue(b.count { it in a } > b.size / 4)
    }

    @Test fun aRitmoVariableUsaLosInstantesReales() {
        val times = longArrayOf(0, 40_000, 70_000, 130_000, 150_000, 210_000, 240_000)
        val plan = FramePlan.build(video.copy(durationUs = 280_000, videoTimesUs = times), 0, 280_000, 20f, LoopMode.DIRECT, 0)
        assertEquals(listOf<Long>(0, 40_000, 70_000, 150_000, 150_000, 240_000), plan.samplesUs.toList())
    }

    @Test fun elGifConservaSusTiempos() {
        val info = gif(100, 40, 200, 60)
        val plan = FramePlan.build(info, 0, info.durationUs, 20f, LoopMode.DIRECT, 0)
        assertEquals(listOf(100, 40, 200, 60), plan.frames.map { it.durationMs })
    }

    @Test fun recortarUnGifAcortaSoloLosExtremos() {
        val info = gif(100, 40, 200, 60)
        val plan = FramePlan.build(info, 50_000, 240_000, 20f, LoopMode.DIRECT, 0)
        assertEquals(listOf(50, 40, 100), plan.frames.map { it.durationMs })
        assertEquals(190, plan.durationMs)
    }

    @Test fun losRetardosNulosSeTratanComoEnLosNavegadores() {
        assertEquals(100, normalizedDelay(0))
        assertEquals(100, normalizedDelay(10))
        assertEquals(20, normalizedDelay(20))
    }

    @Test fun idaYVueltaNoRepiteExtremos() {
        val plan = FramePlan.build(video, 0, 500_000, 10f, LoopMode.BOOMERANG, 0)
        assertEquals(listOf(0, 1, 2, 3, 4, 3, 2, 1), plan.frames.map { it.a })
    }

    @Test fun elFundidoEmpalmaElFinalConElPrincipio() {
        val plan = FramePlan.build(video, 0, 1_000_000, 10f, LoopMode.BLEND, 300)
        assertEquals(7, plan.frames.size)
        assertEquals(700, plan.durationMs)
        // El último fotograma es el 6 y el primero debe parecerse sobre todo al 7, su continuación natural.
        assertEquals(6, plan.frames.last().a)
        assertEquals(7, plan.frames.first().b)
        assertTrue(plan.frames.first().mix > 0.7f)
        assertTrue(plan.frames.zipWithNext().take(2).all { (a, b) -> b.mix < a.mix })
    }

    @Test fun elFundidoNuncaDejaMenosDeDosFotogramas() {
        val plan = FramePlan.build(video, 0, 200_000, 10f, LoopMode.BLEND, 5_000)
        assertEquals(2, plan.frames.size)
    }

    @Test fun indicePorTiempo() {
        val info = gif(100, 40, 200, 60)
        val plan = FramePlan.build(info, 0, info.durationUs, 20f, LoopMode.DIRECT, 0)
        assertEquals(listOf(0, 0, 1, 2, 2, 3, 3), listOf(0, 99, 100, 140, 339, 340, 399).map(plan::indexAt))
    }
}
