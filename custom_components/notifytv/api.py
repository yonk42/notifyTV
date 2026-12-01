"""Async client for the NotifyTV HTTP API (independent of Home Assistant)."""

from __future__ import annotations

from dataclasses import dataclass
import json
import mimetypes
from typing import Any
from urllib.parse import quote

import aiohttp
from yarl import URL

DEFAULT_PORT = 7979
REQUEST_TIMEOUT = 10
IMAGE_TIMEOUT = 30


class NotifyTvError(Exception):
    """Base error for NotifyTV API failures."""

    def __init__(self, message: str = "", code: str | None = None) -> None:
        """Initialize the error."""
        super().__init__(message or code or "NotifyTV error")
        self.code = code


class NotifyTvConnectionError(NotifyTvError):
    """The TV could not be reached or timed out."""


class NotifyTvAuthError(NotifyTvError):
    """The token is unknown or revoked."""


class NotifyTvInvalidPin(NotifyTvError):
    """The PIN is wrong."""

    def __init__(self, attempts_left: int) -> None:
        """Initialize the error."""
        super().__init__("Invalid PIN", "invalid_pin")
        self.attempts_left = attempts_left


class NotifyTvPairingExpired(NotifyTvError):
    """The pairing request is unknown, expired or locked."""


class NotifyTvPairingDisabled(NotifyTvError):
    """Pairing is disabled in the TV app."""


class NotifyTvRateLimited(NotifyTvError):
    """Too many requests."""


class NotifyTvOverlayPermissionError(NotifyTvError):
    """The TV app may not draw over other apps."""


@dataclass(frozen=True, slots=True)
class NotifyTvInfo:
    """Public information about a TV."""

    device_id: str
    name: str
    app_version: str | None
    api_version: int | None
    pairing_enabled: bool


@dataclass(frozen=True, slots=True)
class PairingResult:
    """Result of a successful pairing."""

    token: str
    client_id: str
    device_id: str
    name: str


def _raise_for_status(status: int, body: dict[str, Any]) -> None:
    """Map an error response to an exception."""
    if status < 400:
        return
    code = body.get("error")
    message = str(body.get("message") or code or f"HTTP {status}")
    if status == 401:
        if code == "invalid_pin":
            raise NotifyTvInvalidPin(int(body.get("attempts_left") or 0))
        raise NotifyTvAuthError(message, code)
    if status == 404 and code == "unknown_request":
        raise NotifyTvPairingExpired(message, code)
    if status == 403 and code == "pairing_disabled":
        raise NotifyTvPairingDisabled(message, code)
    if status == 429:
        raise NotifyTvRateLimited(message, code)
    if status == 503 and code == "overlay_permission_missing":
        raise NotifyTvOverlayPermissionError(message, code)
    raise NotifyTvError(message, code)


class NotifyTvClient:
    """Client for one NotifyTV device."""

    def __init__(
        self,
        session: aiohttp.ClientSession,
        host: str,
        port: int = DEFAULT_PORT,
        token: str | None = None,
    ) -> None:
        """Initialize the client."""
        self._session = session
        self._host = host
        self._port = port
        self._token = token

    async def _request(
        self,
        method: str,
        path: str,
        *,
        json_body: dict[str, Any] | None = None,
        data: aiohttp.FormData | None = None,
        auth: bool = True,
        timeout: int = REQUEST_TIMEOUT,
    ) -> dict[str, Any]:
        """Send a request and return the decoded JSON body."""
        url = URL.build(
            scheme="http", host=self._host, port=self._port, path=path, encoded=True
        )
        headers = {}
        if auth and self._token:
            headers["Authorization"] = f"Bearer {self._token}"
        try:
            async with self._session.request(
                method,
                url,
                json=json_body,
                data=data,
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=timeout),
            ) as response:
                text = await response.text()
                status = response.status
        except (TimeoutError, aiohttp.ClientError) as err:
            raise NotifyTvConnectionError(
                f"Error communicating with {self._host}: {err}"
            ) from err
        try:
            body = json.loads(text) if text else {}
        except ValueError:
            body = {}
        if not isinstance(body, dict):
            body = {}
        _raise_for_status(status, body)
        return body

    async def async_get_info(self) -> NotifyTvInfo:
        """Return public device information."""
        body = await self._request("GET", "/api/v1/info", auth=False)
        try:
            return NotifyTvInfo(
                device_id=body["device_id"],
                name=body.get("name") or body["device_id"],
                app_version=body.get("app_version"),
                api_version=body.get("api_version"),
                pairing_enabled=bool(body.get("pairing_enabled", True)),
            )
        except KeyError as err:
            raise NotifyTvError("Unexpected response from device") from err

    async def async_start_pairing(self, client_name: str) -> str:
        """Start pairing; the TV shows a PIN. Returns the request id."""
        body = await self._request(
            "POST",
            "/api/v1/pair",
            json_body={"client_name": client_name[:64]},
            auth=False,
        )
        try:
            return str(body["request_id"])
        except KeyError as err:
            raise NotifyTvError("Unexpected response from device") from err

    async def async_confirm_pairing(self, request_id: str, pin: str) -> PairingResult:
        """Finish pairing with the PIN shown on the TV."""
        body = await self._request(
            "POST",
            "/api/v1/pair/confirm",
            json_body={"request_id": request_id, "pin": pin},
            auth=False,
        )
        try:
            return PairingResult(
                token=body["token"],
                client_id=body["client_id"],
                device_id=body["device_id"],
                name=body.get("name") or body["device_id"],
            )
        except KeyError as err:
            raise NotifyTvError("Unexpected response from device") from err

    async def async_check_auth(self) -> None:
        """Raise NotifyTvAuthError if the token is not valid."""
        await self._request("GET", "/api/v1/auth")

    async def async_notify(
        self,
        message: str | None = None,
        title: str | None = None,
        duration: float | None = None,
        position: str | None = None,
        icon: str | None = None,
        color: str | None = None,
        notification_id: str | None = None,
        image: bytes | None = None,
        image_filename: str = "image.jpg",
        image_url: str | None = None,
    ) -> str:
        """Show a notification and return its id."""
        fields: dict[str, Any] = {
            "message": message,
            "title": title,
            "duration": duration,
            "position": position,
            "icon": icon,
            "color": color,
            "id": notification_id,
        }
        if image is None:
            fields["image_url"] = image_url
        fields = {key: value for key, value in fields.items() if value is not None}

        if image is None:
            body = await self._request("POST", "/api/v1/notify", json_body=fields)
        else:
            form = aiohttp.FormData()
            for key, value in fields.items():
                form.add_field(key, str(value))
            content_type = (
                mimetypes.guess_type(image_filename)[0] or "application/octet-stream"
            )
            form.add_field(
                "image", image, filename=image_filename, content_type=content_type
            )
            body = await self._request(
                "POST", "/api/v1/notify", data=form, timeout=IMAGE_TIMEOUT
            )
        try:
            return str(body["id"])
        except KeyError as err:
            raise NotifyTvError("Unexpected response from device") from err

    async def async_dismiss(self, notification_id: str) -> None:
        """Dismiss a notification early."""
        await self._request(
            "DELETE", f"/api/v1/notify/{quote(notification_id, safe='')}"
        )
