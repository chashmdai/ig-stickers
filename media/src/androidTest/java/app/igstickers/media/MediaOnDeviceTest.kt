package app.igstickers.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.system.measureTimeMillis

/** Se ejecuta en el teléfono: los códecs, OpenGL y libwebp reales son lo que se quiere comprobar. */
@RunWith(AndroidJUnit4::class)
class MediaOnDeviceTest {
    private val test = InstrumentationRegistry.getInstrumentation().context
    private val target = InstrumentationRegistry.getInstrumentation().targetContext

    private fun asset(name: String) = File(target.cacheDir, name).also { file ->
        test.assets.open(name).use { input -> file.outputStream().use(input::copyTo) }
    }

    private fun near(expected: Int, actual: Int, tolerance: Int, what: String) {
        val worst = maxOf(
            abs(Color.red(expected) - Color.red(actual)), abs(Color.green(expected) - Color.green(actual)),
            abs(Color.blue(expected) - Color.blue(actual)),
        )
        assertTrue("$what: esperado ${Integer.toHexString(expected)}, leído ${Integer.toHexString(actual)}", worst <= tolerance)
    }

    private val red = Color.rgb(230, 60, 60)
    private val green = Color.rgb(80, 200, 120)
    private val yellow = Color.rgb(250, 180, 60)

    /** Marca roja arriba a la izquierda, verde abajo a la derecha y el círculo donde toca en cada instante. */
    private fun checkVideo(name: String, tolerance: Int = 30) = VideoSource(asset(name)).use { source ->
        assertEquals(640, source.info.width)
        assertEquals(360, source.info.height)
        assertEquals(30f, source.info.frameRate, 1f)
        assertEquals(2_000_000.0, source.info.durationUs.toDouble(), 80_000.0)
        val times = LongArray(20) { it * 100_000L }
        var seen = 0
        source.readFrames(times, 360) { i, frame ->
            assertEquals(seen++, i)
            assertEquals(640, frame.width)
            near(red, frame.getPixel(10, 10), tolerance, "$name marca superior")
            near(green, frame.getPixel(630, 350), tolerance, "$name marca inferior")
            val x = (550 * (i * 3) / 59f + 45).toInt()
            near(yellow, frame.getPixel(x, 180), tolerance, "$name círculo en $i")
            true
        }
        assertEquals(20, seen)
    }

    @Test fun mp4H264() = checkVideo("v.mp4")
    @Test fun movHevc() = checkVideo("v.mov")
    @Test fun mkvH264() = checkVideo("v.mkv")
    @Test fun webmVp9() = checkVideo("v.webm")
    @Test fun hdrHlgSeConvierteASdr() = checkVideo("hlg.mp4", tolerance = 60)

    @Test fun videoGiradoQuedaVertical() = VideoSource(asset("girado.mp4")).use { source ->
        assertEquals(360, source.info.width)
        assertEquals(640, source.info.height)
        source.readFrames(longArrayOf(0), 360) { _, frame ->
            // Girado 90° a la derecha: la marca superior izquierda pasa a la superior derecha.
            near(red, frame.getPixel(350, 10), 30, "marca roja")
            near(green, frame.getPixel(10, 630), 30, "marca verde")
            true
        }
    }

    /** El video sintético tiene bordes de un píxel: cualquier desplazamiento del muestreo los mancharía. */
    @Test fun noDesenfocaAlLeerASuTamano() = VideoSource(asset("v.mp4")).use { source ->
        source.readFrames(longArrayOf(0), 360) { _, frame ->
            val background = frame.getPixel(320, 20)
            near(red, frame.getPixel(43, 20), 40, "último píxel de la marca")
            near(background, frame.getPixel(47, 20), 25, "primer píxel limpio del fondo")
            near(green, frame.getPixel(636, 340), 40, "marca del extremo opuesto")
            true
        }
    }

    @Test fun leerDesdeLaMitadDelVideo() = VideoSource(asset("v.mp4")).use { source ->
        source.readFrames(longArrayOf(1_500_000), 180) { _, frame ->
            assertEquals(320, frame.width)
            near(yellow, frame.getPixel(((550 * 45 / 59f + 45) / 2).toInt(), 90), 30, "círculo")
            true
        }
    }

    private fun checkAnimated(source: FrameSource, count: Int, alpha: Boolean) = source.use {
        assertEquals(count, source.info.frameTimesUs!!.size)
        assertEquals(alpha, source.info.hasAlpha)
        repeat(2) { // La segunda vuelta comprueba el reinicio.
            var last = -1
            source.readFrames(source.info.frameTimesUs!!, 240) { i, frame ->
                near(red, frame.getPixel(5, 5), 30, "marca")
                val x = (260 * i / 11f + 30).toInt()
                near(yellow, frame.getPixel(x, 120), 30, "círculo en $i")
                if (alpha) assertEquals(0, Color.alpha(frame.getPixel(160, 5)))
                last = i
                true
            }
            assertEquals(count - 1, last)
        }
    }

    @Test fun gifOpaco() {
        val source = GifSource(asset("opaco.gif"))
        assertEquals(1_440_000, source.info.durationUs)
        checkAnimated(source, 12, alpha = false)
    }

    @Test fun gifTransparente() = checkAnimated(GifSource(asset("alfa.gif")), 12, alpha = true)
    @Test fun webpAnimadoTransparente() = checkAnimated(AnimatedWebpSource(asset("alfa.webp")), 12, alpha = true)

    @Test fun gifCortadoConservaLoCompleto() = GifSource(asset("cortado.gif")).use {
        assertTrue(it.info.frameTimesUs!!.size in 2..11)
        it.readFrames(it.info.frameTimesUs!!, 240) { _, _ -> true }
    }

    @Test fun fotosFijas() {
        val jpg = StillSource(asset("exif6.jpg"))
        assertEquals("la orientación EXIF gira la foto", 600 to 900, jpg.info.width to jpg.info.height)
        near(red, jpg.bitmap.getPixel(590, 10), 30, "marca")
        assertEquals(900 to 600, StillSource(asset("foto.heic")).info.let { it.width to it.height })
        assertTrue(StillSource(asset("alfa.png")).info.hasAlpha)
        assertEquals(false, StillSource(asset("fijo.webp")).info.hasAlpha)
    }

    @Test fun archivosNoValidos() {
        fun reason(block: () -> Unit) = runCatching(block).exceptionOrNull().let {
            assertTrue("$it", it is UnsupportedMediaException)
            (it as UnsupportedMediaException).reason
        }
        assertEquals(UnsupportedMediaException.Reason.UNKNOWN_FORMAT, reason { VideoSource(asset("invalido.mp4")) })
        assertEquals(UnsupportedMediaException.Reason.DAMAGED, reason { GifSource(asset("invalido.gif")) })
        assertEquals(UnsupportedMediaException.Reason.DAMAGED, reason { StillSource(asset("vacio.jpg")) })
        assertEquals(UnsupportedMediaException.Reason.DAMAGED, reason { AnimatedWebpSource(asset("invalido.mp4")) })
        assertEquals(UnsupportedMediaException.Reason.UNKNOWN_FORMAT, reason { AudioEnvelope.read(asset("invalido.mp4")) })
    }

    @Test fun audio() {
        for (name in listOf("a.wav", "a.mp3", "a.m4a")) {
            val envelope = AudioEnvelope.read(asset(name))
            assertEquals(name, 4_000_000.0, envelope.durationUs.toDouble(), 90_000.0)
            // La señal late cada medio segundo: máximo en 0,25 s y silencio en 0,5 s.
            assertTrue("$name máximo", envelope.level(1_250_000) > 0.85f)
            assertTrue("$name silencio", envelope.level(1_500_000) < 0.25f)
        }
    }

    private fun synthetic(count: Int, opaque: Boolean, identicalFrom: Int = Int.MAX_VALUE): ByteArray =
        StickerEncoder(EncodeSettings(), opaque, IntArray(count) { 40 + it % 3 }).use { encoder ->
            for (i in 0 until count) encoder.add { bitmap ->
                if (opaque) bitmap.eraseColor(Color.rgb(24, 70, 92))
                val x = minOf(i, identicalFrom) * 8
                Canvas(bitmap).drawRect(Rect(x, 200, x + 80, 280), android.graphics.Paint().apply { color = yellow })
            }
            encoder.finish()
        }

    @Test(timeout = 5_000) fun unFalloAlDibujarNoBloquea() {
        assertTrue(runCatching {
            StickerEncoder(EncodeSettings(), true, IntArray(60) { 40 }).use { it.add { error("roto") } }
        }.isFailure)
    }

    @Test(timeout = 5_000) fun cancelarDetieneLaCodificacion() {
        var frames = 0
        val result = runCatching {
            StickerEncoder(EncodeSettings(), true, IntArray(400) { 40 }, cancelled = { frames > 60 }).use { encoder ->
                repeat(400) { encoder.add { frames++ } }
            }
        }
        assertTrue(result.exceptionOrNull() is java.util.concurrent.CancellationException)
    }

    @Test fun codificarEnParaleloConservaOrdenYTiempos() {
        val bytes = synthetic(50, opaque = true)
        val result = WebpInspection.of(bytes)
        assertEquals(50, result.frameCount)
        assertEquals(50, result.distinctFrames)
        assertEquals((0 until 50).sumOf { 40 + it % 3 }, result.durationMs)
        assertTrue(result.loopsForever)
        assertEquals(false, result.hasTransparency)
        WebpReader(bytes).use { reader ->
            val frame = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            for (i in 0 until 50) {
                assertTrue(reader.next(frame))
                near(yellow, frame.getPixel(i * 8 + 40, 240), 30, "fotograma $i")
            }
        }
    }

    @Test fun codificarConTransparencia() {
        val result = WebpInspection.of(synthetic(20, opaque = false))
        assertEquals(20, result.distinctFrames)
        assertTrue(result.hasTransparency)
    }

    @Test fun losTramosQuietosNoPierdenDuracion() {
        val result = WebpInspection.of(synthetic(50, opaque = true, identicalFrom = 10))
        assertEquals((0 until 50).sumOf { 40 + it % 3 }, result.durationMs)
        // Cada tramo vuelve a codificar la imagen quieta; solo pueden variar sus fotogramas de arranque.
        assertTrue("${result.distinctFrames}", result.distinctFrames in 11..13)
    }

    /** Referencia de calidad. El archivo lo deja ADB en el directorio de la app de pruebas y no forma parte de ningún APK. */
    @Test fun perrito() {
        val file = File(target.filesDir, "perrito")
        assumeTrue("falta el video de referencia", file.exists())
        VideoSource(file).use { source ->
            Log.i(TAG, "origen ${source.info}")
            val plan = FramePlan.build(source.info, 0, source.info.durationUs, 20f, LoopMode.DIRECT, 0)
            val bytes: ByteArray
            val ms = measureTimeMillis {
                val durations = IntArray(plan.frames.size) { plan.frames[it].durationMs }
                bytes = StickerEncoder(EncodeSettings(), opaque = true, durations).use { encoder ->
                    source.readFrames(plan.samplesUs, 512) { _, frame ->
                        val left = (frame.width - frame.height) / 2
                        encoder.add {
                            Canvas(it).drawBitmap(frame, Rect(left, 0, left + frame.height, frame.height), Rect(0, 0, 512, 512), null)
                        }
                        true
                    }
                    encoder.finish()
                }
            }
            val result = WebpInspection.of(bytes)
            Log.i(TAG, "perrito en $ms ms: $result")
            File(target.filesDir, "perrito.webp").writeBytes(bytes)
            assertEquals(512, result.width)
            assertEquals(plan.frames.size, result.frameCount)
            assertEquals(plan.durationMs, result.durationMs)
            assertTrue("${result.distinctFrames}", result.distinctFrames >= 140)
        }
    }

    private companion object {
        const val TAG = "IGStickersPrueba"
    }
}
