"""Translate client errors into Home Assistant errors."""

from __future__ import annotations

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.exceptions import HomeAssistantError

from .api import (
    NotifyTvAuthError,
    NotifyTvConnectionError,
    NotifyTvError,
    NotifyTvOverlayPermissionError,
)
from .const import DOMAIN


def api_error(
    hass: HomeAssistant, entry: ConfigEntry, err: NotifyTvError
) -> HomeAssistantError:
    """Return the Home Assistant error for an API error (starts reauth if needed)."""
    placeholders = {"name": entry.title}
    if isinstance(err, NotifyTvAuthError):
        entry.async_start_reauth(hass)
        key = "auth_failed"
    elif isinstance(err, NotifyTvConnectionError):
        key = "cannot_connect"
    elif isinstance(err, NotifyTvOverlayPermissionError):
        key = "overlay_permission_missing"
    else:
        key = "request_failed"
        placeholders["error"] = str(err)
    return HomeAssistantError(
        translation_domain=DOMAIN,
        translation_key=key,
        translation_placeholders=placeholders,
    )
