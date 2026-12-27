package app.igstickers.instagram

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Un Instagram simulado que recuerda lo que se guarda, para comprobar que nunca aparecen duplicados. */
class StickerPublisherTest {
    private val server = MockWebServer()
    private val profile = InstagramProfile.parse(File("src/main/assets/instagram_profile.json").readText())
    private val session = Session("42", "prueba", "42%3Asecreto-de-prueba", "csrf", "mid")
    private val bytes = "RIFF-animado".encodeToByteArray()

    private val saved = mutableListOf<Pair<String, ByteArray>>()
    private val uploads = mutableListOf<RecordedRequest>()
    private var saves = 0
    private var listings = 0
    private var onSave: () -> MockResponse = ::save
    private var onList: () -> MockResponse = ::list
    private var onUpload: () -> MockResponse = { json("""{"media_id": 900}""") }
    private var clock = 1_000_000L
    private var journal: PublishJournal? = null
    private val history = mutableListOf<PublishStage>()

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()
    private val lost = { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }

    private fun save(): MockResponse {
        saved.add(0, "cutout_video_${saved.size + 1}" to uploads.last().body!!.toByteArray())
        return json("""{"data":{"1${'$'}xig_direct_configure_cutout_sticker(data:${'$'}data)":{"id":"${saved[0].first}"}}}""")
    }

    private fun list(): MockResponse {
        val edges = saved.joinToString(",") { (id, _) ->
            """{"node":{"id":"$id","static_info":null,"animated_info":{"gif":null,"webp":{"url":"https://cdn.test/$id"}}}}"""
        }
        return json(
            """{"data":{"xig_igd_stickers_query":{"sections":{"edges":[{"node":{"title":"Your Stickers",
               "1${'$'}stickers(after:${'$'}after)":{"edges":[$edges]}}}]}}}}""",
        )
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.startsWith("/messenger_gif/") -> { uploads += request; onUpload() }
                    path.startsWith("/cdn/") -> {
                        val file = saved.first { it.first == path.substringAfterLast('/') }.second
                        MockResponse.Builder().body(okio.Buffer().write(file)).build()
                    }
                    path == "/graphql_www" && "ConfigureCutout" in request.headers["X-FB-Friendly-Name"]!! -> { saves++; onSave() }
                    path == "/graphql_www" -> { listings++; onList() }
                    else -> json("""{"message":"ruta inesperada $path"}""", 404)
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun publisher(): StickerPublisher {
        val http = InstagramClient.defaultHttp().newBuilder().addInterceptor { chain ->
            val url = chain.request().url
            // Las URL del CDN son absolutas: se redirigen al servidor simulado.
            chain.proceed(
                if (url.host != "cdn.test") chain.request()
                else chain.request().newBuilder().url(server.url("/cdn${url.encodedPath}")).build(),
            )
        }.build()
        val client = InstagramClient(profile, session, http = http, device = "prueba", base = { server.url("/") })
        return StickerPublisher(
            client, session.userId, persist = { journal = it; history += it.stage },
            matches = { it.contentEquals(bytes) }, now = { clock }, sleep = { clock += it },
        )
    }

    @Test fun subeLosBytesSinTocarYGuardaUnaVez() {
        val result = publisher().publish(listOf { bytes }, null)
        assertEquals("cutout_video_1", result.stickerId)
        assertEquals(1, saves)
        assertArrayEquals(bytes, uploads.single().body!!.toByteArray())
        assertEquals("animated_image", uploads.single().headers["desired_upload_handler"])
        assertEquals(listOf(PublishStage.PREPARED, PublishStage.UPLOADED, PublishStage.SAVING, PublishStage.SAVED), history)
    }

    @Test fun repetirUnaSubidaTerminadaNoHaceNada() {
        val done = publisher().publish(listOf { bytes }, null)
        publisher().publish(listOf { bytes }, done)
        assertEquals(1, saves)
        assertEquals(1, uploads.size)
    }

    @Test fun siSePierdeLaRespuestaPeroSeGuardoLoReconoce() {
        onSave = { save(); lost() }
        val result = publisher().publish(listOf { bytes }, null)
        assertEquals("cutout_video_1", result.stickerId)
        assertEquals(1, saved.size)
        assertEquals(1, saves)
    }

    @Test fun sinRedTrasGuardarQuedaPendienteYAlVolverNoDuplica() {
        onSave = { save(); onList = lost; lost() }
        assertThrows(UncertainResultException::class.java) { publisher().publish(listOf { bytes }, null) }
        assertEquals(PublishStage.SAVING, journal!!.stage)

        onSave = ::save
        onList = ::list
        val result = publisher().publish(listOf { bytes }, journal)
        assertEquals("cutout_video_1", result.stickerId)
        assertEquals(1, saved.size)
        assertEquals(1, saves)
    }

    @Test fun siNoLlegoAGuardarseSePuedeReintentar() {
        onSave = lost
        assertThrows(InstagramError.Offline::class.java) { publisher().publish(listOf { bytes }, null) }
        assertEquals(PublishStage.PREPARED, journal!!.stage)
        onSave = ::save
        publisher().publish(listOf { bytes }, journal)
        assertEquals(1, saved.size)
    }

    @Test fun otroStickerNuevoNoSeConfundeConElPropio() {
        onSave = { saved.add(0, "cutout_video_ajeno" to "otro".encodeToByteArray()); lost() }
        assertThrows(InstagramError.Offline::class.java) { publisher().publish(listOf { bytes }, null) }
        assertEquals(PublishStage.PREPARED, journal!!.stage)
    }

    @Test fun unaRaizNulaConHttp200NoEsExito() {
        onSave = { json("""{"data":{"__typename":"Mutation"}}""") }
        assertThrows(InstagramError.Changed::class.java) { publisher().publish(listOf { bytes }, null) }
        assertEquals(PublishStage.PREPARED, journal!!.stage)
    }

    @Test fun siRechazaUnaVarianteUsaLaSiguienteUnaSolaVez() {
        val other = "RIFF-dos-fotogramas".encodeToByteArray()
        onUpload = { if (uploads.size == 1) json("""{"debug_info":{"type":"NoAnimado"}}""", 400) else json("""{"media_id": 901}""") }
        val result = publisher().publish(listOf({ bytes }, { other }), null)
        assertEquals(1, result.variant)
        assertEquals(1, saves)
        assertArrayEquals(other, saved.single().second)
    }

    @Test fun unCorteDeRedNoCambiaDeVariante() {
        onUpload = lost
        assertThrows(InstagramError.Offline::class.java) { publisher().publish(listOf({ bytes }, { bytes }), null) }
        assertEquals(0, journal!!.variant)
        assertEquals(1, uploads.size)
    }

    @Test fun distingueLosMotivosDeRechazo() {
        fun failure(code: Int, body: String): Throwable {
            onUpload = { json(body, code) }
            return runCatching { publisher().publish(listOf { bytes }, null) }.exceptionOrNull()!!
        }
        assertTrue(failure(403, """{"message":"login_required"}""") is InstagramError.SessionExpired)
        assertTrue(failure(400, """{"message":"challenge_required"}""") is InstagramError.CheckRequired)
        assertTrue(failure(429, "{}") is InstagramError.SlowDown)
        assertTrue(failure(413, "") is InstagramError.TooLarge)
        assertTrue(failure(400, """{"debug_info":{"type":"X","message":"File too large"}}""") is InstagramError.TooLarge)
        assertEquals(0, saves)
    }

    @Test fun losErroresNoRevelanLaSesion() {
        onUpload = { json("""{"message":"algo falló"}""", 500) }
        val error = runCatching { publisher().publish(listOf { bytes }, null) }.exceptionOrNull()!!
        assertFalse("secreto" in error.toString())
        assertFalse("secreto" in session.toString())
    }
}
