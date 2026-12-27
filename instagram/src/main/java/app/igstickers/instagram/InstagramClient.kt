package app.igstickers.instagram

import android.os.Build
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Un sticker de «Tus stickers» tal como lo devuelve Instagram. */
data class RemoteSticker(val id: String, val url: String, val animated: Boolean, val createdAt: Long?)

/**
 * Cliente no oficial, limitado a lo imprescindible: identificar la cuenta, leer «Tus stickers»,
 * subir un archivo y guardarlo en esa colección. No envía mensajes ni publica en el perfil.
 *
 * La ruta de los animados es la verificada en subzeroid/instagrapi#3015: los bytes WebP se suben sin
 * recodificar a `messenger_gif` y después una mutación guarda el `media_id` resultante.
 */
class InstagramClient(
    private val profile: InstagramProfile,
    private val session: Session,
    private val locale: String = "es_ES",
    private val http: OkHttpClient = defaultHttp(),
    private val device: String = deviceDescription(),
    private val base: (host: String) -> HttpUrl = { "https://$it/".toHttpUrl() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val userAgent =
        "Instagram ${profile.appVersion} Android ($device; $locale; ${profile.versionCode})"

    private val authorization = buildJsonObject {
        put("ds_user_id", session.userId)
        put("sessionid", session.sessionId)
        put("should_use_header_over_cookies", true)
    }.toString().let { "Bearer IGT:2:" + Base64.getEncoder().encodeToString(it.encodeToByteArray()) }

    /** Comprueba que Instagram acepta la sesión y devuelve el nombre de usuario. */
    fun username(): String {
        val url = base(profile.apiHost).newBuilder()
            .addPathSegments("api/v1/accounts/current_user/").addQueryParameter("edit", "true").build()
        val body = call(request(url).get().build())
        val user = body["user"] as? JsonObject ?: throw InstagramError.Changed("current_user sin user")
        return user.text("username") ?: throw InstagramError.Changed("current_user sin username")
    }

    /** Primera página de «Tus stickers», con el más reciente entre ellos. */
    fun collection(): List<RemoteSticker> {
        val root = graphql(
            profile.listStickers,
            buildJsonObject {
                put("data", buildJsonObject {
                    put("sticker_types", buildJsonArray { add("CUTOUT_STICKER") })
                    put("request_surface", "direct_sticker")
                })
            },
        )
        val sections = (root["sections"] as? JsonObject)?.get("edges") as? JsonArray
            ?: throw InstagramError.Changed("colección sin sections")
        return sections.flatMap { section ->
            val node = (section as? JsonObject)?.get("node") as? JsonObject ?: return@flatMap emptyList()
            // El nombre canónico del campo lleva prefijo y argumentos: 1$stickers(after:$after).
            node.entries.filter { "stickers" in it.key }.flatMap { (_, value) ->
                ((value as? JsonObject)?.get("edges") as? JsonArray).orEmpty().mapNotNull(::stickerFrom)
            }
        }.distinctBy { it.id }
    }

    private fun stickerFrom(edge: JsonElement): RemoteSticker? {
        val node = (edge as? JsonObject)?.get("node") as? JsonObject ?: return null
        val id = node.text("id") ?: return null
        val animated = (node["animated_info"] as? JsonObject)?.let { info ->
            info.values.filterIsInstance<JsonObject>().firstNotNullOfOrNull { it.text("url") }
        }
        val still = (node["static_info"] as? JsonObject)?.let(::firstUrl)
        return RemoteSticker(id, animated ?: still ?: return null, animated != null, null)
    }

    private fun firstUrl(value: JsonElement): String? = when (value) {
        is JsonObject -> value.text("url") ?: value.text("uri") ?: value.values.firstNotNullOfOrNull(::firstUrl)
        is JsonArray -> value.firstNotNullOfOrNull(::firstUrl)
        else -> (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") }
    }

    /** Sube los bytes tal cual. Por sí solo no crea ningún sticker, así que repetirlo es inocuo. */
    fun upload(bytes: ByteArray, uploadId: String, mimeType: String = "image/webp"): String {
        val entity = "${uploadId}_0_${Random.nextLong(1_000_000_000, 9_999_999_999)}"
        val url = base(profile.uploadHost).newBuilder().addPathSegment("messenger_gif").addPathSegment(entity).build()
        val params = buildJsonObject {
            put("media_type", "-1")
            put("upload_id", uploadId)
            put("upload_engine_config_enum", "6")
            put("is_optimistic_upload", "false")
        }
        val request = Request.Builder().url(url)
            .header("authorization", authorization)
            .header("ig-intended-user-id", session.userId)
            .header("ig-u-ds-user-id", session.userId)
            .header("accept-language", locale.replace('_', '-'))
            .header("user-agent", userAgent)
            .header("x-fb-friendly-name", "undefined:media-upload")
            .header("x-fb-client-ip", "True")
            .header("x-fb-server-cluster", "True")
            .header("x-tigon-is-retry", "False")
            .apply { if (session.machineId.isNotEmpty()) header("x-mid", session.machineId) }
            .header("image_type", "FILE_ATTACHMENT")
            .header("render_as_sticker", "1")
            .header("desired_upload_handler", "animated_image")
            .header("offset", "0")
            .header("x-entity-length", bytes.size.toString())
            .header("x-entity-name", entity)
            .header("x-entity-type", mimeType)
            .header("x-instagram-rupload-params", params.toString())
            .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        return call(request).text("media_id") ?: throw InstagramError.Changed("subida sin media_id")
    }

    /** Guarda el archivo subido en «Tus stickers». Es el único paso que crea algo en la cuenta. */
    fun save(mediaId: String): String {
        val root = graphql(
            profile.saveSticker,
            buildJsonObject {
                put("data", buildJsonObject {
                    put("media_id", mediaId)
                    put("creation_flow_type", "riff")
                })
            },
        )
        return root.text("id") ?: throw InstagramError.Changed("sticker sin id")
    }

    /** Descarga el archivo que sirve Instagram. La URL es pública y no lleva credenciales. */
    fun download(url: String): ByteArray = execute(Request.Builder().url(url).get().build()) { code, body ->
        if (code != 200) throw InstagramError.Rejected("archivo servido HTTP $code")
        body
    }

    /** Cierra la sesión también en Instagram, no solo en el teléfono. */
    fun logout() {
        val url = base(profile.apiHost).newBuilder().addPathSegments("api/v1/accounts/logout/").build()
        val payload = buildJsonObject { put("_uuid", session.deviceId) }
        call(request(url).post(FormBody.Builder().add("signed_body", "SIGNATURE.$payload").build()).build())
    }

    private fun graphql(operation: InstagramProfile.Operation, variables: JsonObject): JsonObject {
        val url = base(profile.graphqlHost).newBuilder().addPathSegment("graphql_www").build()
        val form = FormBody.Builder()
            .add("method", "post").add("pretty", "false").add("format", "json")
            .add("server_timestamps", "true").add("locale", "user").add("purpose", "fetch")
            .add("fb_api_req_friendly_name", operation.name)
            .add("enable_canonical_naming", "true")
            .add("enable_canonical_variable_overrides", "true")
            .add("enable_canonical_naming_ambiguous_type_prefixing", "true")
            .add("client_doc_id", operation.docId)
            .add("variables", variables.toString())
            .build()
        val body = call(
            request(url).header("X-FB-Friendly-Name", operation.name).header("X-Client-Doc-Id", operation.docId)
                .post(form).build(),
        )
        (body["errors"] as? JsonArray)?.firstOrNull()?.let { error ->
            val item = error as? JsonObject
            throw InstagramError.Rejected("${operation.name}: ${item?.text("message") ?: "error sin mensaje"}")
        }
        // Una raíz nula con HTTP 200 significa que no se hizo nada.
        return (body["data"] as? JsonObject)?.entries?.firstOrNull { operation.root in it.key }?.value as? JsonObject
            ?: throw InstagramError.Changed("${operation.name}: respuesta sin ${operation.root}")
    }

    private fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url)
        .header("User-Agent", userAgent)
        .header("Authorization", authorization)
        .header("Accept-Language", "${locale.replace('_', '-')}, en-US")
        .header("IG-INTENDED-USER-ID", session.userId)
        .header("IG-U-DS-USER-ID", session.userId)
        .header("X-IG-App-ID", profile.appId)
        .header("X-IG-Capabilities", profile.capabilities)
        .header("X-IG-App-Locale", locale)
        .header("X-IG-Device-Locale", locale)
        .header("X-IG-Mapped-Locale", locale)
        .header("X-IG-Device-ID", session.deviceId)
        .header("X-IG-Family-Device-ID", session.familyDeviceId)
        .header("X-IG-Android-ID", session.androidId)
        .header("X-Bloks-Version-Id", profile.bloksVersion)
        .header("X-FB-Client-IP", "True")
        .header("X-FB-Server-Cluster", "True")
        .apply { if (session.machineId.isNotEmpty()) header("X-MID", session.machineId) }

    private fun call(request: Request): JsonObject = execute(request) { code, bytes ->
        val body = runCatching { json.parseToJsonElement(bytes.decodeToString()).jsonObject }.getOrNull()
        classify(request.url.encodedPath, code, body)
        body ?: throw InstagramError.Changed("${request.url.encodedPath}: HTTP $code sin JSON")
    }

    private fun classify(path: String, code: Int, body: JsonObject?) {
        val message = body?.text("message").orEmpty()
        val type = body?.text("error_type").orEmpty()
        val debug = (body?.get("debug_info") as? JsonObject)?.let { it.text("message") ?: it.text("type") }.orEmpty()
        val detail = listOf("HTTP $code", path.substringAfter("/api/v1/").trim('/').substringBefore('/'), type, message, debug)
            .filter(String::isNotBlank).joinToString(" · ").take(240)
        when {
            message == "login_required" || code == 401 -> throw InstagramError.SessionExpired(detail)
            message == "challenge_required" || message == "checkpoint_required" || message == "feedback_required" ||
                message == "consent_required" || type == "sentry_block" -> throw InstagramError.CheckRequired(detail)
            code == 429 || type == "rate_limit_error" || "wait a few minutes" in message -> throw InstagramError.SlowDown(detail)
            code == 413 || SIZE_HINTS.any { it in (message + debug).lowercase() } -> throw InstagramError.TooLarge(detail)
            code !in 200..299 || body?.text("status") == "fail" -> throw InstagramError.Rejected(detail)
        }
    }

    private fun <T> execute(request: Request, read: (Int, ByteArray) -> T): T {
        val (code, bytes) = try {
            http.newCall(request).execute().use { it.code to it.body.bytes() }
        } catch (e: IOException) {
            throw InstagramError.Offline(e)
        }
        return read(code, bytes)
    }

    companion object {
        private val SIZE_HINTS = listOf("too large", "too long", "file size", "exceeds", "maximum size")

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // Una mutación nunca se repite sola: decidirlo corresponde a StickerPublisher.
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()

        private fun deviceDescription(): String {
            val metrics = android.content.res.Resources.getSystem().displayMetrics
            val size = "${minOf(metrics.widthPixels, metrics.heightPixels)}x${maxOf(metrics.widthPixels, metrics.heightPixels)}"
            return "${Build.VERSION.SDK_INT}/${Build.VERSION.RELEASE}; ${metrics.densityDpi}dpi; $size; " +
                "${Build.MANUFACTURER}; ${Build.MODEL}; ${Build.DEVICE}; ${Build.HARDWARE}"
        }

        internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
        internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    }
}
