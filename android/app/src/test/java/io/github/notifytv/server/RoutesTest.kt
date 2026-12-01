package io.github.notifytv.server

import io.github.notifytv.FakePresenter
import io.github.notifytv.FakeRegistry
import io.github.notifytv.fakeBitmap
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.NotificationIcon
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.security.PairingManager
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RoutesTest {
    private val presenter = FakePresenter()
    private val registry = FakeRegistry()
    private var settings = AppSettings(defaultDurationSeconds = 8)
    private val bitmap = fakeBitmap()
    private var fetched = mutableListOf<String>()
    private var failFetch = false
    private var decodeOk = true

    private val pairing = PairingManager(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        presenter = presenter,
        clients = registry,
        isPairingAllowed = { settings.allowPairing },
    )

    private val deps = ServerDeps(
        presenter = presenter,
        pairing = pairing,
        settings = { settings },
        deviceId = { "dev-1" },
        deviceName = { "Test TV" },
        appVersion = "9.9.9",
        decoder = { _, _ -> if (decodeOk) bitmap else null },
        fetcher = { url, _ ->
            fetched += url
            if (failFetch) error("boom")
            byteArrayOf(1, 2, 3)
        },
    )

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { notifyTvModule(deps) }
        block()
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private suspend fun HttpResponse.obj(): JsonObject = json(bodyAsText())

    private suspend fun HttpClient.pairAndGetToken(): String {
        val start = post("/api/v1/pair") {
            contentType(ContentType.Application.Json)
            setBody("""{"client_name":"Home Assistant"}""")
        }
        assertEquals(HttpStatusCode.Accepted, start.status)
        val requestId = start.obj()["request_id"]!!.jsonPrimitive.content
        val pin = presenter.prompts.last().pin
        val confirm = post("/api/v1/pair/confirm") {
            contentType(ContentType.Application.Json)
            setBody("""{"request_id":"$requestId","pin":"$pin"}""")
        }
        assertEquals(HttpStatusCode.OK, confirm.status)
        return confirm.obj()["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.notify(token: String?, body: String): HttpResponse = post("/api/v1/notify") {
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    @Test
    fun `info needs no auth`() = app {
        val r = client.get("/api/v1/info")
        assertEquals(HttpStatusCode.OK, r.status)
        val o = r.obj()
        assertEquals("dev-1", o["device_id"]!!.jsonPrimitive.content)
        assertEquals("Test TV", o["name"]!!.jsonPrimitive.content)
        assertEquals("9.9.9", o["app_version"]!!.jsonPrimitive.content)
        assertEquals(1, o["api_version"]!!.jsonPrimitive.int)
        assertEquals("true", o["pairing_enabled"]!!.jsonPrimitive.content)
    }

    @Test
    fun `pairing flow end to end and auth endpoint`() = app {
        val token = client.pairAndGetToken()
        assertTrue(token.startsWith("ntv_"))
        val r = client.get("/api/v1/auth") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.OK, r.status)
        val o = r.obj()
        assertEquals("Home Assistant", o["client_name"]!!.jsonPrimitive.content)
        assertEquals("dev-1", o["device_id"]!!.jsonPrimitive.content)
        assertNotNull(o["client_id"])
    }

    @Test
    fun `pair validation, disabled and rate limit`() = app {
        suspend fun pair(body: String) = client.post("/api/v1/pair") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.BadRequest, pair("{}").status)
        assertEquals(HttpStatusCode.BadRequest, pair("""{"client_name":""}""").status)
        assertEquals(HttpStatusCode.BadRequest, pair("not json").status)
        assertEquals("invalid_request", pair("{}").obj()["error"]!!.jsonPrimitive.content)

        settings = settings.copy(allowPairing = false)
        val disabled = pair("""{"client_name":"x"}""")
        assertEquals(HttpStatusCode.Forbidden, disabled.status)
        assertEquals("pairing_disabled", disabled.obj()["error"]!!.jsonPrimitive.content)

        settings = settings.copy(allowPairing = true)
        repeat(5) { assertEquals(HttpStatusCode.Accepted, pair("""{"client_name":"x"}""").status) }
        val limited = pair("""{"client_name":"x"}""")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("rate_limited", limited.obj()["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `confirm errors`() = app {
        suspend fun confirm(body: String) = client.post("/api/v1/pair/confirm") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.BadRequest, confirm("{}").status)
        val unknown = confirm("""{"request_id":"nope","pin":"123456"}""")
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertEquals("unknown_request", unknown.obj()["error"]!!.jsonPrimitive.content)

        val id = client.post("/api/v1/pair") {
            contentType(ContentType.Application.Json)
            setBody("""{"client_name":"x"}""")
        }.obj()["request_id"]!!.jsonPrimitive.content
        val pin = presenter.prompts.last().pin
        val wrong = if (pin == "000000") "000001" else "000000"
        val r = confirm("""{"request_id":"$id","pin":"$wrong"}""")
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertEquals("invalid_pin", r.obj()["error"]!!.jsonPrimitive.content)
        assertEquals(4, r.obj()["attempts_left"]!!.jsonPrimitive.int)
    }

    @Test
    fun `protected endpoints reject missing and bad tokens`() = app {
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/auth").status)
        assertEquals(HttpStatusCode.Unauthorized, client.notify(null, """{"message":"hi"}""").status)
        val bad = client.notify("ntv_bad", """{"message":"hi"}""")
        assertEquals(HttpStatusCode.Unauthorized, bad.status)
        assertEquals("unauthorized", bad.obj()["error"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/api/v1/notify/x").status)
        assertTrue(presenter.shown.isEmpty())
    }

    @Test
    fun `revoked token is rejected`() = app {
        val token = client.pairAndGetToken()
        registry.revokeAll()
        assertEquals(HttpStatusCode.Unauthorized, client.notify(token, """{"message":"hi"}""").status)
    }

    @Test
    fun `json notify happy path`() = app {
        val token = client.pairAndGetToken()
        val r = client.notify(
            token,
            """{"title":"T","message":"M","duration":9999,"position":"bottom_start","icon":"doorbell",
               "color":"#FF8800","id":"door","unknown_field":1}""",
        )
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("door", r.obj()["id"]!!.jsonPrimitive.content)
        val n = presenter.shown.single()
        assertEquals("door", n.id)
        assertEquals("T", n.title)
        assertEquals("M", n.message)
        assertEquals(300_000L, n.durationMs)
        assertEquals(OverlayPosition.BOTTOM_START, n.position)
        assertEquals(NotificationIcon.DOORBELL, n.icon)
        assertEquals(0xFFFF8800.toInt(), n.accentColor)
        assertEquals("Home Assistant", n.source)
        assertNull(n.image)
    }

    @Test
    fun `defaults applied and random id generated`() = app {
        val token = client.pairAndGetToken()
        val r = client.notify(token, """{"message":"hi","duration":0.1}""")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(1000L, presenter.shown.last().durationMs)
        client.notify(token, """{"message":"hi"}""")
        val n = presenter.shown.last()
        assertEquals(8000L, n.durationMs)
        assertNull(n.position)
        assertTrue(n.id.isNotEmpty())
    }

    @Test
    fun `json notify with base64 image and image_url`() = app {
        val token = client.pairAndGetToken()
        val b64 = Base64.getEncoder().encodeToString(byteArrayOf(9, 9, 9))
        assertEquals(HttpStatusCode.OK, client.notify(token, """{"title":"cam","image":"$b64","icon_image":"$b64"}""").status)
        val n = presenter.shown.last()
        assertNotNull(n.image)
        assertNotNull(n.iconBitmap)

        assertEquals(HttpStatusCode.OK, client.notify(token, """{"image_url":"https://example.com/a.jpg"}""").status)
        assertEquals(listOf("https://example.com/a.jpg"), fetched)
        assertNotNull(presenter.shown.last().image)
    }

    @Test
    fun `image errors`() = app {
        val token = client.pairAndGetToken()
        failFetch = true
        var r = client.notify(token, """{"message":"x","image_url":"https://example.com/a.jpg"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, r.status)
        assertEquals("image_error", r.obj()["error"]!!.jsonPrimitive.content)

        decodeOk = false
        val b64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2))
        r = client.notify(token, """{"message":"x","image":"$b64"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, r.status)
        r = client.notify(token, """{"message":"x","image":"%%%not base64"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, r.status)
        assertTrue(presenter.shown.isEmpty())
    }

    @Test
    fun `validation errors`() = app {
        val token = client.pairAndGetToken()
        suspend fun code(body: String): Int {
            val r = client.notify(token, body)
            if (r.status == HttpStatusCode.BadRequest) {
                assertEquals("invalid_request", r.obj()["error"]!!.jsonPrimitive.content)
            }
            return r.status.value
        }
        assertEquals(400, code("{}"))
        assertEquals(400, code("""{"duration":5}"""))
        assertEquals(400, code("""{"message":"x","position":"middle"}"""))
        assertEquals(400, code("""{"message":"x","icon":"banana"}"""))
        assertEquals(400, code("""{"message":"x","color":"red"}"""))
        assertEquals(400, code("""{"message":"x","color":"#FFF"}"""))
        assertEquals(400, code("""{"message":"x","id":"${"a".repeat(65)}"}"""))
        assertEquals(400, code("""{"message":"${"a".repeat(1001)}"}"""))
        assertEquals(400, code("""{"title":"${"a".repeat(201)}"}"""))
        assertEquals(400, code("""{"message":"x","duration":"soon"}"""))
        assertEquals(400, code("""{"message":"x","image_url":"ftp://example.com/a.jpg"}"""))
        assertEquals(400, code("not json"))
        assertEquals(200, code("""{"message":"${"a".repeat(1000)}","id":"${"a".repeat(64)}"}"""))
    }

    @Test
    fun `oversized images are rejected with 413`() = app {
        val token = client.pairAndGetToken()
        val big = Base64.getEncoder().encodeToString(ByteArray(1024 * 1024 + 1))
        val r = client.notify(token, """{"message":"x","icon_image":"$big"}""")
        assertEquals(HttpStatusCode.PayloadTooLarge, r.status)
        assertEquals("payload_too_large", r.obj()["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `503 when overlay permission missing`() = app {
        val token = client.pairAndGetToken()
        presenter.canDraw = false
        val r = client.notify(token, """{"message":"hi"}""")
        assertEquals(HttpStatusCode.ServiceUnavailable, r.status)
        assertEquals("overlay_permission_missing", r.obj()["error"]!!.jsonPrimitive.content)
        assertTrue(presenter.shown.isEmpty())
    }

    @Test
    fun `multipart notify happy path`() = app {
        val token = client.pairAndGetToken()
        val r = client.post("/api/v1/notify") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("title", "Doorbell")
                        append("message", "Someone is at the door")
                        append("icon", "doorbell")
                        append("duration", "12.5")
                        append("id", "bell")
                        append(
                            "image",
                            byteArrayOf(1, 2, 3, 4),
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"snapshot.jpg\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("bell", r.obj()["id"]!!.jsonPrimitive.content)
        val n = presenter.shown.single()
        assertEquals("Doorbell", n.title)
        assertEquals(NotificationIcon.DOORBELL, n.icon)
        assertEquals(12_500L, n.durationMs)
        assertNotNull(n.image)
    }

    @Test
    fun `multipart validation`() = app {
        val token = client.pairAndGetToken()
        val r = client.post("/api/v1/notify") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(MultiPartFormDataContent(formData { append("position", "nowhere"); append("message", "x") }))
        }
        assertEquals(HttpStatusCode.BadRequest, r.status)
    }

    @Test
    fun `dismiss`() = app {
        val token = client.pairAndGetToken()
        val r = client.delete("/api/v1/notify/door") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.NoContent, r.status)
        assertEquals(listOf("door"), presenter.dismissed)
    }

    @Test
    fun `duration accepts ints and floats in json and multipart`() = app {
        val token = client.pairAndGetToken()
        client.notify(token, """{"message":"a","duration":15}""")
        assertEquals(15_000L, presenter.shown.last().durationMs)
        client.notify(token, """{"message":"a","duration":15.0}""")
        assertEquals(15_000L, presenter.shown.last().durationMs)
        client.notify(token, """{"message":"a","duration":2.0004}""")
        assertEquals(2_000L, presenter.shown.last().durationMs)
        val r = client.post("/api/v1/notify") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(MultiPartFormDataContent(formData { append("message", "a"); append("duration", "15.0") }))
        }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(15_000L, presenter.shown.last().durationMs)
    }

    @Test
    fun `dismiss decodes percent-encoded id`() = app {
        val token = client.pairAndGetToken()
        val r = client.delete("/api/v1/notify/front%20door%2Fcam") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.NoContent, r.status)
        assertEquals(listOf("front door/cam"), presenter.dismissed)
    }

    @Test
    fun `unknown route is a json 404`() = app {
        val r = client.get("/nope")
        assertEquals(HttpStatusCode.NotFound, r.status)
        assertEquals("not_found", r.obj()["error"]!!.jsonPrimitive.content)
    }
}
