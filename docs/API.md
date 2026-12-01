# NotifyTV HTTP API (v1)

The TV app runs a small HTTP server on the local network (default port **7979**) and
advertises itself with mDNS/DNS-SD as `_notifytv._tcp`.

All request and response bodies are JSON (`Content-Type: application/json`) unless noted.
Errors always use this shape, with an appropriate HTTP status:

```json
{ "error": "invalid_pin", "message": "Wrong PIN", "attempts_left": 3 }
```

`error` is a stable machine-readable code; `message` is human readable; extra fields are optional.

## Discovery (mDNS)

| Field        | Value                                   |
|--------------|-----------------------------------------|
| Service type | `_notifytv._tcp`                        |
| Name         | the TV's device name (e.g. `Philips OLED`) |
| Port         | server port                             |
| TXT `id`     | device id (stable UUID)                 |
| TXT `api`    | `1`                                     |
| TXT `name`   | device name                             |

## Authentication

Every endpoint except `GET /api/v1/info`, `POST /api/v1/pair` and `POST /api/v1/pair/confirm`
requires:

```
Authorization: Bearer <token>
```

Tokens are obtained once through pairing. The TV stores only a SHA-256 hash of each token.
A token can be revoked on the TV (Settings → Paired devices); requests with an unknown or
revoked token get `401 {"error":"unauthorized"}` — clients should start re-pairing.

## Endpoints

### `GET /api/v1/info` (no auth)

```json
{
  "device_id": "3f0c1e7a-…",
  "name": "Philips OLED",
  "app_version": "0.1.0",
  "api_version": 1,
  "pairing_enabled": true
}
```

### `POST /api/v1/pair` (no auth) — start pairing

Request:

```json
{ "client_name": "Home Assistant" }
```

`client_name` is required, 1–64 chars, shown on the TV.

The TV displays a 6-digit PIN for **120 seconds**.

| Status | Body |
|--------|------|
| 202 | `{ "request_id": "…", "expires_in": 120 }` |
| 400 | `{ "error": "invalid_request" }` |
| 403 | `{ "error": "pairing_disabled" }` — user disabled pairing in settings |
| 429 | `{ "error": "rate_limited" }` — more than 5 pairing requests per minute |

Only one pairing request is pending at a time: a new request replaces the previous one.

### `POST /api/v1/pair/confirm` (no auth) — finish pairing

```json
{ "request_id": "…", "pin": "123456" }
```

| Status | Body |
|--------|------|
| 200 | `{ "token": "ntv_…", "client_id": "…", "device_id": "…", "name": "Philips OLED" }` |
| 400 | `{ "error": "invalid_request" }` |
| 401 | `{ "error": "invalid_pin", "attempts_left": 4 }` |
| 404 | `{ "error": "unknown_request" }` — unknown, expired, or locked after 5 wrong PINs |

### `GET /api/v1/auth` — check token

`200 { "client_id": "…", "client_name": "Home Assistant", "device_id": "…" }` or `401`.

### `POST /api/v1/notify` — show a notification

Accepts **JSON** or **multipart/form-data** (same field names; images as file parts).

| Field | Type | Default | Notes |
|-------|------|---------|-------|
| `message` | string | – | Body text, ≤ 1000 chars. Required unless `title` or an image is given. |
| `title` | string | – | ≤ 200 chars. |
| `duration` | number | user setting | Seconds on screen, clamped to 1–300. |
| `position` | string | user setting | `top_end`, `top_start`, `bottom_end`, `bottom_start`. |
| `icon` | string | – | Built-in icon name: `info`, `success`, `warning`, `error`, `doorbell`, `camera`, `home`, `message`, `phone`, `calendar`, `weather`, `lock`. |
| `color` | string | – | Accent color `#RRGGBB`. |
| `id` | string | random | Tag (≤ 64 chars). Sending the same id again replaces the visible notification. |
| `image` | base64 string (JSON) / file part (multipart) | – | JPEG/PNG/WebP/GIF(first frame), ≤ 10 MB. Shown large (e.g. a camera snapshot). |
| `image_url` | string | – | http(s) URL the TV downloads itself (10 s timeout, ≤ 10 MB). Ignored if `image` is set. |
| `icon_image` | base64 / file part | – | Custom small icon, overrides `icon`. ≤ 1 MB. |

Response: `200 { "id": "…" }`.

Errors: `400 invalid_request` (missing content, bad field), `401 unauthorized`,
`413 payload_too_large`, `422 image_error` (could not download/decode image),
`503 overlay_permission_missing` (the app is not allowed to draw over other apps — the
notification cannot be shown; see README).

Examples:

```sh
curl -X POST http://TV_IP:7979/api/v1/notify \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"Washing machine","message":"Laundry is done","icon":"success","duration":10}'

curl -X POST http://TV_IP:7979/api/v1/notify \
  -H "Authorization: Bearer $TOKEN" \
  -F title="Doorbell" -F message="Someone is at the door" -F icon=doorbell \
  -F image=@snapshot.jpg
```

### `DELETE /api/v1/notify/{id}` — dismiss early

`204` (also when it was not visible), `401`.

## Limits

* Max request body: 15 MB.
* Notifications are rendered in a stack of at most 3; older ones are dropped from view when a
  4th arrives.
