package app.igstickers.instagram

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Todo lo que Instagram puede cambiar sin avisar. Se actualiza en `assets/instagram_profile.json`
 * sin tocar el editor ni el resto de este módulo.
 */
@Serializable
data class InstagramProfile(
    val revision: String,
    val appId: String,
    val appVersion: String,
    val versionCode: String,
    val bloksVersion: String,
    val capabilities: String,
    val apiHost: String,
    val graphqlHost: String,
    val uploadHost: String,
    val saveSticker: Operation,
    val listStickers: Operation,
) {
    @Serializable
    data class Operation(val name: String, val docId: String, val root: String)

    companion object {
        fun load(context: Context): InstagramProfile =
            context.assets.open("instagram_profile.json").use { parse(it.readBytes().decodeToString()) }

        fun parse(text: String): InstagramProfile = Json { ignoreUnknownKeys = true }.decodeFromString(text)
    }
}
