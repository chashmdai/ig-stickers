package app.igstickers.render

import android.graphics.Bitmap
import android.graphics.Canvas
import app.igstickers.data.ExportMeta
import app.igstickers.data.Fill
import app.igstickers.data.Importer
import app.igstickers.data.Look
import app.igstickers.data.Project
import app.igstickers.data.ProjectStore
import app.igstickers.media.AudioEnvelope
import app.igstickers.media.EncodeSettings
import app.igstickers.media.FramePlan
import app.igstickers.media.FrameSource
import app.igstickers.media.SourceInfo
import app.igstickers.media.SourceKind
import app.igstickers.media.StickerEncoder
import app.igstickers.media.StillSource
import app.igstickers.media.WebpInspection
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.math.ceil
import kotlin.math.min

/** Genera el archivo final en el teléfono y lo mide volviendo a decodificarlo. */
class Exporter(private val store: ProjectStore) {
    fun export(project: Project, wave: AudioEnvelope?, cancelled: () -> Boolean, progress: (Float) -> Unit): Project {
        val look = project.look
        val bytes = when (project.source.kind) {
            SourceKind.STILL -> still(project, look)
            SourceKind.AUDIO -> audio(project, look, wave ?: AudioEnvelope.read(store.sourceFile(project), cancelled), cancelled, progress)
            else -> Importer.open(store.sourceFile(project), project.source.kind).use { animated(it, look, cancelled, progress) }
        }
        if (cancelled()) throw CancellationException()
        val seen = WebpInspection.of(bytes)
        val target = store.exportFile(project)
        val temporary = File(target.path + ".tmp")
        temporary.writeBytes(bytes)
        if (!temporary.renameTo(target)) throw java.io.IOException("no se pudo guardar la exportación")
        val meta = ExportMeta(
            look, project.coverRevision, sha256(bytes), bytes.size, seen.frameCount, seen.distinctFrames,
            if (project.isAnimated) seen.durationMs else 0,
        )
        return checkNotNull(store.update(project.id) { it.copy(export = meta) }) { "la creación ya no existe" }
    }

    private fun still(project: Project, look: Look): ByteArray {
        val picture = StillSource(store.sourceFile(project))
        val opaque = isOpaque(look, picture.info)
        val sharp = StickerPainter.reduce(picture.bitmap, needed(look, picture.info))
        val result = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        painter(look, null, picture.bitmap).draw(Canvas(result), SIDE.toFloat(), Layer(sharp, 0))
        return StickerEncoder.encodeStill(result, STILL_QUALITY, opaque)
    }

    private fun audio(
        project: Project, look: Look, wave: AudioEnvelope, cancelled: () -> Boolean, progress: (Float) -> Unit,
    ): ByteArray {
        val info = SourceInfo(SourceKind.AUDIO, 0, 0, project.source.durationUs, 0f, false)
        val cover = store.coverFile(project)?.let(::StillSource)
        val sharp = cover?.let { StickerPainter.reduce(it.bitmap, needed(look, it.info)) }
        val plan = planOf(info, look)
        val painter = painter(look, wave, cover?.bitmap)
        val opaque = look.fill != Fill.NONE || (cover != null && isOpaque(look, cover.info))
        return encoder(plan, look, opaque, flat = cover == null, cancelled, progress).use { encoder ->
            for (frame in plan.frames) encoder.add { target ->
                painter.draw(
                    Canvas(target), SIDE.toFloat(), Layer(sharp, plan.samplesUs[frame.a]),
                    if (frame.b >= 0) Layer(sharp, plan.samplesUs[frame.b]) else null, frame.mix,
                )
            }
            encoder.finish()
        }
    }

    private fun animated(source: FrameSource, look: Look, cancelled: () -> Boolean, progress: (Float) -> Unit): ByteArray {
        val plan = planOf(source.info, look)
        val size = needed(look, source.info)
        val painter = painter(look, null, if (look.fill == Fill.BLUR) firstFrame(source, plan) else null)
        val flat = source.info.kind == SourceKind.ANIMATED_IMAGE && plan.frames.size <= 80

        // Los fotogramas que se mezclan al empalmar vienen del final: se leen antes y se guardan ya reducidos.
        val tail = HashMap<Int, Bitmap>()
        val blended = plan.frames.map { it.b }.filter { it >= 0 }.distinct().sorted()
        if (blended.isNotEmpty()) {
            source.readFrames(LongArray(blended.size) { plan.samplesUs[blended[it]] }, size) { i, frame ->
                tail[blended[i]] = frame.copy(Bitmap.Config.ARGB_8888, false)
                !cancelled()
            }
        }

        encoder(plan, look, isOpaque(look, source.info), flat, cancelled, progress).use { encoder ->
            fun add(index: Int, picture: Bitmap) = encoder.add { target ->
                val frame = plan.frames[index]
                painter.draw(
                    Canvas(target), SIDE.toFloat(), Layer(picture, 0), tail[frame.b]?.let { Layer(it, 0) }, frame.mix,
                )
            }

            val forward = plan.frames.zipWithNext().indexOfFirst { (x, y) -> y.a < x.a }.let { if (it < 0) plan.frames.size else it + 1 }
            source.readFrames(LongArray(forward) { plan.samplesUs[plan.frames[it].a] }, size) { i, frame ->
                add(i, frame)
                !cancelled()
            }
            // La vuelta se lee por bloques hacia delante y se añade al revés, sin guardar todo el video en memoria.
            var next = forward
            while (next < plan.frames.size) {
                val block = (next until min(next + REVERSE_BLOCK, plan.frames.size)).toList()
                val ordered = block.reversed()
                val held = HashMap<Int, Bitmap>()
                source.readFrames(LongArray(ordered.size) { plan.samplesUs[plan.frames[ordered[it]].a] }, size) { i, frame ->
                    held[ordered[i]] = frame.copy(Bitmap.Config.ARGB_8888, false)
                    !cancelled()
                }
                for (i in block) {
                    if (cancelled()) throw CancellationException()
                    held.getValue(i).let { add(i, it); it.recycle() }
                }
                next += block.size
            }
            if (cancelled()) throw CancellationException()
            return encoder.finish()
        }
    }

    private fun encoder(
        plan: FramePlan, look: Look, opaque: Boolean, flat: Boolean, cancelled: () -> Boolean, progress: (Float) -> Unit,
    ) = StickerEncoder(
        EncodeSettings(SIDE, look.quality, flat), opaque, IntArray(plan.frames.size) { plan.frames[it].durationMs }, cancelled, progress,
    )

    private fun painter(look: Look, wave: AudioEnvelope?, picture: Bitmap?) =
        StickerPainter(look, wave, if (look.fill == Fill.BLUR && picture != null) StickerPainter.backdrop(picture) else null)

    private fun firstFrame(source: FrameSource, plan: FramePlan): Bitmap {
        lateinit var first: Bitmap
        source.readFrames(longArrayOf(plan.sourceTimeUs(0)), 256) { _, frame ->
            first = frame.copy(Bitmap.Config.ARGB_8888, false)
            false
        }
        return first
    }

    companion object {
        const val SIDE = 512
        private const val STILL_QUALITY = 92
        private const val REVERSE_BLOCK = 24

        fun planOf(info: SourceInfo, look: Look) =
            FramePlan.build(info, look.startUs, look.endUs, look.fps, look.loop, look.blendMs)

        /** El sticker no tendrá transparencia: hay fondo, o la imagen es opaca y lo cubre todo. */
        fun isOpaque(look: Look, info: SourceInfo) =
            look.fill != Fill.NONE || (!info.hasAlpha && Geometry.covers(look.framing, info.width, info.height))

        /**
         * Resolución con la que se lee el origen. El video se pide al doble de lo necesario: la reducción final
         * a la mitad promedia píxeles enteros y conserva el detalle que un remuestreo 1:1 desenfocaría.
         */
        private fun needed(look: Look, info: SourceInfo): Int {
            val short = minOf(info.width, info.height)
            return if (info.kind == SourceKind.VIDEO) {
                ceil(2 * SIDE * look.framing.scale).toInt().coerceIn(256, maxOf(256, minOf(2 * short, 2160)))
            } else {
                ceil(SIDE * look.framing.scale).toInt().coerceIn(64, maxOf(64, short))
            }
        }

        /**
         * La misma imagen fija como animación de dos fotogramas que solo difieren en un píxel de la esquina.
         * Alternativa por si Instagram no acepta un WebP estático por la ruta que conserva fondo y transparencia.
         */
        fun asTwoFrames(still: ByteArray): ByteArray {
            val options = android.graphics.BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val bitmap = checkNotNull(android.graphics.BitmapFactory.decodeByteArray(still, 0, still.size, options))
            val opaque = !StillSource.hasTransparency(bitmap)
            return StickerEncoder(EncodeSettings(SIDE, 90), opaque, intArrayOf(500, 500)).use { encoder ->
                repeat(2) { i ->
                    encoder.add { target ->
                        Canvas(target).drawBitmap(bitmap, 0f, 0f, null)
                        if (i == 1) target.setPixel(0, 0, target.getPixel(0, 0) xor 0x00404040 or 0x20000000)
                    }
                }
                encoder.finish()
            }
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
