package app.igstickers

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.igstickers.data.Fill
import app.igstickers.data.Importer
import app.igstickers.data.ProjectStore
import app.igstickers.data.Framing
import app.igstickers.data.Look
import app.igstickers.data.Project
import app.igstickers.media.EncodeSettings
import app.igstickers.media.LoopMode
import app.igstickers.media.StickerEncoder
import app.igstickers.media.WebpReader
import app.igstickers.render.Exporter
import app.igstickers.render.Geometry
import app.igstickers.render.Layer
import app.igstickers.render.StickerPainter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Prueba la app real con dedos simulados. Borra lo que crea y no toca las demás creaciones. */
@RunWith(AndroidJUnit4::class)
class EditorOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val host = instrumentation.targetContext.applicationContext as App
    private val device = UiDevice.getInstance(instrumentation)
    private lateinit var before: Set<String>

    @Before fun remember() {
        File(host.filesDir, "pruebas").mkdirs()
        File(host.filesDir, "pruebas/sin-subidas").createNewFile()
        before = host.store.projects.value.map { it.id }.toSet()
    }

    @After fun clean() {
        device.pressHome()
        host.store.projects.value.filter { it.id !in before }.forEach { host.store.delete(it.id) }
    }

    private fun photo(width: Int = 900, height: Int = 600): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(24, 70, 92))
        canvas.drawCircle(width * 0.4f, height * 0.4f, height * 0.2f, Paint().apply { color = Color.rgb(250, 180, 60) })
        return File(host.filesDir, "pruebas/gesto.png").also { file -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun open(file: File, type: String): Project {
        host.startActivity(
            Intent(Intent.ACTION_SEND).setClass(host, MainActivity::class.java).setType(type)
                .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        assertTrue(device.wait(Until.hasObject(By.descStartsWith("Vista previa del sticker")), 8_000))
        SystemClock.sleep(900)
        return host.store.projects.value.first { it.id !in before }
    }

    private fun canvasBounds() = device.findObject(By.descStartsWith("Vista previa del sticker")).visibleBounds

    /** Gesto continuo con dos dedos: [path] da sus posiciones para un avance de 0 a 1. */
    private fun twoFingers(path: (Float) -> Pair<PointF, PointF>) {
        val down = SystemClock.uptimeMillis()
        val properties = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, t: Float, count: Int) {
            val (a, b) = path(t)
            val points = arrayOf(a, b).map { p -> MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 1f; size = 1f } }.toTypedArray()
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, properties, points, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0f, 1)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 0f, 2)
        for (i in 1..40) {
            send(MotionEvent.ACTION_MOVE, i / 40f, 2)
            SystemClock.sleep(8)
        }
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 1f, 2)
        send(MotionEvent.ACTION_UP, 1f, 1)
        SystemClock.sleep(1_200)
    }

    private fun look(id: String) = checkNotNull(host.store.find(id)).look

    @Test fun pellizcarYGirarALaVez() {
        val project = open(photo(), "image/png")
        val box = canvasBounds()
        val cx = box.exactCenterX()
        val cy = box.exactCenterY()
        twoFingers { t ->
            val radius = 200f + 200f * t
            val angle = Math.toRadians(30.0 * t)
            val dx = (radius * cos(angle)).toFloat()
            val dy = (radius * sin(angle)).toFloat()
            PointF(cx - dx, cy - dy) to PointF(cx + dx, cy + dy)
        }
        val framing = look(project.id).framing
        assertEquals("escala", 2f, framing.scale, 0.12f)
        assertEquals("giro", 30f, framing.rotation, 2.5f)
        assertEquals("centro", 0f, framing.x, 0.02f)
        assertEquals("centro", 0f, framing.y, 0.02f)
    }

    @Test fun elPuntoBajoElDedoNoSeMueveAlAmpliar() {
        val project = open(photo(), "image/png")
        val box = canvasBounds()
        val x = box.left + box.width() * 0.25f
        val y = box.top + box.height() * 0.3f
        val start = Geometry.matrix(look(project.id).framing, 900, 600, 1f)
        twoFingers { t -> PointF(x - 60 - 60 * t, y) to PointF(x + 60 + 60 * t, y) }
        val end = Geometry.matrix(look(project.id).framing, 900, 600, 1f)
        val source = floatArrayOf(0.25f, 0.3f)
        android.graphics.Matrix().also { start.invert(it) }.mapPoints(source)
        end.mapPoints(source)
        assertEquals(0.25f, source[0], 0.02f)
        assertEquals(0.3f, source[1], 0.02f)
    }

    @Test fun dosToquesAlternanEntreLlenarYEncajar() {
        val project = open(photo(), "image/png")
        val box = canvasBounds()
        fun doubleTap() {
            repeat(2) { device.click(box.centerX(), box.centerY()); SystemClock.sleep(60) }
            SystemClock.sleep(1_300)
        }
        doubleTap()
        assertEquals(600f / 900f, look(project.id).framing.scale, 0.01f)
        assertTrue("al dejar huecos aparece Fondo", device.wait(Until.hasObject(By.text("Fondo")), 4_000))
        doubleTap()
        assertEquals(1f, look(project.id).framing.scale, 0.01f)
    }

    @Test fun elBorradorSobreviveAlCierreDelProceso() {
        val project = open(photo(), "image/png")
        val box = canvasBounds()
        device.swipe(box.centerX(), box.centerY(), box.centerX() + 200, box.centerY() + 120, 20)
        SystemClock.sleep(900)
        val moved = look(project.id)
        assertTrue(moved.framing != Framing())
        // Se lee del disco con otro almacén, como haría un proceso nuevo.
        val fresh = ProjectStore(File(host.filesDir, "creaciones"))
        assertEquals(moved, checkNotNull(fresh.find(project.id)).look)
        assertTrue(fresh.thumbFile(project).length() > 0)
    }

    /** La captura del lienzo y el archivo exportado deben ser la misma imagen a distinto tamaño. */
    @Test fun loExportadoCoincideConElLienzo() {
        val project = open(photo(), "image/png")
        val box = canvasBounds()
        twoFingers { t ->
            val r = 200f + 90f * t
            val a = Math.toRadians(17.0 * t)
            val dx = (r * cos(a)).toFloat()
            val dy = (r * sin(a)).toFloat()
            PointF(box.exactCenterX() - dx + 60 * t, box.exactCenterY() - dy) to PointF(box.exactCenterX() + dx + 60 * t, box.exactCenterY() + dy)
        }
        val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val shot = Bitmap.createBitmap(screen, box.left, box.top, box.width(), box.height()).copy(Bitmap.Config.ARGB_8888, false)
        val ready = checkNotNull(host.store.find(project.id))
        Exporter(host.store).export(ready, null, { false }, {})
        val exported = android.graphics.BitmapFactory.decodeFile(host.store.exportFile(ready).path)
        val a = Bitmap.createScaledBitmap(StickerPainter.reduce(shot, 64), 64, 64, true)
        val b = Bitmap.createScaledBitmap(StickerPainter.reduce(exported, 64), 64, 64, true)
        var total = 0L
        for (y in 1 until 63) for (x in 1 until 63) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            total += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
        }
        val mean = total / (62.0 * 62 * 3)
        assertTrue("diferencia media $mean", mean < 4)
    }

    /** Fundido y vaivén deben exportar exactamente los fotogramas del plan, también con transparencia. */
    @Test fun losModosDeBucleExportanSuPlan() {
        val gif = File(host.filesDir, "pruebas/modo.webp")
        gif.writeBytes(
            StickerEncoder(EncodeSettings(), false, IntArray(16) { 60 }).use { encoder ->
                repeat(16) { i -> encoder.add { Canvas(it).drawCircle(40f + i * 28, 256f, 40f, Paint().apply { color = Color.RED }) } }
                encoder.finish()
            },
        )
        val project = open(gif, "image/webp")
        for (mode in LoopMode.entries) {
            val ready = checkNotNull(host.store.update(project.id) { it.copy(look = it.look.copy(loop = mode, blendMs = 300), export = null) })
            val result = Exporter(host.store).export(ready, null, { false }, {})
            val plan = Importer.open(host.store.sourceFile(ready), ready.source.kind).use { Exporter.planOf(it.info, ready.look) }
            assertEquals("$mode", plan.frames.size, result.export!!.frames)
            assertEquals("$mode", plan.durationMs, result.export!!.durationMs)
            WebpReader(host.store.exportFile(ready).readBytes()).use { reader ->
                assertTrue(reader.hasAlpha)
                val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
                for (frame in plan.frames) {
                    assertTrue(reader.next(bitmap))
                    if (frame.b < 0) assertTrue("$mode ${frame.a}", Color.alpha(bitmap.getPixel(40 + frame.a * 28, 256)) > 200)
                }
            }
        }
    }

    @Test fun elFondoElegidoEliminaLaTransparencia() {
        val look = Look(framing = Framing(scale = 0.5f), fill = Fill.COLOR, fillColor = Color.rgb(12, 90, 84))
        val target = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        StickerPainter(look, null, null).draw(Canvas(target), 512f, Layer(Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888), 0))
        assertEquals(Color.rgb(12, 90, 84), target.getPixel(3, 3))
    }
}
