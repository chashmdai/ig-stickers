package app.igstickers.instagram

import kotlinx.serialization.Serializable

@Serializable
enum class PublishStage { PREPARED, UPLOADED, SAVING, SAVED }

/** Diario de una subida. Se guarda en disco antes de cada paso para saber qué pasó si se corta. */
@Serializable
data class PublishJournal(
    val uploadId: String,
    val accountId: String,
    val stage: PublishStage = PublishStage.PREPARED,
    /** Qué versión del archivo se está subiendo cuando hay más de una forma de enviarlo. */
    val variant: Int = 0,
    val mediaId: String? = null,
    /** Lo que ya había en la colección justo antes de guardar. */
    val knownIds: List<String> = emptyList(),
    val savingSince: Long = 0,
    val stickerId: String? = null,
)

/** Se pidió guardar el sticker y no se sabe si Instagram llegó a hacerlo. */
class UncertainResultException(cause: Throwable) : java.io.IOException("resultado sin confirmar", cause)

/**
 * Lleva un archivo a «Tus stickers» sin crear duplicados.
 *
 * Solo la petición de guardar crea algo. Si su respuesta se pierde, antes de repetirla se busca el sticker
 * en la colección: comparando lo que hay ahora con lo que había y, si hay algo nuevo, comparando el contenido.
 */
class StickerPublisher(
    private val client: InstagramClient,
    private val accountId: String,
    private val persist: (PublishJournal) -> Unit,
    /** Indica si los bytes que sirve Instagram corresponden al archivo que se estaba subiendo. */
    private val matches: (ByteArray) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    /**
     * [variants] son formas equivalentes de enviar el mismo sticker, por orden de preferencia. Se pasa a la
     * siguiente solo si Instagram rechaza la anterior y está comprobado que no llegó a guardarse.
     */
    fun publish(variants: List<() -> ByteArray>, previous: PublishJournal?): PublishJournal {
        var journal = previous
        while (true) {
            try {
                return publishOne(variants[(journal?.variant ?: 0).coerceAtMost(variants.lastIndex)], journal) { journal = it }
            } catch (rejected: InstagramError) {
                val current = journal
                val refused = rejected is InstagramError.Rejected || rejected is InstagramError.Changed
                if (!refused || current == null || current.variant >= variants.lastIndex) throw rejected
                journal = current.copy(stage = PublishStage.PREPARED, variant = current.variant + 1, uploadId = now().toString())
                    .also(persist)
            }
        }
    }

    private fun publishOne(
        bytes: () -> ByteArray, previous: PublishJournal?, onChange: (PublishJournal) -> Unit,
    ): PublishJournal {
        var journal = previous?.takeIf { it.accountId == accountId }
            ?: PublishJournal(uploadId = now().toString(), accountId = accountId).also(persist)
        onChange(journal)

        fun advance(next: PublishJournal) {
            journal = next
            onChange(next)
            persist(next)
        }

        if (journal.stage == PublishStage.SAVED) return journal
        if (journal.stage == PublishStage.SAVING) {
            advance(find(journal) ?: journal.copy(stage = PublishStage.PREPARED, uploadId = now().toString()))
            if (journal.stage == PublishStage.SAVED) return journal
        }
        if (journal.stage == PublishStage.PREPARED) {
            val mediaId = client.upload(bytes(), journal.uploadId)
            advance(journal.copy(stage = PublishStage.UPLOADED, mediaId = mediaId))
        }

        val known = client.collection().map { it.id }
        advance(journal.copy(stage = PublishStage.SAVING, knownIds = known, savingSince = now()))
        try {
            val id = client.save(checkNotNull(journal.mediaId))
            advance(journal.copy(stage = PublishStage.SAVED, stickerId = id))
        } catch (failure: InstagramError) {
            val found = find(journal, failure)
            if (found != null) {
                advance(found)
            } else {
                advance(journal.copy(stage = PublishStage.PREPARED, uploadId = now().toString()))
                throw failure
            }
        }
        return journal
    }

    /** Devuelve el diario completado si el sticker está en la colección, o `null` si con seguridad no está. */
    private fun find(journal: PublishJournal, failure: Throwable? = null): PublishJournal? {
        try {
            while (true) {
                val fresh = client.collection().filter { it.id !in journal.knownIds }
                fresh.firstOrNull { matches(client.download(it.url)) }?.let {
                    return journal.copy(stage = PublishStage.SAVED, stickerId = it.id)
                }
                // Una petición sin respuesta aún puede completarse en el servidor: se le da un margen.
                if (now() - journal.savingSince >= SETTLE_MS) return null
                sleep(POLL_MS)
            }
        } catch (e: InstagramError) {
            if (failure != null && failure !is InstagramError.Offline) e.addSuppressed(failure)
            throw UncertainResultException(e)
        }
    }

    private companion object {
        const val SETTLE_MS = 12_000L
        const val POLL_MS = 3_000L
    }
}
