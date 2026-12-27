package app.igstickers.publish

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.igstickers.App
import app.igstickers.BuildConfig
import app.igstickers.data.Project
import app.igstickers.data.Publication
import app.igstickers.data.ServedMeta
import app.igstickers.instagram.InstagramClient
import app.igstickers.instagram.InstagramError
import app.igstickers.instagram.PublishJournal
import app.igstickers.instagram.PublishStage
import app.igstickers.instagram.Session
import app.igstickers.instagram.StickerPublisher
import app.igstickers.instagram.UncertainResultException
import app.igstickers.media.WebpInspection
import app.igstickers.media.WebpReader
import app.igstickers.render.Exporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

sealed interface PublishStatus {
    data object Uploading : PublishStatus
    data object Saving : PublishStatus
    data object Checking : PublishStatus
    data object Done : PublishStatus
    data class Failed(val reason: Reason, val detail: String = "") : PublishStatus

    enum class Reason { OFFLINE, UNCERTAIN, SESSION, CHECK_REQUIRED, SLOW_DOWN, TOO_LARGE, REJECTED, CHANGED, MISSING, LOCAL }

    val isRunning get() = this is Uploading || this is Saving || this is Checking
}

/** Punto único para subir. Solo se llama desde el botón con el que se confirma en el teléfono. */
class Publishing(private val context: Context) {
    private val state = MutableStateFlow<Map<String, PublishStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, PublishStatus>> = state

    fun report(projectId: String, status: PublishStatus) = state.update { it + (projectId to status) }
    fun clear(projectId: String) = state.update { it - projectId }

    /** Se identifica por el contenido exportado: editar después no cambia lo que se confirmó. */
    fun start(project: Project) {
        val export = checkNotNull(project.export)
        report(project.id, PublishStatus.Uploading)
        val work = OneTimeWorkRequestBuilder<PublishWorker>()
            .setInputData(workDataOf(PublishWorker.PROJECT to project.id, PublishWorker.SHA to export.sha256))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        // KEEP: tocar dos veces el botón no crea dos subidas.
        WorkManager.getInstance(context).enqueueUniqueWork("sticker-${project.id}", ExistingWorkPolicy.KEEP, work)
    }
}

/** Termina la subida aunque se cambie de app. Si el sistema la interrumpe, continúa donde indica el diario. */
class PublishWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as App
    private val id = checkNotNull(inputData.getString(PROJECT))
    private val sha = checkNotNull(inputData.getString(SHA))

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val present = run()
            app.publishing.report(id, if (present) PublishStatus.Done else PublishStatus.Failed(PublishStatus.Reason.MISSING))
        } catch (e: CancellationException) {
            throw e
        } catch (e: UncertainResultException) {
            fail(PublishStatus.Reason.UNCERTAIN)
        } catch (e: InstagramError) {
            if (e is InstagramError.SessionExpired) app.account.expire()
            fail(
                when (e) {
                    is InstagramError.Offline -> PublishStatus.Reason.OFFLINE
                    is InstagramError.SessionExpired -> PublishStatus.Reason.SESSION
                    is InstagramError.CheckRequired -> PublishStatus.Reason.CHECK_REQUIRED
                    is InstagramError.SlowDown -> PublishStatus.Reason.SLOW_DOWN
                    is InstagramError.TooLarge -> PublishStatus.Reason.TOO_LARGE
                    is InstagramError.Rejected -> PublishStatus.Reason.REJECTED
                    is InstagramError.Changed -> PublishStatus.Reason.CHANGED
                },
                e.detail,
            )
        } catch (e: Exception) {
            fail(PublishStatus.Reason.LOCAL, e.javaClass.simpleName)
        }
        // Nunca Result.retry(): repetir una subida es decisión de quien la confirmó.
        Result.success()
    }

    private fun fail(reason: PublishStatus.Reason, detail: String = "") {
        android.util.Log.w("IGStickers", "Subida sin completar: $reason $detail")
        app.publishing.report(id, PublishStatus.Failed(reason, detail))
    }

    /** Devuelve `false` si la creación ya se había añadido antes y ha dejado de verse en la colección. */
    private fun run(): Boolean {
        val project = app.store.find(id) ?: return true
        val (session, client) = app.account.client() ?: throw InstagramError.SessionExpired("sin sesión")
        val bytes = app.store.exportFile(project).readBytes()
        check(Exporter.sha256(bytes) == sha) { "la exportación cambió" }

        val fresh = project.publications.none { it.sha256 == sha && it.account == session.username }
        if (fresh) save(project, session, client, bytes)
        return verify(client, bytes, session.username) || fresh
    }

    private fun save(project: Project, session: Session, client: InstagramClient, bytes: ByteArray) {
        val publisher = StickerPublisher(client, session.userId, ::persist, matches = { Likeness.same(bytes, it) })
        val variants = if (project.isAnimated) listOf({ allowed(bytes) }) else listOf({ allowed(bytes) }, { allowed(Exporter.asTwoFrames(bytes)) })
        val journal = publisher.publish(variants, project.journal?.takeIf { project.journalSha256 == sha })
        app.store.update(id) {
            it.copy(
                journal = null, journalSha256 = null,
                publications = it.publications + Publication(sha, session.username, checkNotNull(journal.stickerId), System.currentTimeMillis()),
            )
        }
    }

    /** Durante las pruebas automáticas del editor, un toque perdido no puede acabar en la cuenta. */
    private fun allowed(bytes: ByteArray): ByteArray {
        check(!BuildConfig.DEBUG || !File(app.filesDir, "pruebas/sin-subidas").exists()) { "subidas bloqueadas en pruebas" }
        return bytes
    }

    private fun persist(journal: PublishJournal) {
        app.store.update(id) { it.copy(journal = journal, journalSha256 = sha) }
        app.publishing.report(id, if (journal.stage == PublishStage.PREPARED) PublishStatus.Uploading else PublishStatus.Saving)
    }

    /** Descarga lo que sirve Instagram y lo mide. Que falle no deshace lo guardado: queda sin comprobar. */
    private fun verify(client: InstagramClient, bytes: ByteArray, account: String): Boolean {
        app.publishing.report(id, PublishStatus.Checking)
        val sticker = app.store.find(id)?.publications?.lastOrNull { it.sha256 == sha && it.account == account }?.stickerId ?: return true
        try {
            var found = client.collection().firstOrNull { it.id == sticker }
            repeat(3) {
                if (found == null) {
                    Thread.sleep(2_500)
                    found = client.collection().firstOrNull { it.id == sticker }
                }
            }
            val served = client.download((found ?: return false).url)
            val meta = if (Likeness.isWebp(served)) WebpInspection.of(served).let {
                ServedMeta(it.frameCount, it.distinctFrames, it.durationMs, it.sizeBytes, Likeness.same(bytes, served))
            } else {
                ServedMeta(1, 1, 0, served.size, Likeness.same(bytes, served))
            }
            android.util.Log.i("IGStickers", "servido $meta alfa=${Likeness.hasTransparency(served)}")
            app.store.update(id) { project ->
                project.copy(publications = project.publications.map { if (it.stickerId == sticker) it.copy(served = meta) else it })
            }
        } catch (e: InstagramError) {
            android.util.Log.w("IGStickers", "Guardado, sin comprobar: ${e.detail}")
        }
        return true
    }

    companion object {
        const val PROJECT = "proyecto"
        const val SHA = "sha256"
    }
}

/** Reconoce un sticker propio después de que Instagram lo haya recomprimido. */
object Likeness {
    fun isWebp(bytes: ByteArray) =
        bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP"

    fun same(mine: ByteArray, served: ByteArray): Boolean = try {
        val a = sample(mine)
        val b = sample(served)
        // Un sticker fijo puede volver con uno o dos fotogramas; uno animado debe conservarlos casi todos.
        val sameLength = if (a.durationMs == 0) b.frames <= 2 else abs(a.durationMs - b.durationMs) <= a.durationMs / 10 + 60 && b.frames > 1
        sameLength && a.shots.zip(b.shots).all { (x, y) -> difference(x, y) < 14 }
    } catch (_: Exception) {
        false
    }

    fun hasTransparency(bytes: ByteArray) = runCatching {
        if (isWebp(bytes)) WebpInspection.of(bytes).hasTransparency
        else app.igstickers.media.StillSource.hasTransparency(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }.getOrDefault(false)

    private class Sample(val frames: Int, val durationMs: Int, val shots: List<Bitmap>)

    /** Tres momentos de la animación reducidos a 24 × 24. */
    private fun sample(bytes: ByteArray): Sample {
        if (!isWebp(bytes)) return Sample(1, 0, listOf(shrink(checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)))))
        return WebpReader(bytes).use { reader ->
            val total = if (reader.frameCount == 1) 0 else reader.durationsMs.sum()
            val marks = if (total == 0) listOf(0) else listOf(0, total / 3, total * 2 / 3)
            val canvas = Bitmap.createBitmap(reader.width, reader.height, Bitmap.Config.ARGB_8888)
            val shots = ArrayList<Bitmap>()
            var start = 0
            for (duration in reader.durationsMs) {
                if (!reader.next(canvas)) break
                while (shots.size < marks.size && marks[shots.size] < start + maxOf(1, duration)) shots += shrink(canvas)
                start += duration
            }
            Sample(reader.frameCount, total, shots)
        }
    }

    private fun shrink(bitmap: Bitmap): Bitmap {
        val source = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val reduced = app.igstickers.render.StickerPainter.reduce(source, 24)
        return Bitmap.createScaledBitmap(reduced, 24, 24, true).let { if (it === bitmap) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    }

    private fun difference(a: Bitmap, b: Bitmap): Int {
        var sum = 0
        for (y in 0 until 24) for (x in 0 until 24) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            val alpha = (p ushr 24) * (q ushr 24) / 255
            sum += abs((p ushr 24) - (q ushr 24))
            if (alpha > 40) {
                sum += (abs((p shr 16 and 0xff) - (q shr 16 and 0xff)) + abs((p shr 8 and 0xff) - (q shr 8 and 0xff)) +
                    abs((p and 0xff) - (q and 0xff))) / 3
            }
        }
        return sum / (24 * 24)
    }
}
