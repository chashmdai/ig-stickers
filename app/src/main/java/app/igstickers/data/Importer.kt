package app.igstickers.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import app.igstickers.media.AnimatedWebpSource
import app.igstickers.media.AudioEnvelope
import app.igstickers.media.FrameSource
import app.igstickers.media.GifSource
import app.igstickers.media.SourceInfo
import app.igstickers.media.SourceKind
import app.igstickers.media.StillSource
import app.igstickers.media.UnsupportedMediaException
import app.igstickers.media.VideoSource
import app.igstickers.media.WebpReader
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class NoSpaceException : IOException("sin espacio")

/** Copia el archivo elegido a la app y averigua qué es por su contenido, no por su nombre. */
class Importer(private val context: Context, private val store: ProjectStore) {
    fun import(uri: Uri, cancelled: () -> Boolean, progress: (Float) -> Unit): Project {
        val id = store.newId()
        val folder = store.folder(id).apply { mkdirs() }
        try {
            val file = copy(uri, folder, "original", cancelled, progress)
            val info = inspect(file, cancelled)
            val now = System.currentTimeMillis()
            val project = Project(
                id = id, createdAt = now, updatedAt = now, source = meta(file, info), look = initialLook(info),
            )
            store.save(project)
            return project
        } catch (e: Throwable) {
            folder.deleteRecursively()
            throw e
        }
    }

    fun importCover(project: Project, uri: Uri): Project? {
        val folder = store.folder(project.id)
        val file = copy(uri, folder, "portada-${project.coverRevision + 1}", { false }, {})
        val info = try {
            StillSource(file).info
        } catch (e: UnsupportedMediaException) {
            file.delete()
            throw e
        }
        return store.update(project.id) {
            it.copy(
                cover = meta(file, info), coverRevision = it.coverRevision + 1,
                look = it.look.copy(framing = Framing(), waveColor = 0xFFFFFFFF.toInt()),
            )
        }
    }

    private fun copy(uri: Uri, folder: File, name: String, cancelled: () -> Boolean, progress: (Float) -> Unit): File {
        val resolver = context.contentResolver
        var size = -1L
        var label = ""
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) size = it.getLong(0)
                    label = it.getString(1).orEmpty()
                }
            }
        }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri).orEmpty())
            ?: label.substringAfterLast('.', "")
        val safe = extension.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(5).ifEmpty { "bin" }
        val target = File(folder, "$name.$safe")
        if (size > 0 && folder.usableSpace < size + RESERVE_BYTES) throw NoSpaceException()
        val input = resolver.openInputStream(uri) ?: throw IOException("sin acceso")
        try {
            input.use { from ->
                target.outputStream().use { to ->
                    val buffer = ByteArray(1 shl 20)
                    var done = 0L
                    while (true) {
                        if (cancelled()) throw CancellationException()
                        val n = from.read(buffer)
                        if (n < 0) break
                        to.write(buffer, 0, n)
                        done += n
                        if (size > 0) progress((done.toFloat() / size).coerceAtMost(1f))
                    }
                }
            }
        } catch (e: IOException) {
            target.delete()
            throw if (folder.usableSpace < RESERVE_BYTES) NoSpaceException() else e
        }
        if (target.length() == 0L) throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
        return target
    }

    private fun meta(file: File, info: SourceInfo) = SourceMeta(
        file.name, info.kind, info.width, info.height, info.durationUs, info.frameRate, info.hasAlpha,
    )

    private fun initialLook(info: SourceInfo): Look {
        val whole = info.durationUs <= WHOLE_CLIP_US
        return Look(
            endUs = if (whole) info.durationUs else FIRST_CLIP_US,
            fps = if (info.kind == SourceKind.VIDEO) minOf(20f, info.frameRate) else 20f,
            fill = if (info.kind == SourceKind.AUDIO) Fill.COLOR else Fill.NONE,
            fillColor = if (info.kind == SourceKind.AUDIO) AUDIO_FILL else 0xFFFFFFFF.toInt(),
        )
    }

    companion object {
        private const val RESERVE_BYTES = 200L * 1024 * 1024
        private const val WHOLE_CLIP_US = 10_000_000L
        private const val FIRST_CLIP_US = 5_000_000L
        private const val AUDIO_FILL = 0xFF0C5A54.toInt()

        fun inspect(file: File, cancelled: () -> Boolean = { false }): SourceInfo = when (sniff(file)) {
            Format.GIF -> {
                val info = GifSource(file).use { it.info }
                if (info.frameTimesUs!!.size > 1) info else StillSource(file).info
            }
            Format.ANIMATED_WEBP -> AnimatedWebpSource(file).use { it.info }
            Format.IMAGE -> StillSource(file).info
            Format.OTHER -> try {
                VideoSource(file).use { source ->
                    // Abrir el contenedor no garantiza que haya códec: se decodifica un fotograma ahora, no al final.
                    source.readFrames(longArrayOf(0), 64) { _, _ -> true }
                    source.info
                }
            } catch (e: UnsupportedMediaException) {
                if (e.reason != UnsupportedMediaException.Reason.UNKNOWN_FORMAT) throw e
                try {
                    val audio = AudioEnvelope.read(file, cancelled)
                    SourceInfo(SourceKind.AUDIO, 0, 0, audio.durationUs, 0f, false)
                } catch (notAudio: UnsupportedMediaException) {
                    // Puede ser un formato de imagen que Android conoce y esta app no identifica por su cabecera.
                    if (notAudio.reason != UnsupportedMediaException.Reason.UNKNOWN_FORMAT) throw notAudio
                    try {
                        StillSource(file).info
                    } catch (_: UnsupportedMediaException) {
                        throw notAudio
                    }
                }
            }
        }

        fun open(file: File, kind: SourceKind): FrameSource = when (kind) {
            SourceKind.STILL -> StillSource(file)
            SourceKind.VIDEO -> VideoSource(file)
            SourceKind.ANIMATED_IMAGE -> if (sniff(file) == Format.GIF) GifSource(file) else AnimatedWebpSource(file)
            SourceKind.AUDIO -> error("El audio no tiene fotogramas")
        }

        private enum class Format { GIF, ANIMATED_WEBP, IMAGE, OTHER }

        private fun sniff(file: File): Format {
            val head = ByteArray(16)
            val read = file.inputStream().use { it.read(head) }
            if (read < 12) return Format.IMAGE
            fun ascii(from: Int, length: Int) = String(head, from, length, Charsets.ISO_8859_1)
            return when {
                ascii(0, 4) == "GIF8" -> Format.GIF
                ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" ->
                    if (runCatching { WebpReader(file.readBytes()).use { it.frameCount } }.getOrDefault(1) > 1) {
                        Format.ANIMATED_WEBP
                    } else {
                        Format.IMAGE
                    }
                head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> Format.IMAGE
                ascii(1, 3) == "PNG" || ascii(0, 2) == "BM" -> Format.IMAGE
                ascii(4, 4) == "ftyp" && ascii(8, 4) in HEIF_BRANDS -> Format.IMAGE
                else -> Format.OTHER
            }
        }

        private val HEIF_BRANDS = setOf("heic", "heix", "heim", "heis", "mif1", "avif", "avis", "hevc", "msf1")
    }
}
