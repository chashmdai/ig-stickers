package app.igstickers.data

import app.igstickers.instagram.PublishJournal
import app.igstickers.media.LoopMode
import app.igstickers.media.SourceKind
import kotlinx.serialization.Serializable

/**
 * Encuadre independiente de la resolución. [scale] = 1 llena el cuadrado con el lado corto de la imagen;
 * los desplazamientos son fracciones del lado del cuadrado.
 */
@Serializable
data class Framing(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val rotation: Float = 0f)

@Serializable
enum class Fill { NONE, COLOR, BLUR }

@Serializable
enum class WaveStyle { PROGRESS, PULSE }

/** Todo lo que cambia el aspecto del sticker. Si dos valores son iguales, el archivo exportado también lo es. */
@Serializable
data class Look(
    val framing: Framing = Framing(),
    val fill: Fill = Fill.NONE,
    val fillColor: Int = 0xFFFFFFFF.toInt(),
    val startUs: Long = 0,
    val endUs: Long = 0,
    val fps: Float = 20f,
    val loop: LoopMode = LoopMode.DIRECT,
    val blendMs: Int = 300,
    val quality: Int = 78,
    val waveStyle: WaveStyle = WaveStyle.PROGRESS,
    val waveColor: Int = 0xFFFFFFFF.toInt(),
)

@Serializable
data class SourceMeta(
    val fileName: String,
    val kind: SourceKind,
    val width: Int,
    val height: Int,
    val durationUs: Long = 0,
    val frameRate: Float = 0f,
    val hasAlpha: Boolean = false,
)

/** Medidas del archivo exportado, obtenidas al volver a decodificarlo. */
@Serializable
data class ExportMeta(
    val look: Look,
    val coverRevision: Int,
    val sha256: String,
    val sizeBytes: Int,
    val frames: Int,
    val distinctFrames: Int,
    val durationMs: Int,
)

/** Resultado de comparar lo que sirve Instagram con lo que se subió. */
@Serializable
data class ServedMeta(val frames: Int, val distinctFrames: Int, val durationMs: Int, val sizeBytes: Int, val matches: Boolean)

@Serializable
data class Publication(
    val sha256: String,
    val account: String,
    val stickerId: String,
    val savedAt: Long,
    val served: ServedMeta? = null,
)

@Serializable
data class Project(
    val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val source: SourceMeta,
    /** Portada opcional de los audios. */
    val cover: SourceMeta? = null,
    val coverRevision: Int = 0,
    val look: Look = Look(),
    val export: ExportMeta? = null,
    val journal: PublishJournal? = null,
    val journalSha256: String? = null,
    val publications: List<Publication> = emptyList(),
) {
    val isAnimated get() = source.kind != SourceKind.STILL
    /** Imagen que se encuadra: la propia fuente o la portada del audio. */
    val picture: SourceMeta? get() = if (source.kind == SourceKind.AUDIO) cover else source
    val exportIsCurrent get() = export != null && export.look == look && export.coverRevision == coverRevision

    /** La publicación de esta misma versión, si existe. */
    fun publicationOf(sha256: String?) = publications.firstOrNull { it.sha256 == sha256 }
    val isPublished get() = exportIsCurrent && publicationOf(export?.sha256) != null
}
