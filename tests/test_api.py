"""Tests for the NotifyTV API client."""

import json

import aiohttp
from homeassistant.core import HomeAssistant
from homeassistant.helpers.aiohttp_client import async_get_clientsession
import pytest
from pytest_homeassistant_custom_component.test_util.aiohttp import AiohttpClientMocker

from custom_components.notifytv.api import (
    NotifyTvAuthError,
    NotifyTvClient,
    NotifyTvConnectionError,
    NotifyTvError,
    NotifyTvInvalidPin,
    NotifyTvOverlayPermissionError,
    NotifyTvPairingDisabled,
    NotifyTvPairingExpired,
    NotifyTvRateLimited,
)

BASE = "http://1.2.3.4:7979/api/v1"


@pytest.fixture
def client(hass: HomeAssistant, aioclient_mock: AiohttpClientMocker) -> NotifyTvClient:
    """Return a client using the mocked session."""
    return NotifyTvClient(async_get_clientsession(hass), "1.2.3.4", 7979, "tok")


async def test_info_and_pairing(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker
) -> None:
    """Pairing endpoints send no auth header and parse responses."""
    aioclient_mock.get(
        f"{BASE}/info",
        json={"device_id": "d1", "name": "TV", "pairing_enabled": False},
    )
    aioclient_mock.post(f"{BASE}/pair", status=202, json={"request_id": "r1"})
    aioclient_mock.post(
        f"{BASE}/pair/confirm",
        json={"token": "t", "client_id": "c", "device_id": "d1", "name": "TV"},
    )

    info = await client.async_get_info()
    assert (info.device_id, info.name, info.pairing_enabled) == ("d1", "TV", False)
    assert await client.async_start_pairing("Home Assistant") == "r1"
    result = await client.async_confirm_pairing("r1", "123456")
    assert (result.token, result.client_id, result.device_id) == ("t", "c", "d1")

    assert all("Authorization" not in call[3] for call in aioclient_mock.mock_calls)
    assert aioclient_mock.mock_calls[1][2] == {"client_name": "Home Assistant"}
    assert aioclient_mock.mock_calls[2][2] == {"request_id": "r1", "pin": "123456"}


async def test_auth_header(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker
) -> None:
    """Authenticated endpoints send the bearer token."""
    aioclient_mock.get(f"{BASE}/auth", json={})
    await client.async_check_auth()
    assert aioclient_mock.mock_calls[0][3]["Authorization"] == "Bearer tok"


@pytest.mark.parametrize(
    ("method", "status", "body", "error"),
    [
        ("auth", 401, {"error": "unauthorized"}, NotifyTvAuthError),
        (
            "confirm",
            401,
            {"error": "invalid_pin", "attempts_left": 3},
            NotifyTvInvalidPin,
        ),
        ("confirm", 404, {"error": "unknown_request"}, NotifyTvPairingExpired),
        ("pair", 403, {"error": "pairing_disabled"}, NotifyTvPairingDisabled),
        ("pair", 429, {"error": "rate_limited"}, NotifyTvRateLimited),
        (
            "notify",
            503,
            {"error": "overlay_permission_missing"},
            NotifyTvOverlayPermissionError,
        ),
        ("notify", 422, {"error": "image_error", "message": "bad"}, NotifyTvError),
        ("notify", 500, None, NotifyTvError),
    ],
)
async def test_error_mapping(
    client: NotifyTvClient,
    aioclient_mock: AiohttpClientMocker,
    method: str,
    status: int,
    body: dict | None,
    error: type[NotifyTvError],
) -> None:
    """HTTP errors map to exceptions."""
    calls = {
        "auth": ("get", "auth", client.async_check_auth),
        "pair": ("post", "pair", lambda: client.async_start_pairing("x")),
        "confirm": (
            "post",
            "pair/confirm",
            lambda: client.async_confirm_pairing("r", "1"),
        ),
        "notify": ("post", "notify", lambda: client.async_notify(message="m")),
    }
    verb, path, func = calls[method]
    getattr(aioclient_mock, verb)(f"{BASE}/{path}", status=status, json=body)
    with pytest.raises(error) as err:
        await func()
    if isinstance(err.value, NotifyTvInvalidPin):
        assert err.value.attempts_left == 3


@pytest.mark.parametrize("exc", [TimeoutError, aiohttp.ClientError])
async def test_connection_errors(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker, exc: type[Exception]
) -> None:
    """Timeouts and connection errors map to NotifyTvConnectionError."""
    aioclient_mock.get(f"{BASE}/info", exc=exc)
    with pytest.raises(NotifyTvConnectionError):
        await client.async_get_info()


async def test_notify_json(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker
) -> None:
    """Without image bytes a JSON body is sent."""
    aioclient_mock.post(f"{BASE}/notify", json={"id": "n1"})
    result = await client.async_notify(
        message="hi",
        title="T",
        duration=5,
        position="top_end",
        icon="info",
        color="#FF0000",
        notification_id="n1",
        image_url="http://x/y.jpg",
    )
    assert result == "n1"
    assert aioclient_mock.mock_calls[0][2] == {
        "message": "hi",
        "title": "T",
        "duration": 5,
        "position": "top_end",
        "icon": "info",
        "color": "#FF0000",
        "id": "n1",
        "image_url": "http://x/y.jpg",
    }


async def test_notify_multipart(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker
) -> None:
    """With image bytes a multipart body is sent."""
    aioclient_mock.post(f"{BASE}/notify", json={"id": "n2"})
    result = await client.async_notify(
        message="hi",
        image=b"\xff\xd8jpeg",
        image_filename="snap.jpg",
        image_url="http://x",
    )
    assert result == "n2"
    data = aioclient_mock.mock_calls[0][2]
    assert isinstance(data, aiohttp.FormData)
    names = {dict(f[0]).get("name"): f for f in data._fields}
    assert set(names) == {"message", "image"}  # image_url ignored when image is set
    assert dict(names["image"][0])["filename"] == "snap.jpg"
    assert names["image"][1]["Content-Type"] == "image/jpeg"
    assert json.dumps(names["message"][2]) == '"hi"'


async def test_dismiss(
    client: NotifyTvClient, aioclient_mock: AiohttpClientMocker
) -> None:
    """Dismiss issues a DELETE with an encoded id."""
    aioclient_mock.delete(f"{BASE}/notify/a%2Fb", status=204)
    await client.async_dismiss("a/b")
    assert aioclient_mock.mock_calls[0][0] == "DELETE"
