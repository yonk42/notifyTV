package io.github.notifytv.server

import android.graphics.Bitmap
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.NotificationIcon
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.PairedClient
import io.github.notifytv.model.TvNotification
import io.github.notifytv.overlay.NotificationPresenter
import io.github.notifytv.security.PairingManager
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentLength
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.Base64
import java.util.UUID

/** Everything the HTTP layer needs; real implementations in [ServerController], fakes in tests. */
class ServerDeps(
    val presenter: NotificationPresenter,
    val pairing: PairingManager,
    val settings: suspend () -> AppSettings,
    val deviceId: suspend () -> String,
    val deviceName: () -> String,
    val appVersion: String,
    val decoder: ImageDecoder,
    val fetcher: ImageFetcher,
    val log: (message: String, error: Throwable?) -> Unit = { _, _ -> },
)

object Limits {
    const val MAX_BODY = 15 * 1024 * 1024
    const val MAX_IMAGE = 10 * 1024 * 1024
    const val MAX_ICON_IMAGE = 1024 * 1024
    const val MAX_TITLE = 200
    const val MAX_MESSAGE = 1000
    const val MAX_ID = 64
    const val MAX_CLIENT_NAME = 64
    const val IMAGE_EDGE = 1280
    const val ICON_EDGE = 256
}

internal val apiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

@Serializable
internal data class ErrorBody(
    val error: String,
    val message: String? = null,
    @SerialName("attempts_left") val attemptsLeft: Int? = null,
)

internal class ApiException(val status: HttpStatusCode, val body: ErrorBody) : Exception(body.message ?: body.error)

private fun fail(status: HttpStatusCode, code: String, message: String? = null): Nothing =
    throw ApiException(status, ErrorBody(code, message))

private fun badRequest(message: String): Nothing = fail(HttpStatusCode.BadRequest, "invalid_request", message)
private fun tooLarge(message: String): Nothing = fail(HttpStatusCode.PayloadTooLarge, "payload_too_large", message)
private fun imageError(message: String): Nothing = fail(HttpStatusCode.UnprocessableEntity, "image_error", message)

@Serializable
private data class InfoResponse(
    @SerialName("device_id") val deviceId: String,
    val name: String,
    @SerialName("app_version") val appVersion: String,
    @SerialName("api_version") val apiVersion: Int,
    @SerialName("pairing_enabled") val pairingEnabled: Boolean,
)

@Serializable
private data class PairRequest(@SerialName("client_name") val clientName: String? = null)

@Serializable
private data class PairResponse(
    @SerialName("request_id") val requestId: String,
    @SerialName("expires_in") val expiresIn: Int,
)

@Serializable
private data class ConfirmRequest(
    @SerialName("request_id") val requestId: String? = null,
    val pin: String? = null,
)

@Serializable
private data class ConfirmResponse(
    val token: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("device_id") val deviceId: String,
    val name: String,
)

@Serializable
private data class AuthResponse(
    @SerialName("client_id") val clientId: String,
    @SerialName("client_name") val clientName: String,
    @SerialName("device_id") val deviceId: String,
)

@Serializable
private data class NotifyJson(
    val title: String? = null,
    val message: String? = null,
    val duration: Double? = null,
    val position: String? = null,
    val icon: String? = null,
    val color: String? = null,
    val id: String? = null,
    val image: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("icon_image") val iconImage: String? = null,
)

@Serializable
private data class NotifyResponse(val id: String)

/** Raw, not yet validated notify fields, normalized from JSON or multipart. */
private class NotifyInput(
    val title: String?,
    val message: String?,
    val duration: Double?,
    val position: String?,
    val icon: String?,
    val color: String?,
    val id: String?,
    val imageUrl: String?,
    val image: ByteArray?,
    val iconImage: ByteArray?,
)

fun Application.notifyTvModule(deps: ServerDeps) {
    install(ContentNegotiation) { json(apiJson) }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, e.body) }
        exception<Throwable> { call, e ->
            deps.log("Unhandled error in ${call.request.local.uri}", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorBody("internal_error", "Internal server error"))
        }
    }

    routing {
        route("/api/v1") {
            get("/info") {
                val s = deps.settings()
                call.respond(InfoResponse(deps.deviceId(), deps.deviceName(), deps.appVersion, 1, s.allowPairing))
            }

            post("/pair") {
                val req = call.parseJson<PairRequest>()
                val name = req.clientName?.trim().orEmpty()
                if (name.isEmpty() || name.length > Limits.MAX_CLIENT_NAME) badRequest("client_name must be 1-64 characters")
                when (val r = deps.pairing.start(name)) {
                    is PairingManager.StartResult.Started ->
                        call.respond(HttpStatusCode.Accepted, PairResponse(r.requestId, r.expiresInSeconds))
                    PairingManager.StartResult.Disabled ->
                        call.respond(HttpStatusCode.Forbidden, ErrorBody("pairing_disabled", "Pairing is disabled on this TV"))
                    PairingManager.StartResult.RateLimited ->
                        call.respond(HttpStatusCode.TooManyRequests, ErrorBody("rate_limited", "Too many pairing requests"))
                }
            }

            post("/pair/confirm") {
                val req = call.parseJson<ConfirmRequest>()
                val requestId = req.requestId
                val pin = req.pin
                if (requestId.isNullOrBlank() || pin.isNullOrBlank()) badRequest("request_id and pin are required")
                when (val r = deps.pairing.confirm(requestId, pin.trim())) {
                    is PairingManager.ConfirmResult.Success ->
                        call.respond(ConfirmResponse(r.token, r.client.id, deps.deviceId(), deps.deviceName()))
                    is PairingManager.ConfirmResult.WrongPin ->
                        call.respond(HttpStatusCode.Unauthorized, ErrorBody("invalid_pin", "Wrong PIN", r.attemptsLeft))
                    PairingManager.ConfirmResult.UnknownRequest ->
                        call.respond(HttpStatusCode.NotFound, ErrorBody("unknown_request", "Unknown or expired pairing request"))
                }
            }

            get("/auth") {
                val client = call.authenticate(deps)
                call.respond(AuthResponse(client.id, client.name, deps.deviceId()))
            }

            post("/notify") {
                val client = call.authenticate(deps)
                val input = if (call.request.contentType().match(ContentType.MultiPart.FormData)) {
                    call.readMultipart()
                } else {
                    call.readJsonInput()
                }
                call.respond(NotifyResponse(handleNotify(deps, client, input)))
            }

            delete("/notify/{id}") {
                call.authenticate(deps)
                val id = call.parameters["id"].orEmpty()
                if (id.isNotEmpty()) deps.presenter.dismiss(id)
                call.respond(HttpStatusCode.NoContent)
            }
        }

        route("{...}") {
            handle { call.respond(HttpStatusCode.NotFound, ErrorBody("not_found", "No such endpoint")) }
        }
    }
}

private suspend fun ApplicationCall.authenticate(deps: ServerDeps): PairedClient {
    val header = request.headers[HttpHeaders.Authorization]
    val token = header?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
    val client = if (token.isNullOrEmpty()) null else deps.pairing.authenticate(token)
    if (client == null) {
        response.header(HttpHeaders.WWWAuthenticate, "Bearer")
        fail(HttpStatusCode.Unauthorized, "unauthorized", "Missing or invalid token")
    }
    return client
}

private suspend fun ApplicationCall.readBody(max: Int): ByteArray {
    val declared = request.contentLength()
    if (declared != null && declared > max) tooLarge("Request body exceeds $max bytes")
    val bytes = receiveChannel().readRemaining(max + 1L).readByteArray()
    if (bytes.size > max) tooLarge("Request body exceeds $max bytes")
    return bytes
}

private suspend inline fun <reified T> ApplicationCall.parseJson(): T {
    val bytes = readBody(Limits.MAX_BODY)
    return try {
        apiJson.decodeFromString<T>(bytes.decodeToString())
    } catch (e: SerializationException) {
        badRequest("Invalid JSON body")
    } catch (e: IllegalArgumentException) {
        badRequest("Invalid JSON body")
    }
}

private suspend fun ApplicationCall.readJsonInput(): NotifyInput {
    val j = parseJson<NotifyJson>()
    return NotifyInput(
        title = j.title, message = j.message, duration = j.duration, position = j.position,
        icon = j.icon, color = j.color, id = j.id, imageUrl = j.imageUrl,
        image = j.image?.let { decodeBase64(it) },
        iconImage = j.iconImage?.let { decodeBase64(it) },
    )
}

private fun decodeBase64(value: String): ByteArray? {
    if (value.isBlank()) return null
    val payload = if (value.startsWith("data:")) value.substringAfter("base64,", value) else value
    return try {
        Base64.getMimeDecoder().decode(payload)
    } catch (e: IllegalArgumentException) {
        imageError("Image is not valid base64")
    }
}

private suspend fun ApplicationCall.readMultipart(): NotifyInput {
    val declared = request.contentLength()
    if (declared != null && declared > Limits.MAX_BODY) tooLarge("Request body exceeds ${Limits.MAX_BODY} bytes")
    val fields = HashMap<String, String>()
    val files = HashMap<String, ByteArray>()
    var total = 0L
    receiveMultipart(formFieldLimit = Limits.MAX_BODY.toLong()).forEachPart { part ->
        try {
            val name = part.name ?: return@forEachPart
            when (part) {
                is PartData.FormItem -> {
                    total += part.value.length
                    if (name == "image" || name == "icon_image") decodeBase64(part.value)?.let { files[name] = it }
                    else fields[name] = part.value
                }
                is PartData.FileItem -> {
                    val bytes = part.provider().readRemaining(Limits.MAX_IMAGE + 1L).readByteArray()
                    total += bytes.size
                    files[name] = bytes
                }
                else -> Unit
            }
            if (total > Limits.MAX_BODY) tooLarge("Request body exceeds ${Limits.MAX_BODY} bytes")
        } finally {
            part.dispose()
        }
    }
    val duration = fields["duration"]?.takeIf { it.isNotBlank() }?.let {
        it.trim().toDoubleOrNull() ?: badRequest("duration must be a number")
    }
    return NotifyInput(
        title = fields["title"], message = fields["message"], duration = duration,
        position = fields["position"], icon = fields["icon"], color = fields["color"], id = fields["id"],
        imageUrl = fields["image_url"], image = files["image"], iconImage = files["icon_image"],
    )
}

private val COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}$")

private suspend fun handleNotify(deps: ServerDeps, client: PairedClient, input: NotifyInput): String {
    val title = input.title?.takeIf { it.isNotEmpty() }
    val message = input.message?.takeIf { it.isNotEmpty() }
    if ((title?.length ?: 0) > Limits.MAX_TITLE) badRequest("title exceeds ${Limits.MAX_TITLE} characters")
    if ((message?.length ?: 0) > Limits.MAX_MESSAGE) badRequest("message exceeds ${Limits.MAX_MESSAGE} characters")
    val hasImage = input.image != null && input.image.isNotEmpty()
    val imageUrl = input.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
    if (title == null && message == null && !hasImage && imageUrl == null) {
        badRequest("message, title or image is required")
    }

    val id = input.id?.takeIf { it.isNotEmpty() }
    if (id != null && id.length > Limits.MAX_ID) badRequest("id exceeds ${Limits.MAX_ID} characters")

    val duration = input.duration
    if (duration != null && !duration.isFinite()) badRequest("duration must be a number")

    val position = input.position?.takeIf { it.isNotEmpty() }?.let {
        OverlayPosition.fromApi(it) ?: badRequest("Unknown position '$it'")
    }
    val icon = input.icon?.takeIf { it.isNotEmpty() }?.let {
        NotificationIcon.fromApi(it) ?: badRequest("Unknown icon '$it'")
    }
    val color = input.color?.takeIf { it.isNotEmpty() }?.let {
        if (!COLOR_REGEX.matches(it)) badRequest("color must be #RRGGBB")
        0xFF000000.toInt() or it.substring(1).toInt(16)
    }
    if (imageUrl != null && !hasImage) {
        val scheme = runCatching { URI(imageUrl).scheme?.lowercase() }.getOrNull()
        if (scheme != "http" && scheme != "https") badRequest("image_url must be an http(s) URL")
    }
    if ((input.image?.size ?: 0) > Limits.MAX_IMAGE) tooLarge("image exceeds ${Limits.MAX_IMAGE} bytes")
    if ((input.iconImage?.size ?: 0) > Limits.MAX_ICON_IMAGE) tooLarge("icon_image exceeds ${Limits.MAX_ICON_IMAGE} bytes")

    if (!deps.presenter.canDraw()) {
        fail(HttpStatusCode.ServiceUnavailable, "overlay_permission_missing", "NotifyTV is not allowed to draw over other apps")
    }

    val image: Bitmap? = when {
        hasImage -> decode(deps, input.image!!, Limits.IMAGE_EDGE)
        imageUrl != null -> {
            val bytes = try {
                deps.fetcher.fetch(imageUrl, Limits.MAX_IMAGE)
            } catch (e: Exception) {
                deps.log("image_url fetch failed", e)
                imageError("Could not download image_url")
            }
            decode(deps, bytes, Limits.IMAGE_EDGE)
        }
        else -> null
    }
    val iconBitmap = input.iconImage?.takeIf { it.isNotEmpty() }?.let { decode(deps, it, Limits.ICON_EDGE) }

    val settings = deps.settings()
    val seconds = (duration ?: settings.defaultDurationSeconds.toDouble()).coerceIn(1.0, 300.0)
    val finalId = id ?: UUID.randomUUID().toString()
    deps.presenter.show(
        TvNotification(
            id = finalId,
            title = title,
            message = message,
            image = image,
            icon = icon,
            iconBitmap = iconBitmap,
            accentColor = color,
            durationMs = Math.round(seconds * 1000),
            position = position,
            source = client.name,
        ),
    )
    return finalId
}

private suspend fun decode(deps: ServerDeps, bytes: ByteArray, maxEdge: Int): Bitmap {
    val bmp = withContext(Dispatchers.Default) {
        try {
            deps.decoder.decode(bytes, maxEdge)
        } catch (e: Exception) {
            null
        }
    }
    return bmp ?: imageError("Could not decode image")
}
