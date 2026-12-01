"""Config flow for NotifyTV."""

from __future__ import annotations

from collections.abc import Mapping
import logging
from typing import Any

from homeassistant.config_entries import (
    SOURCE_REAUTH,
    ConfigFlow,
    ConfigFlowResult,
)
from homeassistant.const import CONF_HOST, CONF_PORT
from homeassistant.core import HomeAssistant
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.service_info.zeroconf import ZeroconfServiceInfo
import voluptuous as vol

from .api import (
    NotifyTvClient,
    NotifyTvConnectionError,
    NotifyTvError,
    NotifyTvInfo,
    NotifyTvInvalidPin,
    NotifyTvPairingDisabled,
    NotifyTvPairingExpired,
    NotifyTvRateLimited,
)
from .const import CONF_DEVICE_ID, CONF_PIN, CONF_TOKEN, DEFAULT_PORT, DOMAIN

_LOGGER = logging.getLogger(__name__)

USER_SCHEMA = vol.Schema(
    {
        vol.Required(CONF_HOST): str,
        vol.Required(CONF_PORT, default=DEFAULT_PORT): vol.All(
            vol.Coerce(int), vol.Range(min=1, max=65535)
        ),
    }
)
PIN_SCHEMA = vol.Schema({vol.Required(CONF_PIN): str})


def _client_name(hass: HomeAssistant) -> str:
    """Return the name this Home Assistant shows on the TV (max 64 chars)."""
    name = "Home Assistant"
    if hass.config.location_name:
        name = f"{name} ({hass.config.location_name})"
    return name[:64]


class NotifyTvConfigFlow(ConfigFlow, domain=DOMAIN):
    """Handle a config flow for NotifyTV."""

    VERSION = 1

    def __init__(self) -> None:
        """Initialize the flow."""
        self._host = ""
        self._port = DEFAULT_PORT
        self._name = ""
        self._client: NotifyTvClient | None = None
        self._request_id = ""

    async def _async_connect(self, host: str, port: int) -> NotifyTvInfo:
        """Connect to the TV and return its info."""
        self._host = host
        self._port = port
        self._client = NotifyTvClient(async_get_clientsession(self.hass), host, port)
        return await self._client.async_get_info()

    async def _async_start_pairing(self) -> str | None:
        """Make the TV show a new PIN. Returns an error key on failure."""
        assert self._client
        try:
            self._request_id = await self._client.async_start_pairing(
                _client_name(self.hass)
            )
        except NotifyTvConnectionError:
            return "cannot_connect"
        except NotifyTvPairingDisabled:
            return "pairing_disabled"
        except NotifyTvRateLimited:
            return "rate_limited"
        except NotifyTvError:
            _LOGGER.exception("Unexpected error starting pairing")
            return "unknown"
        return None

    async def async_step_user(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Ask for the TV address."""
        errors: dict[str, str] = {}
        if user_input is not None:
            try:
                info = await self._async_connect(
                    user_input[CONF_HOST], user_input[CONF_PORT]
                )
            except NotifyTvConnectionError:
                errors["base"] = "cannot_connect"
            except NotifyTvError:
                _LOGGER.exception("Unexpected error reading device info")
                errors["base"] = "unknown"
            else:
                await self.async_set_unique_id(info.device_id)
                self._abort_if_unique_id_configured(
                    updates={CONF_HOST: self._host, CONF_PORT: self._port}
                )
                self._name = info.name
                if not (error := await self._async_start_pairing()):
                    return await self.async_step_pair()
                errors["base"] = error
        return self.async_show_form(
            step_id="user",
            data_schema=self.add_suggested_values_to_schema(USER_SCHEMA, user_input),
            errors=errors,
        )

    async def async_step_pair(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Ask for the PIN shown on the TV."""
        assert self._client
        errors: dict[str, str] = {}
        placeholders = {"name": self._name, "attempts_left": ""}
        if user_input is not None:
            try:
                result = await self._client.async_confirm_pairing(
                    self._request_id, user_input[CONF_PIN].strip()
                )
            except NotifyTvInvalidPin as err:
                errors["base"] = "invalid_pin"
                placeholders["attempts_left"] = str(err.attempts_left)
            except NotifyTvPairingExpired:
                # Expired or locked: show a fresh PIN on the TV.
                errors["base"] = await self._async_start_pairing() or "pairing_expired"
            except NotifyTvConnectionError:
                errors["base"] = "cannot_connect"
            except NotifyTvRateLimited:
                errors["base"] = "rate_limited"
            except NotifyTvError:
                _LOGGER.exception("Unexpected error confirming pairing")
                errors["base"] = "unknown"
            else:
                return await self._async_finish(result.device_id, result.token)
        return self.async_show_form(
            step_id="pair",
            data_schema=PIN_SCHEMA,
            errors=errors,
            description_placeholders=placeholders,
        )

    async def _async_finish(self, device_id: str, token: str) -> ConfigFlowResult:
        """Create the entry, or update it when re-authenticating."""
        await self.async_set_unique_id(device_id)
        if self.source == SOURCE_REAUTH:
            self._abort_if_unique_id_mismatch(reason="wrong_device")
            return self.async_update_reload_and_abort(
                self._get_reauth_entry(), data_updates={CONF_TOKEN: token}
            )
        self._abort_if_unique_id_configured(
            updates={CONF_HOST: self._host, CONF_PORT: self._port}
        )
        return self.async_create_entry(
            title=self._name,
            data={
                CONF_HOST: self._host,
                CONF_PORT: self._port,
                CONF_TOKEN: token,
                CONF_DEVICE_ID: device_id,
            },
        )

    async def async_step_zeroconf(
        self, discovery_info: ZeroconfServiceInfo
    ) -> ConfigFlowResult:
        """Handle a discovered TV."""
        properties = discovery_info.properties
        if not (device_id := properties.get("id")):
            return self.async_abort(reason="invalid_discovery")
        await self.async_set_unique_id(device_id)
        self._abort_if_unique_id_configured(
            updates={CONF_HOST: discovery_info.host, CONF_PORT: discovery_info.port}
        )
        self._host = discovery_info.host
        self._port = discovery_info.port or DEFAULT_PORT
        self._name = properties.get("name") or discovery_info.name.split(".")[0]
        self._client = NotifyTvClient(
            async_get_clientsession(self.hass), self._host, self._port
        )
        self.context["title_placeholders"] = {"name": self._name}
        return await self.async_step_zeroconf_confirm()

    async def async_step_zeroconf_confirm(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Confirm adding a discovered TV, then start pairing."""
        errors: dict[str, str] = {}
        if user_input is not None:
            if not (error := await self._async_start_pairing()):
                return await self.async_step_pair()
            errors["base"] = error
        return self.async_show_form(
            step_id="zeroconf_confirm",
            description_placeholders={"name": self._name},
            errors=errors,
        )

    async def async_step_reauth(
        self, entry_data: Mapping[str, Any]
    ) -> ConfigFlowResult:
        """Handle a revoked or unknown token."""
        return await self.async_step_reauth_confirm()

    async def async_step_reauth_confirm(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Ask to pair again."""
        entry = self._get_reauth_entry()
        errors: dict[str, str] = {}
        if user_input is not None:
            try:
                info = await self._async_connect(
                    entry.data[CONF_HOST], entry.data[CONF_PORT]
                )
            except NotifyTvConnectionError:
                errors["base"] = "cannot_connect"
            except NotifyTvError:
                errors["base"] = "unknown"
            else:
                self._name = info.name
                if not (error := await self._async_start_pairing()):
                    return await self.async_step_pair()
                errors["base"] = error
        return self.async_show_form(
            step_id="reauth_confirm",
            description_placeholders={"name": entry.title},
            errors=errors,
        )

    async def async_step_reconfigure(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Change the host or port of the TV."""
        entry = self._get_reconfigure_entry()
        errors: dict[str, str] = {}
        if user_input is not None:
            try:
                info = await self._async_connect(
                    user_input[CONF_HOST], user_input[CONF_PORT]
                )
            except NotifyTvConnectionError:
                errors["base"] = "cannot_connect"
            except NotifyTvError:
                _LOGGER.exception("Unexpected error reading device info")
                errors["base"] = "unknown"
            else:
                await self.async_set_unique_id(info.device_id)
                self._abort_if_unique_id_mismatch(reason="wrong_device")
                return self.async_update_reload_and_abort(
                    entry,
                    data_updates={CONF_HOST: self._host, CONF_PORT: self._port},
                )
        return self.async_show_form(
            step_id="reconfigure",
            data_schema=self.add_suggested_values_to_schema(
                USER_SCHEMA, user_input or entry.data
            ),
            errors=errors,
        )
