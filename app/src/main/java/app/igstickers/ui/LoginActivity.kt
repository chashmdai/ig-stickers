package app.igstickers.ui

import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import app.igstickers.App
import app.igstickers.R
import app.igstickers.instagram.InstagramError
import app.igstickers.instagram.Session
import app.igstickers.instagram.WebLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Muestra la página de Instagram y nada más. La pantalla no se puede capturar ni grabar. */
class LoginActivity : ComponentActivity() {
    private var host by mutableStateOf("instagram.com")
    private var loading by mutableStateOf(true)
    private var status by mutableStateOf<Status>(Status.Page)
    private var web: WebView? = null

    private sealed interface Status {
        data object Page : Status
        data object Checking : Status
        data class Failed(val message: String) : Status
    }

    private val login = WebLogin(
        onPage = { newHost, isLoading -> host = newHost.removePrefix("www."); loading = isLoading },
        onSession = ::verify,
        onNetworkError = { status = Status.Failed("No hay conexión. Tu sticker sigue guardado en el teléfono.") },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        WebLogin.forget()
        setContent { StickerTheme { Screen() } }
        lifecycleScope.launch {
            // La web a veces termina de iniciar sesión sin avisar con una navegación.
            while (true) {
                delay(1_000)
                login.collect(web?.url)
            }
        }
    }

    private fun verify(session: Session) {
        status = Status.Checking
        lifecycleScope.launch {
            val account = (application as App).account
            val problem = withContext(Dispatchers.IO) {
                try {
                    account.signIn(session)
                    null
                } catch (e: InstagramError) {
                    e
                }
            }
            WebLogin.forget()
            if (problem == null) {
                setResult(RESULT_OK)
                finish()
            } else {
                android.util.Log.w("IGStickers", "Sesión no aceptada: ${problem.detail}")
                status = Status.Failed(explain(problem))
            }
        }
    }

    private fun explain(problem: InstagramError) = when (problem) {
        is InstagramError.Offline -> "Se perdió la conexión al comprobar la cuenta. Inténtalo de nuevo."
        is InstagramError.CheckRequired -> "Instagram pide una verificación. Complétala en la app oficial y vuelve aquí."
        is InstagramError.SlowDown -> "Instagram pide esperar unos minutos antes de volver a intentarlo."
        else -> "Instagram no aceptó esta sesión (${problem.detail})."
    }

    private fun retry() {
        status = Status.Page
        recreate()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        if (isFinishing) WebLogin.forget()
        super.onDestroy()
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        val palette = LocalPalette.current
        BackHandler(enabled = status == Status.Page) {
            if (web?.canGoBack() == true) web?.goBack() else finish()
        }
        Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 4.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                RoundIconButton(R.drawable.ic_cerrar, "Cancelar el inicio de sesión") { finish() }
                Column(Modifier.padding(start = 4.dp, top = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(host, style = Type.heading)
                    Text(
                        "IG Stickers es un cliente no oficial, ajeno a Instagram y a Meta. Escribes tu contraseña en su página; esta app no la guarda.",
                        style = Type.small, color = palette.muted,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                if (loading && status == Status.Page) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = palette.accent, trackColor = Color.Transparent)
                }
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView({ context -> login.create(context).also { web = it } }, Modifier.fillMaxSize())
                val current = status
                if (current != Status.Page) {
                    Column(
                        Modifier.fillMaxSize().background(palette.background).padding(32.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        when (current) {
                            Status.Checking -> Text("Comprobando la cuenta…", style = Type.heading)
                            is Status.Failed -> {
                                Text(current.message, textAlign = TextAlign.Center)
                                PrimaryButton("Volver a intentarlo", onClick = ::retry)
                            }
                            Status.Page -> Unit
                        }
                    }
                }
            }
        }
    }
}
