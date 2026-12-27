package app.igstickers.instagram

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Session(
    val userId: String,
    val username: String,
    val sessionId: String,
    val csrfToken: String,
    val machineId: String,
    /** Identificadores aleatorios de esta instalación; no son los del teléfono ni los de otra app. */
    val deviceId: String = UUID.randomUUID().toString(),
    val familyDeviceId: String = UUID.randomUUID().toString(),
    val androidId: String = "android-" + UUID.randomUUID().toString().replace("-", "").take(16),
) {
    /** Evita que la sesión acabe en un registro o en un informe de error. */
    override fun toString() = "Session(@$username)"
}

/** Guarda la sesión cifrada con una clave que no puede salir del hardware seguro del teléfono. */
class SessionVault(context: Context, private val name: String = "sesion") {
    // noBackupFilesDir queda fuera de las copias en la nube y de la transferencia entre teléfonos.
    private val file = AtomicFile(File(context.noBackupFilesDir, "$name.bin"))
    private val alias = "$name-instagram"
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun load(): Session? = try {
        val raw = file.readFully()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(128, raw, 0, IV_BYTES))
        json.decodeFromString<Session>(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES).decodeToString())
    } catch (_: java.io.IOException) {
        null
    } catch (_: GeneralSecurityException) {
        clear()
        null
    } catch (_: IllegalArgumentException) {
        clear()
        null
    }

    @Synchronized
    fun save(session: Session) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: createKey())
        val sealed = cipher.iv + cipher.doFinal(json.encodeToString(Session.serializer(), session).encodeToByteArray())
        val stream = file.startWrite()
        try {
            stream.write(sealed)
            file.finishWrite(stream)
        } catch (e: java.io.IOException) {
            file.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
        runCatching { store().deleteEntry(alias) }
    }

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }
    private fun key() = store().getKey(alias, null) as? SecretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
