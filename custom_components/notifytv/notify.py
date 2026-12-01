"""Notify platform for NotifyTV."""

from __future__ import annotations

from homeassistant.components.notify import NotifyEntity, NotifyEntityFeature
from homeassistant.core import HomeAssistant
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from . import NotifyTvConfigEntry
from .api import NotifyTvError
from .const import CONF_DEVICE_ID, DOMAIN
from .errors import api_error

PARALLEL_UPDATES = 0


async def async_setup_entry(
    hass: HomeAssistant,
    entry: NotifyTvConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Set up the notify entity."""
    async_add_entities([NotifyTvNotifyEntity(entry)])


class NotifyTvNotifyEntity(NotifyEntity):
    """Notify entity showing messages on the TV."""

    _attr_has_entity_name = True
    _attr_name = None
    _attr_supported_features = NotifyEntityFeature.TITLE

    def __init__(self, entry: NotifyTvConfigEntry) -> None:
        """Initialize the entity."""
        self._entry = entry
        device_id = entry.data[CONF_DEVICE_ID]
        self._attr_unique_id = device_id
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, device_id)},
            name=entry.title,
            manufacturer="NotifyTV",
            model="Android TV",
        )

    async def async_send_message(self, message: str, title: str | None = None) -> None:
        """Show a notification on the TV."""
        try:
            await self._entry.runtime_data.async_notify(message=message, title=title)
        except NotifyTvError as err:
            raise api_error(self.hass, self._entry, err) from err
