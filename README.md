# NotifyTV

Open-source notifications for Android TV / Google TV, built for **Home Assistant**.

Send a message, optionally with a camera snapshot or image, to your TV. It appears as a
native-looking card on top of whatever is playing and disappears after a few seconds.
Only devices you paired with a PIN shown on the TV can send notifications.

<p>
  <img src="android/app/src/test/screenshots/notification_card_image.png" width="49%" alt="Notification with camera snapshot">
  <img src="android/app/src/test/screenshots/notification_stack.png" width="49%" alt="Stacked notifications">
</p>

* Lightweight: a small Kotlin app with an embedded HTTP server, no cloud and no account.
* Secure pairing: a 6-digit PIN is shown on the TV, and each client gets its own revocable token.
* Home Assistant integration: auto-discovery (zeroconf), set up from the UI, a notify
  entity, plus a `notifytv.send` action with camera snapshots, images, icons, colors and position.
* A plain [HTTP API](docs/API.md) for curl, Node-RED and scripts.
* Settings are managed on the TV: duration, position, size, a test notification, and paired devices.

## 1. Install the TV app

1. Download `notifytv-*.apk` from the [releases](https://github.com/yonk42/notifyTV/releases)
   (or build it: `cd android && ./gradlew assembleRelease`).
2. Install it on the TV, e.g. with ADB (enable *Developer options → USB/Network debugging*):
   ```sh
   adb connect <tv-ip>
   adb install notifytv-*.apk
   ```
   Alternatively, use a sideloading app such as *Downloader* or *Send Files to TV*.
3. Allow **Display over other apps**. Open NotifyTV and use *Grant permission*. Many TVs
   (including Philips) hide this screen; in that case run:
   ```sh
   adb shell appops set io.github.notifytv SYSTEM_ALERT_WINDOW allow
   ```
4. Open NotifyTV once. It starts its background service and launches it again
   automatically after every reboot. Press *Send test notification* to preview your settings.

> **Philips / power saving:** if notifications stop after the TV has been in standby for a
> long time, disable power saving / "fast start" restrictions for NotifyTV, or keep
> *Wake on LAN/Wi-Fi* enabled so the TV keeps the network up in standby.

<img src="android/app/src/test/screenshots/settings.png" width="70%" alt="Settings screen">

## 2. Add it to Home Assistant

Install the integration with [HACS](https://hacs.xyz): *HACS → ⋮ → Custom repositories →*
`https://github.com/yonk42/notifyTV` (type *Integration*), install **NotifyTV**, then restart
Home Assistant. You can also copy `custom_components/notifytv` into your config folder.

The TV is usually discovered automatically (*Settings → Devices & services*). Otherwise, add
the **NotifyTV** integration and enter the TV's IP address (shown in the app). A PIN appears on
the TV; enter it in Home Assistant and you're done.

Requires Home Assistant 2026.2 or newer.

### Simple messages

Each TV gets a notify entity, so it works with `notify.send_message`:

```yaml
action: notify.send_message
target:
  entity_id: notify.living_room_tv
data:
  title: Washing machine
  message: Laundry is done 🧺
```

### Rich notifications: `notifytv.send`

```yaml
automation:
  - alias: "Doorbell on TV"
    triggers:
      - trigger: state
        entity_id: binary_sensor.front_door_doorbell
        to: "on"
    actions:
      - action: notifytv.send
        data:
          config_entry_id: "<pick your TV in the UI editor>"
          title: "Doorbell"
          message: "Someone is at the front door"
          icon: doorbell
          color: [255, 160, 0]
          duration: 20
          position: top_end
          notification_id: doorbell
          image_entity: camera.front_door
```

| Field | Description |
|-------|-------------|
| `message`, `title` | Text. |
| `duration` | Seconds on screen (1–300). Default: TV setting. |
| `position` | `top_end`, `top_start`, `bottom_end`, `bottom_start`. |
| `icon` | `info`, `success`, `warning`, `error`, `doorbell`, `camera`, `home`, `message`, `phone`, `calendar`, `weather`, `lock`. |
| `color` | Accent color (RGB). |
| `notification_id` | Tag. Sending again with the same id replaces the card, and `notifytv.dismiss` removes it. |
| `image_entity` | A `camera.*` or `image.*` entity; the current snapshot is attached. |
| `image_url` | An image Home Assistant downloads and forwards (`verify_ssl` optional). |
| `image_path` | A local file (must be in `allowlist_external_dirs`). |

Remove a notification early, e.g. when the door was answered:

```yaml
action: notifytv.dismiss
data:
  config_entry_id: "<your TV>"
  notification_id: doorbell
```

## 3. Other clients (curl & co.)

Pair once:

```sh
TV=192.168.1.50:7979
curl -s -X POST http://$TV/api/v1/pair -H 'Content-Type: application/json' \
  -d '{"client_name":"My script"}'                    # → {"request_id":"…"} and a PIN on the TV
curl -s -X POST http://$TV/api/v1/pair/confirm -H 'Content-Type: application/json' \
  -d '{"request_id":"…","pin":"123456"}'              # → {"token":"ntv_…", …}
```

Send:

```sh
curl -X POST http://$TV/api/v1/notify -H "Authorization: Bearer $TOKEN" \
  -F title="Backup finished" -F message="All good" -F icon=success -F image=@chart.png
```

See [docs/API.md](docs/API.md) for the full API.

## Security

* Unpaired devices can only ask for a PIN to be shown. That is rate limited, and you can turn
  it off on the TV once your devices are paired.
* Tokens are random 256-bit secrets. The TV stores only their hashes, and you can revoke
  each client on the TV.
* The API is plain HTTP on your LAN, like most local Home Assistant integrations. Don't
  expose port 7979 to the internet.

## Roadmap

* Pushover as an additional notification source (see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)).

## Development

```
android/                 Android TV app (Kotlin, Compose for TV, Ktor server)
custom_components/       Home Assistant integration (HACS)
tests/                   Integration tests (pytest-homeassistant-custom-component)
docs/                    API and architecture
```

* App: `cd android && ./gradlew assembleDebug testDebugUnitTest`. Screenshot tests
  (Robolectric + Roborazzi) are re-recorded with `./gradlew recordRoborazziDebug`.
* Integration: `pip install -r requirements_test.txt && pytest tests`.

## License

Apache License 2.0
