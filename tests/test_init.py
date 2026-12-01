"""Tests for setup, the notify entity, diagnostics and actions."""

from pathlib import Path
from unittest.mock import AsyncMock, MagicMock, patch

from homeassistant.components.diagnostics import REDACTED
from homeassistant.components.notify import (
    ATTR_MESSAGE,
    ATTR_TITLE,
    SERVICE_SEND_MESSAGE,
)
from homeassistant.components.notify import (
    DOMAIN as NOTIFY_DOMAIN,
)
from homeassistant.config_entries import ConfigEntryState
from homeassistant.const import ATTR_ENTITY_ID
from homeassistant.core import HomeAssistant
from homeassistant.exceptions import HomeAssistantError, ServiceValidationError
from homeassistant.helpers import entity_registry as er
import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry
from pytest_homeassistant_custom_component.components.diagnostics import (
    get_diagnostics_for_config_entry,
)
from pytest_homeassistant_custom_component.test_util.aiohttp import AiohttpClientMocker
from pytest_homeassistant_custom_component.typing import ClientSessionGenerator
import voluptuous as vol

from custom_components.notifytv.api import (
    NotifyTvAuthError,
    NotifyTvConnectionError,
    NotifyTvError,
    NotifyTvOverlayPermissionError,
)
from custom_components.notifytv.const import DOMAIN

from .conftest import DEVICE_ID, TOKEN


class _Image:
    content = b"\x89PNGdata"
    content_type = "image/png"


@pytest.mark.usefixtures("init_integration")
async def test_setup_unload(
    hass: HomeAssistant, mock_config_entry: MockConfigEntry
) -> None:
    """The entry loads and unloads; actions exist."""
    assert mock_config_entry.state is ConfigEntryState.LOADED
    assert hass.services.has_service(DOMAIN, "send")
    await hass.config_entries.async_unload(mock_config_entry.entry_id)
    assert mock_config_entry.state is ConfigEntryState.NOT_LOADED


async def test_not_ready(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """A TV that is off causes a retry."""
    mock_client.async_check_auth.side_effect = NotifyTvConnectionError()
    mock_config_entry.add_to_hass(hass)
    await hass.config_entries.async_setup(mock_config_entry.entry_id)
    assert mock_config_entry.state is ConfigEntryState.SETUP_RETRY


async def test_auth_failed_starts_reauth(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """A revoked token starts a reauth flow."""
    mock_client.async_check_auth.side_effect = NotifyTvAuthError()
    mock_config_entry.add_to_hass(hass)
    await hass.config_entries.async_setup(mock_config_entry.entry_id)
    assert mock_config_entry.state is ConfigEntryState.SETUP_ERROR
    flows = hass.config_entries.flow.async_progress()
    assert [f["context"]["source"] for f in flows] == ["reauth"]


async def test_notify_entity(
    hass: HomeAssistant,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
    entity_registry: er.EntityRegistry,
) -> None:
    """The notify entity sends message and title."""
    entity = entity_registry.async_get("notify.living_room_tv")
    assert entity is not None
    assert entity.unique_id == DEVICE_ID

    await hass.services.async_call(
        NOTIFY_DOMAIN,
        SERVICE_SEND_MESSAGE,
        {ATTR_ENTITY_ID: "notify.living_room_tv", ATTR_MESSAGE: "Hi", ATTR_TITLE: "T"},
        blocking=True,
    )
    mock_client.async_notify.assert_awaited_once_with(message="Hi", title="T")


@pytest.mark.parametrize(
    ("exc", "match"),
    [
        (NotifyTvConnectionError(), "Could not connect"),
        (NotifyTvOverlayPermissionError(), "Display over other apps"),
        (NotifyTvError("boom"), "boom"),
    ],
)
async def test_notify_entity_errors(
    hass: HomeAssistant,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
    exc: Exception,
    match: str,
) -> None:
    """Failures become Home Assistant errors."""
    mock_client.async_notify.side_effect = exc
    with pytest.raises(HomeAssistantError, match=match):
        await hass.services.async_call(
            NOTIFY_DOMAIN,
            SERVICE_SEND_MESSAGE,
            {ATTR_ENTITY_ID: "notify.living_room_tv", ATTR_MESSAGE: "Hi"},
            blocking=True,
        )


async def test_notify_entity_auth_error_starts_reauth(
    hass: HomeAssistant, mock_client: MagicMock, init_integration: MockConfigEntry
) -> None:
    """A 401 while sending starts reauth."""
    mock_client.async_notify.side_effect = NotifyTvAuthError()
    with pytest.raises(HomeAssistantError):
        await hass.services.async_call(
            NOTIFY_DOMAIN,
            SERVICE_SEND_MESSAGE,
            {ATTR_ENTITY_ID: "notify.living_room_tv", ATTR_MESSAGE: "Hi"},
            blocking=True,
        )
    await hass.async_block_till_done()
    assert hass.config_entries.flow.async_progress()


async def _send(hass: HomeAssistant, entry: MockConfigEntry, **data):
    return await hass.services.async_call(
        DOMAIN,
        "send",
        {"config_entry_id": entry.entry_id, **data},
        blocking=True,
        return_response=True,
    )


async def test_send_message_only(
    hass: HomeAssistant, mock_client: MagicMock, init_integration: MockConfigEntry
) -> None:
    """All simple fields are passed through; color becomes hex."""
    response = await _send(
        hass,
        init_integration,
        message="Laundry",
        title="Washer",
        duration=15,
        position="top_start",
        icon="success",
        color=[255, 0, 16],
        notification_id="washer",
    )
    assert response == {"notification_id": "notif-1"}
    mock_client.async_notify.assert_awaited_once_with(
        message="Laundry",
        title="Washer",
        duration=15.0,
        position="top_start",
        icon="success",
        color="#FF0010",
        notification_id="washer",
        image=None,
        image_filename="image.jpg",
    )


async def test_send_image_path(
    hass: HomeAssistant,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
    tmp_path: Path,
) -> None:
    """An allowed local file is read and sent as bytes."""
    file = tmp_path / "snap.png"
    file.write_bytes(b"pngbytes")
    hass.config.allowlist_external_dirs = {str(tmp_path)}
    await _send(hass, init_integration, message="x", image_path=str(file))
    kwargs = mock_client.async_notify.await_args.kwargs
    assert kwargs["image"] == b"pngbytes"
    assert kwargs["image_filename"] == "snap.png"


async def test_send_image_path_not_allowed(
    hass: HomeAssistant,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
    tmp_path: Path,
) -> None:
    """A path outside the allowlist is refused."""
    file = tmp_path / "snap.png"
    file.write_bytes(b"pngbytes")
    hass.config.allowlist_external_dirs = set()
    with pytest.raises(ServiceValidationError, match="not allowed"):
        await _send(hass, init_integration, message="x", image_path=str(file))
    mock_client.async_notify.assert_not_awaited()


async def test_send_image_path_missing(
    hass: HomeAssistant,
    init_integration: MockConfigEntry,
    tmp_path: Path,
) -> None:
    """A missing allowed file is an error."""
    hass.config.allowlist_external_dirs = {str(tmp_path)}
    with pytest.raises(HomeAssistantError, match="Could not read"):
        await _send(hass, init_integration, image_path=str(tmp_path / "nope.jpg"))


@pytest.mark.parametrize(
    ("entity_id", "target"),
    [("camera.door", "camera"), ("image.door", "image_entity")],
)
async def test_send_image_entity(
    hass: HomeAssistant,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
    entity_id: str,
    target: str,
) -> None:
    """Camera and image entity snapshots are fetched by Home Assistant."""
    getter = AsyncMock(return_value=_Image())
    name = "async_get_camera_image" if target == "camera" else "async_get_image_entity"
    with patch(f"custom_components.notifytv.services.{name}", getter):
        await _send(hass, init_integration, image_entity=entity_id)
    getter.assert_awaited_once_with(hass, entity_id)
    kwargs = mock_client.async_notify.await_args.kwargs
    assert kwargs["image"] == _Image.content
    assert kwargs["image_filename"] == "image.png"


async def test_send_image_entity_failure(
    hass: HomeAssistant, init_integration: MockConfigEntry
) -> None:
    """Snapshot failures are reported."""
    with (
        patch(
            "custom_components.notifytv.services.async_get_camera_image",
            AsyncMock(side_effect=HomeAssistantError("offline")),
        ),
        pytest.raises(HomeAssistantError, match="offline"),
    ):
        await _send(hass, init_integration, image_entity="camera.door")


async def test_send_image_entity_wrong_domain(
    hass: HomeAssistant, init_integration: MockConfigEntry
) -> None:
    """Only camera and image entities are accepted."""
    with pytest.raises(ServiceValidationError, match="not a camera or image"):
        await _send(hass, init_integration, image_entity="light.kitchen")


async def test_send_image_url(
    hass: HomeAssistant,
    aioclient_mock: AiohttpClientMocker,
    mock_client: MagicMock,
    init_integration: MockConfigEntry,
) -> None:
    """Image URLs are downloaded by Home Assistant."""
    aioclient_mock.get(
        "https://example.com/s.jpg",
        content=b"jpg",
        headers={"Content-Type": "image/jpeg"},
    )
    await _send(
        hass, init_integration, image_url="https://example.com/s.jpg", verify_ssl=False
    )
    kwargs = mock_client.async_notify.await_args.kwargs
    assert kwargs["image"] == b"jpg"
    assert kwargs["image_filename"] == "image.jpg"


async def test_send_image_url_failure(
    hass: HomeAssistant,
    aioclient_mock: AiohttpClientMocker,
    init_integration: MockConfigEntry,
) -> None:
    """A failing download is reported."""
    aioclient_mock.get("https://example.com/s.jpg", status=404)
    with pytest.raises(HomeAssistantError, match="Could not download"):
        await _send(hass, init_integration, image_url="https://example.com/s.jpg")


async def test_send_validation(
    hass: HomeAssistant, mock_client: MagicMock, init_integration: MockConfigEntry
) -> None:
    """Invalid combinations and values are rejected."""
    with pytest.raises(vol.Invalid):
        await _send(
            hass,
            init_integration,
            message="x",
            image_entity="camera.door",
            image_url="https://example.com/s.jpg",
        )
    with pytest.raises(vol.Invalid):
        await _send(hass, init_integration, message="x", duration=0)
    with pytest.raises(vol.Invalid):
        await _send(hass, init_integration, message="x", position="middle")
    with pytest.raises(vol.Invalid):
        await _send(hass, init_integration, message="x", image_url="ftp://x/y")
    with pytest.raises(ServiceValidationError, match="Provide a message"):
        await _send(hass, init_integration)
    mock_client.async_notify.assert_not_awaited()


async def test_send_entry_problems(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Unknown and unloaded entries give translated errors."""
    mock_client.async_check_auth.side_effect = NotifyTvConnectionError()
    mock_config_entry.add_to_hass(hass)
    await hass.config_entries.async_setup(mock_config_entry.entry_id)
    with pytest.raises(ServiceValidationError, match="not loaded"):
        await _send(hass, mock_config_entry, message="x")
    with pytest.raises(ServiceValidationError, match="No NotifyTV device"):
        await hass.services.async_call(
            DOMAIN,
            "send",
            {"config_entry_id": "missing", "message": "x"},
            blocking=True,
        )


async def test_send_overlay_permission_error(
    hass: HomeAssistant, mock_client: MagicMock, init_integration: MockConfigEntry
) -> None:
    """A missing overlay permission tells the user how to fix it."""
    mock_client.async_notify.side_effect = NotifyTvOverlayPermissionError()
    with pytest.raises(HomeAssistantError, match="Display over other apps"):
        await _send(hass, init_integration, message="x")


async def test_dismiss(
    hass: HomeAssistant, mock_client: MagicMock, init_integration: MockConfigEntry
) -> None:
    """Dismiss forwards the id."""
    await hass.services.async_call(
        DOMAIN,
        "dismiss",
        {"config_entry_id": init_integration.entry_id, "notification_id": "washer"},
        blocking=True,
    )
    mock_client.async_dismiss.assert_awaited_once_with("washer")

    mock_client.async_dismiss.side_effect = NotifyTvConnectionError()
    with pytest.raises(HomeAssistantError):
        await hass.services.async_call(
            DOMAIN,
            "dismiss",
            {"config_entry_id": init_integration.entry_id, "notification_id": "x"},
            blocking=True,
        )


async def test_diagnostics(
    hass: HomeAssistant,
    hass_client: ClientSessionGenerator,
    init_integration: MockConfigEntry,
) -> None:
    """The token and host are redacted."""
    diag = await get_diagnostics_for_config_entry(hass, hass_client, init_integration)
    assert diag["data"]["token"] == REDACTED
    assert diag["data"]["host"] == REDACTED
    assert TOKEN not in str(diag)
