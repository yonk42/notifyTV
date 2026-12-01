"""Actions (services) of the NotifyTV integration."""

from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any

import aiohttp
from homeassistant.components.camera import async_get_image as async_get_camera_image
from homeassistant.components.image import async_get_image as async_get_image_entity
from homeassistant.config_entries import ConfigEntryState
from homeassistant.core import (
    HomeAssistant,
    ServiceCall,
    ServiceResponse,
    SupportsResponse,
)
from homeassistant.exceptions import HomeAssistantError, ServiceValidationError
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.network import NoURLAvailableError, get_url
import voluptuous as vol

from .api import NotifyTvError
from .const import (
    ATTR_COLOR,
    ATTR_CONFIG_ENTRY_ID,
    ATTR_DURATION,
    ATTR_ICON,
    ATTR_IMAGE_ENTITY,
    ATTR_IMAGE_PATH,
    ATTR_IMAGE_URL,
    ATTR_MESSAGE,
    ATTR_NOTIFICATION_ID,
    ATTR_POSITION,
    ATTR_TITLE,
    ATTR_VERIFY_SSL,
    DOMAIN,
    ICONS,
    POSITIONS,
)
from .errors import api_error

SERVICE_SEND = "send"
SERVICE_DISMISS = "dismiss"

MAX_IMAGE_BYTES = 10 * 1024 * 1024
DOWNLOAD_TIMEOUT = 10
EXTENSIONS = {
    "image/jpeg": "jpg",
    "image/png": "png",
    "image/webp": "webp",
    "image/gif": "gif",
}

SEND_SCHEMA = vol.All(
    cv.has_at_most_one_key(ATTR_IMAGE_ENTITY, ATTR_IMAGE_URL, ATTR_IMAGE_PATH),
    vol.Schema(
        {
            vol.Required(ATTR_CONFIG_ENTRY_ID): cv.string,
            vol.Optional(ATTR_MESSAGE): cv.string,
            vol.Optional(ATTR_TITLE): cv.string,
            vol.Optional(ATTR_DURATION): vol.All(
                vol.Coerce(float), vol.Range(min=1, max=300)
            ),
            vol.Optional(ATTR_POSITION): vol.In(POSITIONS),
            vol.Optional(ATTR_ICON): vol.In(ICONS),
            vol.Optional(ATTR_COLOR): vol.All(
                vol.ExactSequence((cv.byte, cv.byte, cv.byte)), vol.Coerce(tuple)
            ),
            vol.Optional(ATTR_NOTIFICATION_ID): vol.All(cv.string, vol.Length(max=64)),
            vol.Optional(ATTR_IMAGE_ENTITY): cv.entity_id,
            vol.Optional(ATTR_IMAGE_URL): vol.All(
                cv.string, vol.Match(r"^(https?://|/)", msg="Invalid image URL")
            ),
            vol.Optional(ATTR_IMAGE_PATH): cv.string,
            vol.Optional(ATTR_VERIFY_SSL, default=True): cv.boolean,
        }
    ),
)

DISMISS_SCHEMA = vol.Schema(
    {
        vol.Required(ATTR_CONFIG_ENTRY_ID): cv.string,
        vol.Required(ATTR_NOTIFICATION_ID): cv.string,
    }
)


def _error(key: str, **placeholders: str) -> HomeAssistantError:
    """Create a translated error."""
    return HomeAssistantError(
        translation_domain=DOMAIN,
        translation_key=key,
        translation_placeholders=placeholders,
    )


def _validation_error(key: str, **placeholders: str) -> ServiceValidationError:
    """Create a translated validation error."""
    return ServiceValidationError(
        translation_domain=DOMAIN,
        translation_key=key,
        translation_placeholders=placeholders,
    )


def _get_entry(hass: HomeAssistant, entry_id: str) -> Any:
    """Return the loaded config entry for the given id."""
    entry = hass.config_entries.async_get_entry(entry_id)
    if entry is None or entry.domain != DOMAIN:
        raise _validation_error("entry_not_found", entry_id=entry_id)
    if entry.state is not ConfigEntryState.LOADED:
        raise _validation_error("entry_not_loaded", name=entry.title)
    return entry


def _filename(content_type: str | None) -> str:
    """Return an image filename matching the content type."""
    ext = EXTENSIONS.get((content_type or "").split(";")[0].strip().lower(), "jpg")
    return f"image.{ext}"


def _read_file(hass: HomeAssistant, path: str) -> bytes:
    """Read an allowed local file (runs in the executor)."""
    if not hass.config.is_allowed_path(path):
        raise _validation_error("path_not_allowed", path=path)
    file = Path(path)
    try:
        if file.stat().st_size > MAX_IMAGE_BYTES:
            raise _validation_error("image_too_large")
        return file.read_bytes()
    except OSError as err:
        raise _error("image_path_failed", path=path, error=str(err)) from err


async def _fetch_url(
    hass: HomeAssistant, url: str, verify_ssl: bool
) -> tuple[bytes, str]:
    """Download an image URL with Home Assistant's own session."""
    if url.startswith("/"):
        try:
            url = f"{get_url(hass)}{url}"
        except NoURLAvailableError as err:
            raise _validation_error("no_instance_url") from err
    session = async_get_clientsession(hass, verify_ssl=verify_ssl)
    try:
        async with asyncio.timeout(DOWNLOAD_TIMEOUT), session.get(url) as response:
            response.raise_for_status()
            data = await response.content.read(MAX_IMAGE_BYTES + 1)
            content_type = response.content_type
    except (TimeoutError, aiohttp.ClientError) as err:
        raise _error("image_url_failed", url=url, error=str(err)) from err
    if len(data) > MAX_IMAGE_BYTES:
        raise _validation_error("image_too_large")
    return data, _filename(content_type)


async def _fetch_entity(hass: HomeAssistant, entity_id: str) -> tuple[bytes, str]:
    """Fetch a snapshot from a camera or image entity."""
    domain = entity_id.split(".", 1)[0]
    getter = {"camera": async_get_camera_image, "image": async_get_image_entity}.get(
        domain
    )
    if getter is None:
        raise _validation_error("image_entity_domain", entity_id=entity_id)
    try:
        image = await getter(hass, entity_id)
    except HomeAssistantError as err:
        raise _error(
            "image_entity_failed", entity_id=entity_id, error=str(err)
        ) from err
    return image.content, _filename(image.content_type)


async def _async_send(call: ServiceCall) -> ServiceResponse:
    """Handle notifytv.send."""
    data = call.data
    hass = call.hass
    entry = _get_entry(hass, data[ATTR_CONFIG_ENTRY_ID])

    image: bytes | None = None
    filename = "image.jpg"
    if entity_id := data.get(ATTR_IMAGE_ENTITY):
        image, filename = await _fetch_entity(hass, entity_id)
    elif url := data.get(ATTR_IMAGE_URL):
        image, filename = await _fetch_url(hass, url, data[ATTR_VERIFY_SSL])
    elif path := data.get(ATTR_IMAGE_PATH):
        image = await hass.async_add_executor_job(_read_file, hass, path)
        filename = Path(path).name
    if image is None and not (data.get(ATTR_MESSAGE) or data.get(ATTR_TITLE)):
        raise _validation_error("content_required")

    color = data.get(ATTR_COLOR)
    try:
        notification_id = await entry.runtime_data.async_notify(
            message=data.get(ATTR_MESSAGE),
            title=data.get(ATTR_TITLE),
            duration=data.get(ATTR_DURATION),
            position=data.get(ATTR_POSITION),
            icon=data.get(ATTR_ICON),
            color="#{:02X}{:02X}{:02X}".format(*color) if color else None,
            notification_id=data.get(ATTR_NOTIFICATION_ID),
            image=image,
            image_filename=filename,
        )
    except NotifyTvError as err:
        raise api_error(hass, entry, err) from err
    return {"notification_id": notification_id} if call.return_response else None


async def _async_dismiss(call: ServiceCall) -> None:
    """Handle notifytv.dismiss."""
    entry = _get_entry(call.hass, call.data[ATTR_CONFIG_ENTRY_ID])
    try:
        await entry.runtime_data.async_dismiss(call.data[ATTR_NOTIFICATION_ID])
    except NotifyTvError as err:
        raise api_error(call.hass, entry, err) from err


def async_setup_services(hass: HomeAssistant) -> None:
    """Register the NotifyTV actions."""
    hass.services.async_register(
        DOMAIN,
        SERVICE_SEND,
        _async_send,
        schema=SEND_SCHEMA,
        supports_response=SupportsResponse.OPTIONAL,
    )
    hass.services.async_register(
        DOMAIN, SERVICE_DISMISS, _async_dismiss, schema=DISMISS_SCHEMA
    )
