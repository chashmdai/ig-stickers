package app.igstickers

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.igstickers.data.Look
import app.igstickers.instagram.InstagramError
import app.igstickers.media.WebpInspection
import app.igstickers.publish.PublishStatus
import app.igstickers.render.Exporter

/** Diagnóstico de solo lectura. Escribe estados y medidas, nunca cuentas, URL ni credenciales. */
class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("tema")?.let { theme ->
            // Solo cambia esta app; el ajuste del teléfono no se toca.
            context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
                when (theme) { "claro" -> UiModeManager.MODE_NIGHT_NO; "oscuro" -> UiModeManager.MODE_NIGHT_YES; else -> UiModeManager.MODE_NIGHT_AUTO },
            )
            return
        }
        intent.getStringExtra("fallo")?.let { reason ->
            val host = context.applicationContext as App
            val id = host.store.projects.value.first().id
            host.publishing.report(id, PublishStatus.Failed(PublishStatus.Reason.valueOf(reason), "HTTP 400 (simulado)"))
            return
        }
        val pending = goAsync()
        Thread {
            if (intent.getBooleanExtra("exportar", false)) {
                export(context.applicationContext as App)
                pending.finish()
                return@Thread
            }
            val client = (context.applicationContext as App).account.client()?.second
            if (client == null) Log.i(TAG, "sin sesión") else {
                step("cuenta") { "aceptada (${client.username().length} caracteres)" }
                step("colección") {
                    val stickers = client.collection()
                    stickers.take(3).forEachIndexed { i, sticker ->
                        step("servido $i") { WebpInspection.of(client.download(sticker.url)).toString() }
                    }
                    "${stickers.size} stickers, ${stickers.count { it.animated }} animados"
                }
            }
            pending.finish()
        }.start()
    }

    /** Exporta la creación más reciente en el teléfono y la mide. No usa la red. */
    private fun export(host: App) {
        val project = host.store.projects.value.firstOrNull() ?: return
        step("exportación ${project.source.kind}") {
            val started = System.nanoTime()
            val result = Exporter(host.store).export(project, null, { false }, {})
            val ms = (System.nanoTime() - started) / 1_000_000
            "$ms ms ${result.export?.copy(look = Look())} ${WebpInspection.of(host.store.exportFile(result).readBytes())} id=${project.id}"
        }
    }

    private fun step(name: String, block: () -> String) = try {
        Log.i(TAG, "$name: ${block()}")
    } catch (e: InstagramError) {
        Log.i(TAG, "$name: ${e.javaClass.simpleName} ${e.detail}")
    } catch (e: Exception) {
        Log.i(TAG, "$name: ${e.javaClass.simpleName} ${e.message}")
    }

    private companion object {
        const val TAG = "IGStickersSonda"
    }
}
