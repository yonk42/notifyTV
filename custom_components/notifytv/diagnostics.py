"""Diagnostics support for NotifyTV."""

from __future__ import annotations

from typing import Any

from homeassistant.components.diagnostics import async_redact_data
from homeassistant.const import CONF_HOST
from homeassistant.core import HomeAssistant

from . import NotifyTvConfigEntry
from .const import CONF_TOKEN

TO_REDACT = {CONF_TOKEN, CONF_HOST}


async def async_get_config_entry_diagnostics(
    hass: HomeAssistant, entry: NotifyTvConfigEntry
) -> dict[str, Any]:
    """Return diagnostics for a config entry."""
    return {"title": entry.title, "data": async_redact_data(entry.data, TO_REDACT)}
