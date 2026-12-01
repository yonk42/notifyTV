# Architecture

```
 Home Assistant ──┐                       ┌──────────── Android TV ─────────────┐
 (custom integ.)  │  HTTP :7979 (LAN)     │ NotifyService (foreground service)  │
 curl / scripts ──┼──────────────────────▶│  └ ServerController                 │
                  │  mDNS _notifytv._tcp  │      ├ Ktor CIO server (routes)     │
                  │◀──────────────────────│      ├ PairingManager (PIN, tokens) │
                                          │      └ NSD advertisement            │
                                          │ OverlayPresenter (WindowManager)    │
                                          │ MainActivity (Compose for TV)       │
                                          └─────────────────────────────────────┘
```

* **`server/`** – embedded Ktor (CIO engine) HTTP server implementing [API.md](API.md).
  Parses JSON/multipart requests into a `TvNotification` (images decoded and downsampled
  to ≤ 1280 px) and hands it to the presenter.
* **`security/PairingManager`** – one pending pairing at a time, 6-digit PIN shown on
  screen for 120 s, 5 attempts, rate limited. Issues random 256-bit bearer tokens; only
  their SHA-256 hashes are persisted.
* **`data/`** – Preferences DataStore for settings and paired clients.
* **`overlay/`** – draws notification cards over any app using a
  `TYPE_APPLICATION_OVERLAY` window (needs the *Display over other apps* permission).
  Android TV does not show heads-up notifications from third-party apps, so an overlay is
  the only way to appear on top of playing content.
* **`service/`** – a `specialUse` foreground service keeps the server alive and is
  started at boot.
* **`ui/`** – settings screen (Compose for TV): status, display preferences, test
  notification, pairing switch and paired-device management.
* **`custom_components/notifytv`** – Home Assistant integration (config flow with
  zeroconf discovery + PIN pairing, notify entity, `notifytv.send` / `notifytv.dismiss`
  actions).

## Security model

* The API is only reachable on the local network and unauthenticated endpoints can do
  nothing except show a pairing PIN (rate limited, and can be switched off in settings).
* Pairing proves physical presence: the PIN is only visible on the TV screen.
* Traffic is plain HTTP inside the LAN (like most local HA integrations). Tokens are
  long random secrets and can be revoked on the TV at any time.

## Adding notification sources (e.g. Pushover)

Every source ends up producing a `TvNotification` and calling
`NotificationPresenter.show()`. A future Pushover source would be a separate component
started by `NotifyService` next to the HTTP server:

1. Log in once via the [Pushover Open Client API](https://pushover.net/api/client)
   (`/1/users/login.json`, then register the TV as a device with `/1/devices.json`) —
   most comfortably done from the settings screen with a code shown on the TV, or by
   sending credentials through an authenticated API call.
2. Keep a WebSocket open to `wss://client.pushover.net/push`; on `!` download pending
   messages (`/1/messages.json`), map title/message/priority/image to `TvNotification`
   and delete them (`/1/devices/<id>/update_highest_message.json`).
3. Persist the device id/secret in DataStore like the paired clients.

Nothing in the HTTP server, overlay or pairing code needs to change for this.
