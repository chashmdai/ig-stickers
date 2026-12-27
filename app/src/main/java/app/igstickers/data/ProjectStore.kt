package app.igstickers.data

import android.graphics.Bitmap
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** Cada creación es una carpeta: original, ficha, miniatura y última exportación. */
class ProjectStore(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val state = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = state

    init {
        root.mkdirs()
        val loaded = root.listFiles().orEmpty().filter(File::isDirectory).mapNotNull { folder ->
            val project = read(folder)
            // Una importación que se cortó antes de escribir la ficha no deja nada que recuperar.
            if (project == null && !File(folder, META).exists()) folder.deleteRecursively()
            project
        }
        state.value = loaded.sortedByDescending(Project::updatedAt)
    }

    private fun read(folder: File): Project? = try {
        json.decodeFromString<Project>(AtomicFile(File(folder, META)).readFully().decodeToString())
            .takeIf { File(folder, it.source.fileName).exists() }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun newId(): String = UUID.randomUUID().toString()
    fun folder(id: String) = File(root, id)
    fun sourceFile(project: Project) = File(folder(project.id), project.source.fileName)
    fun coverFile(project: Project) = project.cover?.let { File(folder(project.id), it.fileName) }
    fun exportFile(project: Project) = File(folder(project.id), "sticker.webp")
    fun thumbFile(project: Project) = File(folder(project.id), "miniatura.webp")
    fun find(id: String) = state.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(project: Project) {
        val file = AtomicFile(File(folder(project.id).apply { mkdirs() }, META))
        val stream = file.startWrite()
        try {
            stream.write(json.encodeToString(Project.serializer(), project).encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
        state.value = (state.value.filter { it.id != project.id } + project).sortedByDescending(Project::updatedAt)
    }

    /** Cambia la ficha a partir de su última versión, para que el editor y la subida no se pisen. */
    @Synchronized
    fun update(id: String, change: (Project) -> Project): Project? = find(id)?.let(change)?.also(::save)

    fun saveThumb(project: Project, bitmap: Bitmap) {
        val target = thumbFile(project)
        val temporary = File(target.path + ".tmp")
        temporary.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
        temporary.renameTo(target)
    }

    @Synchronized
    fun delete(id: String) {
        state.value = state.value.filter { it.id != id }
        folder(id).deleteRecursively()
    }

    @Synchronized
    fun duplicate(id: String): Project? {
        val original = find(id) ?: return null
        val now = System.currentTimeMillis()
        val copy = original.copy(
            id = newId(), createdAt = now, updatedAt = now, export = null, journal = null, journalSha256 = null,
            publications = emptyList(),
        )
        try {
            folder(id).copyRecursively(folder(copy.id))
            File(folder(copy.id), "sticker.webp").delete()
        } catch (e: IOException) {
            folder(copy.id).deleteRecursively()
            throw e
        }
        save(copy)
        return copy
    }

    private companion object {
        const val META = "ficha.json"
    }
}
