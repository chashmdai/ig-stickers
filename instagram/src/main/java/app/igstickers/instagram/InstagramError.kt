package app.igstickers.instagram

import java.io.IOException

/** Fallos que la app sabe explicar. [detail] es técnico y nunca contiene datos de la sesión. */
sealed class InstagramError(val detail: String, cause: Throwable? = null) : IOException(detail, cause) {
    class Offline(cause: Throwable) : InstagramError(cause.javaClass.simpleName, cause)
    class SessionExpired(detail: String) : InstagramError(detail)
    /** Instagram pide verificar algo en su app o en su web. La app se detiene y no lo intenta esquivar. */
    class CheckRequired(detail: String) : InstagramError(detail)
    class SlowDown(detail: String) : InstagramError(detail)
    class TooLarge(detail: String) : InstagramError(detail)
    class Rejected(detail: String) : InstagramError(detail)
    /** La respuesta no tiene la forma esperada: probablemente cambió la integración. */
    class Changed(detail: String) : InstagramError(detail)
}
