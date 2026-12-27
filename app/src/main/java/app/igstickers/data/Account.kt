package app.igstickers.data

import android.content.Context
import app.igstickers.instagram.InstagramClient
import app.igstickers.instagram.InstagramError
import app.igstickers.instagram.InstagramProfile
import app.igstickers.instagram.Session
import app.igstickers.instagram.SessionVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** La cuenta conectada. El resto de la app solo conoce su nombre, nunca la sesión. */
class Account(context: Context) {
    private val vault = SessionVault(context)
    private val profile by lazy { InstagramProfile.load(context) }
    private val state = MutableStateFlow(vault.load()?.username)
    val username: StateFlow<String?> = state

    fun client(): Pair<Session, InstagramClient>? = vault.load()?.let { it to clientFor(it) }

    private fun clientFor(session: Session): InstagramClient {
        val locale = Locale.getDefault()
        return InstagramClient(profile, session, "${locale.language}_${locale.country.ifEmpty { "ES" }}")
    }

    /** Solo guarda la sesión si Instagram la acepta. */
    fun signIn(session: Session) {
        val confirmed = session.copy(username = clientFor(session).username())
        vault.save(confirmed)
        state.value = confirmed.username
    }

    /** Instagram la rechazó: conservarla solo provocaría más rechazos. */
    fun expire() {
        vault.clear()
        state.value = null
    }

    /** Olvida la sesión en el teléfono pase lo que pase. Devuelve si también se cerró en Instagram. */
    fun signOut(): Boolean {
        val closed = try {
            client()?.second?.logout()
            true
        } catch (_: InstagramError) {
            false
        }
        expire()
        return closed
    }
}
