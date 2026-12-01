"""Constants for the NotifyTV integration."""

from typing import Final

DOMAIN: Final = "notifytv"

CONF_DEVICE_ID: Final = "device_id"
CONF_TOKEN: Final = "token"
CONF_PIN: Final = "pin"
DEFAULT_PORT: Final = 7979

ATTR_CONFIG_ENTRY_ID: Final = "config_entry_id"
ATTR_MESSAGE: Final = "message"
ATTR_TITLE: Final = "title"
ATTR_DURATION: Final = "duration"
ATTR_POSITION: Final = "position"
ATTR_ICON: Final = "icon"
ATTR_COLOR: Final = "color"
ATTR_NOTIFICATION_ID: Final = "notification_id"
ATTR_IMAGE_ENTITY: Final = "image_entity"
ATTR_IMAGE_URL: Final = "image_url"
ATTR_IMAGE_PATH: Final = "image_path"
ATTR_VERIFY_SSL: Final = "verify_ssl"

POSITIONS: Final = ["top_end", "top_start", "bottom_end", "bottom_start"]
ICONS: Final = [
    "info",
    "success",
    "warning",
    "error",
    "doorbell",
    "camera",
    "home",
    "message",
    "phone",
    "calendar",
    "weather",
    "lock",
]
