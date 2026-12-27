package app.igstickers

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.igstickers.ui.AccountSheet
import app.igstickers.ui.EditorScreen
import app.igstickers.ui.HomeScreen
import app.igstickers.ui.LocalPalette
import app.igstickers.ui.LoginActivity
import app.igstickers.ui.Phase
import app.igstickers.ui.PublishSheet
import app.igstickers.ui.QuietButton
import app.igstickers.ui.StickerTheme
import app.igstickers.ui.Type
import app.igstickers.ui.cachedThumb
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent { StickerTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onStop() {
        super.onStop()
        model.persist()
    }

    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { model.import(it, shared = true) }
        // Al recrear la actividad no debe importarse otra vez.
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun leaveEditor() {
        val back = model.cameFromShare
        model.goHome()
        if (back) finish()
    }

    private fun openInstagram() {
        val launch = packageManager.getLaunchIntentForPackage("com.instagram.android")
        startActivity(launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/direct/inbox/")))
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Composable
    private fun Root() {
        val palette = LocalPalette.current
        val projects by model.projects.collectAsStateWithLifecycle()
        val username by model.username.collectAsStateWithLifecycle()
        val statuses by model.statuses.collectAsStateWithLifecycle()
        val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) model.onLoggedIn()
        }
        val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { uri -> model.import(uri, false) } }
        val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> model.import(uri, false) } }
        fun signIn() = login.launch(Intent(this, LoginActivity::class.java))

        Box(Modifier.fillMaxSize().background(palette.background)) {
            SharedTransitionLayout {
                AnimatedContent(
                    model.session, contentKey = { it?.id }, label = "pantalla",
                    transitionSpec = { fadeIn(tween(220, 40)) togetherWith fadeOut(tween(140)) },
                ) { session ->
                    val scope = this
                    val shared: @Composable (String) -> Modifier = { id ->
                        Modifier.sharedElement(
                            rememberSharedContentState("sticker-$id"), scope,
                            boundsTransform = { _, _ -> spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow) },
                        )
                    }
                    if (session == null) {
                        HomeScreen(
                            projects, model::thumbFile, shared, username != null, model::open, model::duplicate, model::delete,
                            onPickMedia = { pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                            onPickFile = { pickFile.launch(arrayOf("audio/*", "image/*", "video/*", "application/ogg")) },
                            onAccount = { model.accountOpen = true },
                        )
                    } else {
                        BackHandler { leaveEditor() }
                        val placeholder = remember(session) { cachedThumb(model.thumbFile(session.project), session.project.updatedAt) }
                        EditorScreen(session, placeholder, shared(session.id), ::leaveEditor, model::saveToPhone, model::publish, model::report)
                    }
                }
            }
            Importing()
            Message()
        }

        val session = model.session
        val phase = model.phase
        if (session != null && phase != null) {
            // Con la subida en marcha, el estado real es el del trabajo en segundo plano.
            val live = if (phase is Phase.Working) statuses[session.id]?.let { Phase.Working(it) } ?: phase else phase
            PublishSheet(model, session.project, live, username, ::signIn, ::openInstagram)
        }
        if (model.accountOpen) {
            AccountSheet(username, BuildConfig.VERSION_NAME, model.signingOut, { model.accountOpen = false }, ::signIn, model::signOut)
        }
    }

    /** Solo aparece si la copia tarda: con una foto normal no llega a verse. */
    @Composable
    private fun Importing() {
        val palette = LocalPalette.current
        val progress = model.importing
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(progress != null) {
            if (progress != null) delay(250)
            visible = progress != null
        }
        AnimatedVisibility(visible && progress != null, enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier.fillMaxSize().background(palette.background).clickable(enabled = false) {}.padding(32.dp),
                Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Text("Abriendo el archivo", style = Type.heading)
                LinearProgressIndicator({ progress ?: 0f }, Modifier.fillMaxWidth(0.7f), color = palette.accent, trackColor = palette.raised, drawStopIndicator = {})
                QuietButton("Cancelar", onClick = model::cancelImport)
            }
        }
    }

    @Composable
    private fun Message() {
        val palette = LocalPalette.current
        val text = model.message
        var shown by remember { mutableStateOf("") }
        LaunchedEffect(text) {
            if (text == null) return@LaunchedEffect
            shown = text
            delay(2_500L + text.length * 45L)
            model.message = null
        }
        Box(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 92.dp), Alignment.BottomCenter) {
            AnimatedVisibility(text != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
                Text(
                    text ?: shown, style = Type.label, color = palette.background,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(palette.ink).clickable { model.message = null }
                        .padding(horizontal = 18.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}
