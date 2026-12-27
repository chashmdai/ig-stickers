package app.igstickers.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.igstickers.App
import app.igstickers.data.Fill
import app.igstickers.data.Framing
import app.igstickers.data.Importer
import app.igstickers.data.Look
import app.igstickers.data.Project
import app.igstickers.media.AudioEnvelope
import app.igstickers.media.FramePlan
import app.igstickers.media.SourceInfo
import app.igstickers.media.SourceKind
import app.igstickers.media.StillSource
import app.igstickers.render.Exporter
import app.igstickers.render.Geometry
import app.igstickers.render.Layer
import app.igstickers.render.StickerPainter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Una creación abierta en el editor. Cada cambio se guarda solo; no hay nada que «guardar». */
class EditorSession(private val app: App, initial: Project, private val scope: CoroutineScope) {
    val id = initial.id
    var project by mutableStateOf(initial)
        private set
    val look get() = project.look
    val kind = initial.source.kind
    val isAnimated = kind != SourceKind.STILL
    val isAudio = kind == SourceKind.AUDIO

    private val file = app.store.sourceFile(initial)
    private var info: SourceInfo? = null
    /** Imagen fija que se encuadra: la foto, o la portada del audio. */
    var picture by mutableStateOf<Bitmap?>(null)
        private set
    var wave by mutableStateOf<AudioEnvelope?>(null)
        private set
    var clip by mutableStateOf<ClipFrames?>(null)
        private set
    val thumbs = if (kind == SourceKind.VIDEO || kind == SourceKind.ANIMATED_IMAGE) Thumbs(scope, file, kind, initial.source.durationUs) else null
    var playback by mutableStateOf<Playback?>(null)
        private set
    var colors by mutableStateOf<List<Int>>(emptyList())
        private set
    var broken by mutableStateOf(false)
        private set
    private var poster: Bitmap? by mutableStateOf(null)

    /** Fotograma que se inspecciona al arrastrar un tirador; mientras exista, sustituye a la reproducción. */
    var scrub by mutableStateOf<Bitmap?>(null)
        private set
    private var scrubJob: Job? = null
    private var scrubWanted = -1L

    /** Muestra el último fotograma superpuesto al primero. */
    var comparing by mutableStateOf(false)
    /** Hay un dedo ajustando el encuadre. */
    var adjusting by mutableStateOf(false)
    var listening by mutableStateOf(false)
        private set
    private var player: MediaPlayer? = null
    private var saving: Job? = null

    val pictureSize: Pair<Int, Int>? get() = project.picture?.let { it.width to it.height }

    private val backdrop by derivedStateOf {
        if (look.fill == Fill.BLUR) poster?.let(StickerPainter::backdrop) else null
    }
    val painter by derivedStateOf { StickerPainter(look, wave, backdrop) }

    /** El fondo solo importa si se ve: hay huecos, o la propia imagen tiene transparencia. */
    val fillMatters by derivedStateOf {
        val source = project.picture
        source == null || source.hasAlpha || !Geometry.covers(look.framing, source.width, source.height)
    }

    init {
        scope.launch { open() }
    }

    private suspend fun open() {
        try {
            when (kind) {
                SourceKind.STILL -> {
                    val bitmap = withContext(Dispatchers.IO) { screenCopy(StillSource(file).bitmap) }
                    picture = bitmap
                    ready(bitmap)
                }
                SourceKind.AUDIO -> {
                    loadCover()
                    wave = withContext(Dispatchers.IO) { AudioEnvelope.read(file) { !isActive } }
                    info = SourceInfo(kind, 0, 0, project.source.durationUs, 0f, false)
                    playback = Playback(null)
                    replan(keepTime = false)
                    saveThumb()
                }
                else -> {
                    val source = withContext(Dispatchers.IO) { Importer.open(file, kind) }
                    info = source.info
                    val frames = ClipFrames(scope, source)
                    clip = frames
                    playback = Playback(frames)
                    replan(keepTime = false)
                    val first = playback!!.plan.sourceTimeUs(0)
                    while (!frames.has(first)) {
                        if (frames.failed > 0) throw java.io.IOException("no se pudo leer el tramo")
                        delay(16)
                    }
                    withContext(Dispatchers.Default) { frames.decode(first)?.copy(Bitmap.Config.ARGB_8888, false) }?.let { ready(it) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("IGStickers", "No se pudo abrir la creación: ${e.javaClass.simpleName}")
            broken = true
        }
    }

    private suspend fun loadCover() {
        val cover = app.store.coverFile(project)
        val bitmap = cover?.let { withContext(Dispatchers.IO) { screenCopy(StillSource(it).bitmap) } }
        picture = bitmap
        if (bitmap != null) ready(bitmap)
    }

    /** Copia con mipmaps a una resolución que ninguna pantalla puede distinguir de la original. */
    private fun screenCopy(bitmap: Bitmap): Bitmap {
        val short = minOf(bitmap.width, bitmap.height)
        val sized = if (short <= 2160) bitmap else {
            val k = 2160f / short
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * k).toInt(), (bitmap.height * k).toInt(), true)
        }
        return sized.apply { setHasMipMap(true) }
    }

    private suspend fun ready(bitmap: Bitmap) {
        poster = bitmap
        colors = withContext(Dispatchers.Default) { ImageColors.pick(bitmap) }
        saveThumb()
    }

    // ---------- Cambios ----------

    fun change(transform: (Look) -> Look) {
        val before = look
        val after = transform(before)
        if (after == before) return
        project = project.copy(look = after, updatedAt = System.currentTimeMillis())
        val timing = after.startUs != before.startUs || after.endUs != before.endUs || after.fps != before.fps ||
            after.loop != before.loop || after.blendMs != before.blendMs
        if (timing) replan(keepTime = true)
        scheduleSave()
    }

    private fun replan(keepTime: Boolean) {
        val info = info ?: return
        val plan = Exporter.planOf(info, look)
        playback?.load(plan, keepTime)
        clip?.request(plan.samplesUs, settleMs = if (keepTime) 90 else 0)
    }

    val stepUs: Long get() = info?.let { info ->
        info.frameTimesUs?.let { info.durationUs / it.size.coerceAtLeast(1) } ?: FramePlan.stepUs(info).coerceAtLeast(if (isAudio) 50_000 else 1)
    } ?: 33_333L

    /** Fluidez a elegir. Nunca más que la del propio video: solo pesaría más. */
    val offeredRates: List<Float> = if (kind != SourceKind.VIDEO) emptyList() else {
        val native = minOf(30f, initial.source.frameRate)
        (listOf(12f, 15f, 20f).filter { it < native - 1f } + native).takeLast(3)
    }

    val minLengthUs: Long get() = maxOf(2 * stepUs, (2_000_000 / look.fps).toLong())

    /** Mueve un extremo del tramo un fotograma del origen. */
    fun nudge(start: Boolean, direction: Int) = change { look ->
        if (start) look.copy(startUs = (look.startUs + direction * stepUs).coerceIn(0, look.endUs - minLengthUs))
        else look.copy(endUs = (look.endUs + direction * stepUs).coerceIn(look.startUs + minLengthUs, project.source.durationUs))
    }

    fun setTrim(startUs: Long, endUs: Long) = change { it.copy(startUs = startUs, endUs = endUs) }

    /** Enseña el fotograma de un instante mientras se arrastra: primero el más cercano y enseguida el exacto. */
    fun scrubTo(timeUs: Long?) {
        if (timeUs == null) {
            scrubWanted = -1
            scrubJob?.cancel()
            scrubJob = null
            scrub = null
            return
        }
        if (isAudio) return
        scrubWanted = timeUs
        if (scrubJob?.isActive == true) return
        scrubJob = scope.launch {
            var last = -1L
            withContext(Dispatchers.IO) { Importer.open(file, kind) }.use { source ->
                while (isActive && scrubWanted >= 0) {
                    val time = scrubWanted
                    if (time == last) {
                        delay(12)
                        continue
                    }
                    last = time
                    val near = clip?.nearest(time)
                    if (near != null && kotlin.math.abs(near - time) < 60_000) {
                        scrub = withContext(Dispatchers.Default) { clip?.decode(near) } ?: scrub
                    } else {
                        scrub = withContext(Dispatchers.IO) {
                            var frame: Bitmap? = null
                            runCatching {
                                source.readFrames(longArrayOf(time.coerceAtMost(project.source.durationUs - 1)), 480) { _, bitmap ->
                                    frame = bitmap.copy(Bitmap.Config.HARDWARE, false)
                                    false
                                }
                            }
                            frame
                        } ?: scrub
                    }
                }
            }
        }
    }

    suspend fun setCover(uri: Uri) {
        val updated = withContext(Dispatchers.IO) {
            flush()
            app.importer.importCover(project, uri)
        } ?: return
        project = updated
        loadCover()
    }

    fun removeCover() {
        project = project.copy(cover = null, coverRevision = project.coverRevision + 1, updatedAt = System.currentTimeMillis())
        picture = null
        poster = null
        change { it.copy(framing = Framing(), fill = if (it.fill == Fill.BLUR) Fill.COLOR else it.fill) }
        scheduleSave()
    }

    // ---------- Escuchar ----------

    fun toggleListening() {
        listening = !listening
        if (listening) {
            player = runCatching {
                MediaPlayer().apply {
                    setDataSource(file.path)
                    prepare()
                }
            }.getOrNull()
            if (player == null) listening = false
        } else {
            player?.release()
            player = null
        }
    }

    /** Mantiene el sonido pegado al bucle. El sticker no lo lleva: solo ayuda a elegir el fragmento. */
    fun syncSound(active: Boolean) {
        val player = player ?: return
        val playback = playback ?: return
        if (!active || !playback.playing) {
            if (player.isPlaying) player.pause()
            return
        }
        val target = (look.startUs / 1000 + playback.positionMs).toInt()
        if (!player.isPlaying) {
            player.seekTo(target)
            player.start()
        } else if (kotlin.math.abs(player.currentPosition - target) > 180) {
            player.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST)
        }
    }

    // ---------- Persistencia ----------

    private fun scheduleSave() {
        saving?.cancel()
        saving = scope.launch {
            delay(350)
            withContext(Dispatchers.IO) { flush() }
            saveThumb()
        }
    }

    /** Escribe el borrador ahora. Solo toca lo que edita esta pantalla. */
    fun flush() {
        val mine = project
        app.store.update(id) {
            it.copy(look = mine.look, cover = mine.cover, coverRevision = mine.coverRevision, updatedAt = mine.updatedAt)
        }
    }

    private suspend fun saveThumb() {
        val shot = playback?.shown
        val image = if (isAudio) picture else shot?.a ?: poster ?: return
        val snapshot = painter
        // En los audios, un momento con la onda a medio recorrer la representa mejor que el arranque vacío.
        val time = if (isAudio) look.startUs + (look.endUs - look.startUs) * 45 / 100 else shot?.timeUs ?: look.startUs
        withContext(Dispatchers.IO) {
            val soft = image?.let {
                val copy = if (it.isRecycled) return@withContext else it.copy(Bitmap.Config.ARGB_8888, false)
                StickerPainter.reduce(copy ?: return@withContext, (THUMB * look.framing.scale).toInt().coerceAtLeast(32))
            }
            val bitmap = Bitmap.createBitmap(THUMB, THUMB, Bitmap.Config.ARGB_8888)
            snapshot.draw(Canvas(bitmap), THUMB.toFloat(), Layer(soft, time))
            runCatching { app.store.saveThumb(project, bitmap) }
        }
    }

    /** La subida o la exportación cambiaron la ficha: se recoge sin perder lo que se esté editando. */
    fun absorb(stored: Project) {
        project = project.copy(
            export = stored.export, journal = stored.journal, journalSha256 = stored.journalSha256, publications = stored.publications,
        )
    }

    fun close() {
        flush()
        scrubTo(null)
        player?.release()
        player = null
        clip?.close()
    }

    private companion object {
        const val THUMB = 360
    }
}
