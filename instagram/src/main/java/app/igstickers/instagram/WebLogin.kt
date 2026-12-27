package app.igstickers.instagram

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Inicio de sesión en la página real de instagram.com, dentro de la app.
 *
 * La contraseña y los códigos se escriben en esa página: la app no los lee, no inyecta código en ella
 * y solo recoge la cookie de sesión cuando Instagram la entrega.
 */
class WebLogin(
    private val onPage: (host: String, loading: Boolean) -> Unit,
    private val onSession: (Session) -> Unit,
    private val onNetworkError: () -> Unit,
) {
    private var delivered = false

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context): WebView = WebView(context).apply {
        // Sin altura definida, 100vh vale 0 y la página de Instagram se queda en blanco.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.isForMainFrame && !isTrusted(request.url)

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) =
                onPage(Uri.parse(url).host.orEmpty(), true)

            override fun onPageFinished(view: WebView, url: String) {
                onPage(Uri.parse(url).host.orEmpty(), false)
                collect(url)
            }

            // La web de Instagram cambia de pantalla sin recargar.
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = collect(url)

            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame) onNetworkError()
            }
        }
        loadUrl(LOGIN_URL)
    }

    /** Recoge la sesión si ya existe. Se puede llamar tantas veces como haga falta. */
    fun collect(url: String?) {
        // Durante una verificación de seguridad la cookie puede existir, pero el acceso aún no ha terminado.
        val path = url?.let(Uri::parse)?.path.orEmpty()
        if (delivered || PENDING.any { it in path }) return
        val cookies = CookieManager.getInstance().getCookie(COOKIE_URL).orEmpty().split(';').mapNotNull {
            val (name, value) = it.trim().split('=', limit = 2).takeIf { pair -> pair.size == 2 } ?: return@mapNotNull null
            name to value.trim('"')
        }.toMap()
        val sessionId = cookies["sessionid"]?.takeIf(String::isNotEmpty) ?: return
        val userId = cookies["ds_user_id"]?.takeIf(String::isNotEmpty) ?: return
        delivered = true
        onSession(
            Session(
                userId = userId,
                username = "",
                sessionId = Uri.decode(sessionId),
                csrfToken = cookies["csrftoken"].orEmpty(),
                machineId = cookies["mid"].orEmpty(),
            ),
        )
    }

    companion object {
        private const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
        private const val COOKIE_URL = "https://www.instagram.com/"
        private val PENDING = listOf("/challenge", "/checkpoint", "/two_factor", "/auth_platform", "/consent")
        private val TRUSTED = listOf("instagram.com", "facebook.com", "meta.com")

        fun isTrusted(url: Uri): Boolean {
            val host = url.host?.lowercase() ?: return false
            return url.scheme == "https" && TRUSTED.any { host == it || host.endsWith(".$it") }
        }

        /** El WebView no debe conservar nada: la única copia de la sesión es la cifrada. */
        fun forget() {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
    }
}
