package app.igstickers

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.SystemClock
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.igstickers.instagram.Session
import app.igstickers.instagram.SessionVault
import app.igstickers.ui.LoginActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PrivacyOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val host = instrumentation.targetContext

    /** Usa un nombre propio: la sesión real no se lee ni se modifica. */
    @Test fun laSesionSeGuardaCifradaYSeBorraDelTodo() {
        val vault = SessionVault(host, "prueba")
        val file = File(host.noBackupFilesDir, "prueba.bin")
        val session = Session("42", "alguien", "42%3Asecreto-inventado", "csrf-inventado", "mid")
        try {
            vault.save(session)
            val raw = file.readBytes().toString(Charsets.ISO_8859_1)
            for (secret in listOf("secreto-inventado", "csrf-inventado", "alguien")) assertFalse(secret in raw)
            assertEquals(session, SessionVault(host, "prueba").load())

            file.writeBytes(file.readBytes().also { it[20] = (it[20] + 1).toByte() })
            assertNull("una copia alterada no se acepta", vault.load())
        } finally {
            vault.clear()
        }
        assertFalse(file.exists())
        assertNull(vault.load())
    }

    @Test fun elInicioDeSesionNoSePuedeCapturar() {
        val activity = instrumentation.startActivitySync(
            Intent(host, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            SystemClock.sleep(1_500)
            val shot = instrumentation.uiAutomation.takeScreenshot()
            if (shot != null) {
                val seen = (0 until 40).map { shot.getPixel(shot.width / 2, shot.height * (it + 5) / 50) }.toSet()
                assertEquals("la captura debe salir en negro", setOf(Color.BLACK), seen)
            }
        } finally {
            activity.finish()
        }
    }

    @Test fun nadaDeLaAppEntraEnLasCopiasDeSeguridad() {
        assertEquals(0, host.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
