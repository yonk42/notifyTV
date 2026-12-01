"""Tests for the NotifyTV config flow."""

from ipaddress import ip_address
from unittest.mock import MagicMock

from homeassistant import config_entries
from homeassistant.const import CONF_HOST, CONF_PORT
from homeassistant.core import HomeAssistant
from homeassistant.data_entry_flow import FlowResultType
from homeassistant.helpers.service_info.zeroconf import ZeroconfServiceInfo
import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry

from custom_components.notifytv.api import (
    NotifyTvConnectionError,
    NotifyTvInvalidPin,
    NotifyTvPairingDisabled,
    NotifyTvPairingExpired,
    NotifyTvRateLimited,
)
from custom_components.notifytv.const import CONF_DEVICE_ID, CONF_TOKEN, DOMAIN

from .conftest import DEVICE_ID, HOST, INFO, PAIRING, TOKEN

USER_INPUT = {CONF_HOST: "192.168.1.60", CONF_PORT: 7979}

ZEROCONF = ZeroconfServiceInfo(
    ip_address=ip_address("192.168.1.99"),
    ip_addresses=[ip_address("192.168.1.99")],
    hostname="tv.local.",
    name="Living Room TV._notifytv._tcp.local.",
    port=7979,
    properties={"id": DEVICE_ID, "api": "1", "name": "Living Room TV"},
    type="_notifytv._tcp.local.",
)


async def _start_user(hass: HomeAssistant):
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_USER}
    )
    return await hass.config_entries.flow.async_configure(result["flow_id"], USER_INPUT)


@pytest.mark.usefixtures("mock_client")
async def test_user_flow(hass: HomeAssistant, mock_client: MagicMock) -> None:
    """Happy path creates an entry."""
    result = await _start_user(hass)
    assert result["type"] is FlowResultType.FORM
    assert result["step_id"] == "pair"
    assert result["description_placeholders"]["name"] == "Living Room TV"
    mock_client.async_start_pairing.assert_awaited_once_with(
        "Home Assistant (test home)"
    )

    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": " 123456 "}
    )
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert result["title"] == "Living Room TV"
    assert result["data"] == {
        CONF_HOST: "192.168.1.60",
        CONF_PORT: 7979,
        CONF_TOKEN: TOKEN,
        CONF_DEVICE_ID: DEVICE_ID,
    }
    assert result["result"].unique_id == DEVICE_ID
    mock_client.async_confirm_pairing.assert_awaited_once_with("req-1", "123456")


async def test_wrong_then_right_pin(
    hass: HomeAssistant, mock_client: MagicMock
) -> None:
    """A wrong PIN shows the attempts left, then a correct PIN succeeds."""
    result = await _start_user(hass)
    mock_client.async_confirm_pairing.side_effect = NotifyTvInvalidPin(3)
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "000000"}
    )
    assert result["type"] is FlowResultType.FORM
    assert result["errors"] == {"base": "invalid_pin"}
    assert result["description_placeholders"]["attempts_left"] == "3"

    mock_client.async_confirm_pairing.side_effect = None
    mock_client.async_confirm_pairing.return_value = PAIRING
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["type"] is FlowResultType.CREATE_ENTRY


async def test_pairing_expired_restarts(
    hass: HomeAssistant, mock_client: MagicMock
) -> None:
    """An expired pairing automatically requests a new PIN."""
    result = await _start_user(hass)
    mock_client.async_confirm_pairing.side_effect = NotifyTvPairingExpired()
    mock_client.async_start_pairing.return_value = "req-2"
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["errors"] == {"base": "pairing_expired"}
    assert mock_client.async_start_pairing.await_count == 2

    mock_client.async_confirm_pairing.side_effect = None
    mock_client.async_confirm_pairing.return_value = PAIRING
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "654321"}
    )
    assert result["type"] is FlowResultType.CREATE_ENTRY
    mock_client.async_confirm_pairing.assert_awaited_with("req-2", "654321")


async def test_pairing_expired_and_now_disabled(
    hass: HomeAssistant, mock_client: MagicMock
) -> None:
    """Restarting pairing after expiry reports a disabled pairing."""
    result = await _start_user(hass)
    mock_client.async_confirm_pairing.side_effect = NotifyTvPairingExpired()
    mock_client.async_start_pairing.side_effect = NotifyTvPairingDisabled()
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["errors"] == {"base": "pairing_disabled"}


@pytest.mark.parametrize(
    ("exc", "error"),
    [
        (NotifyTvPairingDisabled(), "pairing_disabled"),
        (NotifyTvRateLimited(), "rate_limited"),
        (NotifyTvConnectionError(), "cannot_connect"),
    ],
)
async def test_user_start_pairing_errors(
    hass: HomeAssistant, mock_client: MagicMock, exc: Exception, error: str
) -> None:
    """Errors when starting pairing are shown on the user form and recoverable."""
    mock_client.async_start_pairing.side_effect = exc
    result = await _start_user(hass)
    assert result["step_id"] == "user"
    assert result["errors"] == {"base": error}

    mock_client.async_start_pairing.side_effect = None
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], USER_INPUT
    )
    assert result["step_id"] == "pair"


async def test_user_cannot_connect(hass: HomeAssistant, mock_client: MagicMock) -> None:
    """A TV that cannot be reached shows an error, then recovers."""
    mock_client.async_get_info.side_effect = NotifyTvConnectionError()
    result = await _start_user(hass)
    assert result["errors"] == {"base": "cannot_connect"}

    mock_client.async_get_info.side_effect = None
    mock_client.async_get_info.return_value = INFO
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], USER_INPUT
    )
    assert result["step_id"] == "pair"


async def test_user_already_configured_updates_host(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Adding a known TV aborts and updates its address."""
    mock_config_entry.add_to_hass(hass)
    result = await _start_user(hass)
    assert result["type"] is FlowResultType.ABORT
    assert result["reason"] == "already_configured"
    assert mock_config_entry.data[CONF_HOST] == "192.168.1.60"


async def test_zeroconf_flow(hass: HomeAssistant, mock_client: MagicMock) -> None:
    """Discovery leads to confirmation, pairing and an entry."""
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_ZEROCONF}, data=ZEROCONF
    )
    assert result["step_id"] == "zeroconf_confirm"
    assert result["description_placeholders"] == {"name": "Living Room TV"}

    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    assert result["step_id"] == "pair"
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert result["data"][CONF_HOST] == "192.168.1.99"


async def test_zeroconf_confirm_pairing_disabled(
    hass: HomeAssistant, mock_client: MagicMock
) -> None:
    """Disabled pairing is reported on the confirm step."""
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_ZEROCONF}, data=ZEROCONF
    )
    mock_client.async_start_pairing.side_effect = NotifyTvPairingDisabled()
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    assert result["step_id"] == "zeroconf_confirm"
    assert result["errors"] == {"base": "pairing_disabled"}


async def test_zeroconf_updates_existing_entry(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """A changed IP of a configured TV heals the entry."""
    mock_config_entry.add_to_hass(hass)
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_ZEROCONF}, data=ZEROCONF
    )
    assert result["type"] is FlowResultType.ABORT
    assert result["reason"] == "already_configured"
    assert mock_config_entry.data[CONF_HOST] == "192.168.1.99"


async def test_zeroconf_without_id(hass: HomeAssistant) -> None:
    """Discovery without an id aborts."""
    info = ZeroconfServiceInfo(
        ip_address=ZEROCONF.ip_address,
        ip_addresses=ZEROCONF.ip_addresses,
        hostname="tv.local.",
        name="TV._notifytv._tcp.local.",
        port=7979,
        properties={},
        type="_notifytv._tcp.local.",
    )
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_ZEROCONF}, data=info
    )
    assert result["reason"] == "invalid_discovery"


async def test_reauth(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Re-pairing stores the new token."""
    mock_config_entry.add_to_hass(hass)
    result = await mock_config_entry.start_reauth_flow(hass)
    assert result["step_id"] == "reauth_confirm"

    new = PAIRING.__class__("ntv_new", "c2", DEVICE_ID, "Living Room TV")
    mock_client.async_confirm_pairing.return_value = new
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    assert result["step_id"] == "pair"
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["type"] is FlowResultType.ABORT
    assert result["reason"] == "reauth_successful"
    assert mock_config_entry.data[CONF_TOKEN] == "ntv_new"
    assert mock_config_entry.data[CONF_HOST] == HOST


async def test_reauth_wrong_device(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Re-pairing with a different TV aborts."""
    mock_config_entry.add_to_hass(hass)
    result = await mock_config_entry.start_reauth_flow(hass)
    mock_client.async_confirm_pairing.return_value = PAIRING.__class__(
        "t", "c", "other-device", "Other"
    )
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {"pin": "123456"}
    )
    assert result["reason"] == "wrong_device"
    assert mock_config_entry.data[CONF_TOKEN] == TOKEN


async def test_reauth_cannot_connect(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """An unreachable TV keeps the reauth form open with an error."""
    mock_config_entry.add_to_hass(hass)
    result = await mock_config_entry.start_reauth_flow(hass)
    mock_client.async_get_info.side_effect = NotifyTvConnectionError()
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    assert result["step_id"] == "reauth_confirm"
    assert result["errors"] == {"base": "cannot_connect"}


async def test_reconfigure(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Host and port can be changed."""
    mock_config_entry.add_to_hass(hass)
    result = await mock_config_entry.start_reconfigure_flow(hass)
    assert result["step_id"] == "reconfigure"
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {CONF_HOST: "10.0.0.5", CONF_PORT: 8000}
    )
    assert result["type"] is FlowResultType.ABORT
    assert result["reason"] == "reconfigure_successful"
    assert mock_config_entry.data[CONF_HOST] == "10.0.0.5"
    assert mock_config_entry.data[CONF_PORT] == 8000


async def test_reconfigure_wrong_device_and_errors(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> None:
    """Reconfiguring to another TV is refused; unreachable shows an error."""
    mock_config_entry.add_to_hass(hass)
    result = await mock_config_entry.start_reconfigure_flow(hass)
    mock_client.async_get_info.side_effect = NotifyTvConnectionError()
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {CONF_HOST: "10.0.0.5", CONF_PORT: 8000}
    )
    assert result["errors"] == {"base": "cannot_connect"}

    mock_client.async_get_info.side_effect = None
    mock_client.async_get_info.return_value = INFO.__class__(
        "other", "Other", None, 1, True
    )
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {CONF_HOST: "10.0.0.5", CONF_PORT: 8000}
    )
    assert result["reason"] == "wrong_device"
    assert mock_config_entry.data[CONF_HOST] == HOST
