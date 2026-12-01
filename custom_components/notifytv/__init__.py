"""The NotifyTV integration."""

from __future__ import annotations

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import CONF_HOST, CONF_PORT, Platform
from homeassistant.core import HomeAssistant
from homeassistant.exceptions import ConfigEntryAuthFailed, ConfigEntryNotReady
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.typing import ConfigType

from .api import NotifyTvAuthError, NotifyTvClient, NotifyTvConnectionError
from .const import CONF_TOKEN, DOMAIN
from .services import async_setup_services

PLATFORMS: list[Platform] = [Platform.NOTIFY]

type NotifyTvConfigEntry = ConfigEntry[NotifyTvClient]


async def async_setup(hass: HomeAssistant, config: ConfigType) -> bool:
    """Set up the NotifyTV actions."""
    async_setup_services(hass)
    return True


async def async_setup_entry(hass: HomeAssistant, entry: NotifyTvConfigEntry) -> bool:
    """Set up NotifyTV from a config entry."""
    client = NotifyTvClient(
        async_get_clientsession(hass),
        entry.data[CONF_HOST],
        entry.data[CONF_PORT],
        entry.data[CONF_TOKEN],
    )
    try:
        await client.async_check_auth()
    except NotifyTvAuthError as err:
        raise ConfigEntryAuthFailed(
            translation_domain=DOMAIN,
            translation_key="auth_failed",
            translation_placeholders={"name": entry.title},
        ) from err
    except NotifyTvConnectionError as err:
        raise ConfigEntryNotReady(
            translation_domain=DOMAIN,
            translation_key="cannot_connect",
            translation_placeholders={"name": entry.title},
        ) from err

    entry.runtime_data = client
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: NotifyTvConfigEntry) -> bool:
    """Unload a config entry."""
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
