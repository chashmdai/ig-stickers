package app.igstickers

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.igstickers.data.Look
import app.igstickers.data.NoSpaceException
import app.igstickers.data.Project
import app.igstickers.editor.EditorSession
import app.igstickers.media.UnsupportedMediaException
import app.igstickers.publish.PublishStatus
import app.igstickers.render.Exporter
import app.igstickers.ui.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class AppModel(application: Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as App
    val projects: StateFlow<List<Project>> = app.store.projects
    val username: StateFlow<String?> = app.account.username
    val statuses = app.publishing.statuses

    var session by mutableStateOf<EditorSession?>(null)
        private set
    private var sessionScope: CoroutineScope? = null
    var importing by mutableStateOf<Float?>(null)
        private set
    private var importJob: Job? = null
    var message by mutableStateOf<String?>(null)
    var accountOpen by mutableStateOf(false)
    var signingOut by mutableStateOf(false)
        private set
    /** Fase previa a la subida; una vez en marcha manda el estado de [statuses]. */
    var phase by mutableStateOf<Phase?>(null)
        private set
    private var exportJob: Job? = null
    /** Al terminar se vuelve a la galería desde la que se compartió. */
    var cameFromShare = saved["compartido"] ?: false
        private set

    init {
        // Si Android cerró el proceso, se vuelve a la creación que estaba abierta.
        saved.get<String>("abierta")?.let(app.store::find)?.let(::open)
        viewModelScope.launch { announceResults() }
        viewModelScope.launch {
            app.store.projects.collect { list -> session?.let { open -> list.firstOrNull { it.id == open.id }?.let(open::absorb) } }
        }
    }

    /** Si la hoja está cerrada cuando termina una subida, el resultado no puede pasar inadvertido. */
    private suspend fun announceResults() {
        var last = emptyMap<String, PublishStatus>()
        app.publishing.statuses.collect { now ->
            for ((id, status) in now) {
                val watching = phase != null && session?.id == id
                if (last[id]?.isRunning != true || status.isRunning || watching) continue
                message = if (status is PublishStatus.Done) "El sticker ya está en Tus stickers."
                else "No se pudo añadir el sticker. Ábrelo y toca Añadir a Instagram para ver el motivo."
            }
            last = now
        }
    }

    fun thumbFile(project: Project): File = app.store.thumbFile(project)
    fun exportFile(project: Project): File = app.store.exportFile(project)

    fun open(project: Project) {
        closeSession()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sessionScope = scope
        session = EditorSession(app, project, scope)
        saved["abierta"] = project.id
    }

    private fun closeSession() {
        session?.close()
        session = null
        // Lo pendiente de cerrar se lanza en ese ámbito: se cancela cuando termina, no antes.
        sessionScope?.let { scope -> viewModelScope.launch { kotlinx.coroutines.delay(2_000); scope.cancel() } }
        sessionScope = null
        saved["abierta"] = null
    }

    fun goHome() {
        closeSession()
        cameFromShare = false
        saved["compartido"] = false
    }

    fun persist() {
        session?.flush()
    }

    fun import(uri: Uri, shared: Boolean) {
        importJob?.cancel()
        dismissPublish()
        importJob = viewModelScope.launch {
            importing = 0f
            try {
                val project = withContext(Dispatchers.IO) { app.importer.import(uri, { !isActive }) { importing = it } }
                cameFromShare = shared
                saved["compartido"] = shared
                open(project)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            } finally {
                importing = null
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importing = null
    }

    fun report(e: Throwable) {
        android.util.Log.w("IGStickers", "Importación fallida: ${e.javaClass.simpleName} ${(e as? UnsupportedMediaException)?.reason ?: ""}")
        message = when {
            e is UnsupportedMediaException -> when (e.reason) {
                UnsupportedMediaException.Reason.UNKNOWN_FORMAT -> "Ese archivo no es una imagen, un video ni un audio que Android sepa abrir."
                UnsupportedMediaException.Reason.NO_CODEC -> "Este teléfono no tiene el códec necesario para ese archivo."
                UnsupportedMediaException.Reason.DAMAGED -> "El archivo está vacío o dañado."
                UnsupportedMediaException.Reason.TOO_LARGE -> "La imagen es demasiado grande para abrirla."
            }
            e is NoSpaceException -> "No queda espacio en el teléfono para importar ese archivo."
            e is SecurityException -> "La otra app no dio permiso para leer el archivo. Ábrelo desde aquí."
            else -> "No se pudo leer el archivo. Si está en la nube, descárgalo primero."
        }
    }

    fun duplicate(project: Project) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { app.store.duplicate(project.id) }
        } catch (_: IOException) {
            message = "No queda espacio para duplicar esta creación."
        }
    }

    fun delete(project: Project) = viewModelScope.launch(Dispatchers.IO) { app.store.delete(project.id) }

    // ---------- Exportar ----------

    /** Exporta si hace falta y ejecuta [then] con la creación actualizada. */
    private fun withExport(then: suspend (Project) -> Unit) {
        val session = session ?: return
        val previous = exportJob
        exportJob = viewModelScope.launch {
            previous?.cancelAndJoin()
            session.comparing = false
            val ready = withContext(Dispatchers.IO) {
                session.flush()
                checkNotNull(app.store.find(session.id))
            }
            if (ready.exportIsCurrent && app.store.exportFile(ready).exists()) {
                then(ready)
                return@launch
            }
            phase = Phase.Encoding(0f)
            try {
                val project = withContext(Dispatchers.Default) {
                    Exporter(app.store).export(ready, session.wave, { !isActive }) { p -> if (phase is Phase.Encoding) phase = Phase.Encoding(p) }
                }
                session.absorb(project)
                then(project)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("IGStickers", "Exportación fallida: ${e.javaClass.simpleName}")
                phase = Phase.EncodingFailed
            }
        }
    }

    fun saveToPhone() = withExport { project ->
        phase = null
        message = withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "sticker-${project.export!!.sha256.take(8)}.webp")
                put(MediaStore.Images.Media.MIME_TYPE, "image/webp")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IG Stickers")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            try {
                resolver.openOutputStream(checkNotNull(uri)).use { out -> app.store.exportFile(project).inputStream().use { it.copyTo(checkNotNull(out)) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                "Guardado en tu galería, álbum IG Stickers."
            } catch (e: Exception) {
                uri?.let { resolver.delete(it, null, null) }
                "No se pudo guardar en la galería."
            }
        }
    }

    // ---------- Publicar ----------

    /** Botón principal. Con la cuenta conectada, tocarlo es la confirmación. */
    fun publish() {
        val id = session?.id ?: return
        if (statuses.value[id]?.isRunning == true) {
            phase = Phase.Working(PublishStatus.Uploading)
            return
        }
        withExport { project ->
            val user = username.value
            when {
                user == null -> phase = Phase.NeedsAccount
                // Está en otra cuenta: el botón decía «Ya está en Instagram», así que hace falta confirmar esta.
                project.isPublished && project.publications.none { it.sha256 == project.export?.sha256 && it.account == user } ->
                    phase = Phase.Confirm(user)
                // Si ya se añadió, el mismo trabajo solo comprueba que sigue en la colección: no vuelve a subir nada.
                else -> send(project)
            }
        }
    }

    fun confirmPublish() = withExport(::send)

    /** La persona confirma que quiere añadirlo otra vez porque lo eliminó en Instagram. */
    fun publishAgain() = withExport { project ->
        val updated = withContext(Dispatchers.IO) {
            app.store.update(project.id) { stored ->
                stored.copy(publications = stored.publications.filterNot { it.sha256 == project.export?.sha256 && it.account == username.value })
            }
        }
        send(updated ?: project)
    }

    private fun send(project: Project) {
        app.publishing.start(project)
        phase = Phase.Working(PublishStatus.Uploading)
    }

    /** Tras iniciar sesión se pide confirmar: la cuenta puede no ser la que se esperaba. */
    fun onLoggedIn() {
        val user = username.value ?: return
        accountOpen = false
        if (phase != null) phase = Phase.Confirm(user)
    }

    /** Aplica un ajuste elegido por la persona y vuelve a pedir confirmación con el archivo nuevo. */
    fun adjustAndPrepare(change: (Look) -> Look) {
        session?.change(change)
        withExport { phase = username.value?.let { Phase.Confirm(it) } ?: Phase.NeedsAccount }
    }

    fun dismissPublish() {
        if (phase is Phase.Encoding) exportJob?.cancel()
        phase = null
        session?.id?.let { if (statuses.value[it]?.isRunning == false) app.publishing.clear(it) }
    }

    fun finishAndGoHome() {
        dismissPublish()
        goHome()
    }

    fun signOut() {
        if (signingOut) return
        signingOut = true
        viewModelScope.launch {
            val closed = withContext(Dispatchers.IO) { app.account.signOut() }
            signingOut = false
            accountOpen = false
            message = if (closed) "Sesión cerrada." else "Sesión borrada del teléfono. Sin respuesta de Instagram: puedes cerrarla también en su app, en Dónde iniciaste sesión."
        }
    }

    override fun onCleared() {
        session?.close()
    }
}
