"""Fixtures for NotifyTV tests."""

from collections.abc import Generator
from unittest.mock import AsyncMock, MagicMock, patch

from homeassistant.const import CONF_HOST, CONF_PORT
from homeassistant.core import HomeAssistant
import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry

from custom_components.notifytv.api import NotifyTvInfo, PairingResult
from custom_components.notifytv.const import CONF_DEVICE_ID, CONF_TOKEN, DOMAIN

DEVICE_ID = "3f0c1e7a-0000-4000-8000-000000000001"
HOST = "192.168.1.50"
TOKEN = "ntv_secret"

INFO = NotifyTvInfo(DEVICE_ID, "Living Room TV", "0.1.0", 1, True)
PAIRING = PairingResult(TOKEN, "client-1", DEVICE_ID, "Living Room TV")


@pytest.fixture(autouse=True)
def auto_enable_custom_integrations(enable_custom_integrations: None) -> None:
    """Enable loading the custom integration."""


@pytest.fixture
def mock_client() -> Generator[MagicMock]:
    """Patch the client everywhere it is constructed."""
    with (
        patch("custom_components.notifytv.NotifyTvClient", autospec=True) as cls,
        patch("custom_components.notifytv.config_flow.NotifyTvClient", cls),
    ):
        client = cls.return_value
        client.async_get_info = AsyncMock(return_value=INFO)
        client.async_start_pairing = AsyncMock(return_value="req-1")
        client.async_confirm_pairing = AsyncMock(return_value=PAIRING)
        client.async_check_auth = AsyncMock(return_value=None)
        client.async_notify = AsyncMock(return_value="notif-1")
        client.async_dismiss = AsyncMock(return_value=None)
        yield client


@pytest.fixture
def mock_config_entry() -> MockConfigEntry:
    """Return a config entry."""
    return MockConfigEntry(
        domain=DOMAIN,
        title="Living Room TV",
        unique_id=DEVICE_ID,
        data={
            CONF_HOST: HOST,
            CONF_PORT: 7979,
            CONF_TOKEN: TOKEN,
            CONF_DEVICE_ID: DEVICE_ID,
        },
    )


@pytest.fixture
async def init_integration(
    hass: HomeAssistant, mock_client: MagicMock, mock_config_entry: MockConfigEntry
) -> MockConfigEntry:
    """Set up the integration."""
    mock_config_entry.add_to_hass(hass)
    await hass.config_entries.async_setup(mock_config_entry.entry_id)
    await hass.async_block_till_done()
    return mock_config_entry
