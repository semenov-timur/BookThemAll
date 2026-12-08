"""Настройки одного процесса Telegram-бота."""

import os
from collections.abc import Mapping
from dataclasses import dataclass, field
from urllib.parse import urlsplit
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError


@dataclass(frozen=True)
class Settings:
    bot_token: str = field(repr=False)
    service_token: str = field(repr=False)
    backend_url: str
    timezone: ZoneInfo


def load_settings(env: Mapping[str, str] | None = None) -> Settings:
    if env is None:
        env = os.environ
    bot_token = env.get("BOT_TOKEN", "").strip()
    service_token = env.get("BOT_SERVICE_TOKEN", "").strip()
    if not bot_token or not service_token:
        raise ValueError("Задайте BOT_TOKEN и BOT_SERVICE_TOKEN.")
    backend_url = env.get("BACKEND_URL", "http://127.0.0.1:8080")
    try:
        url = urlsplit(backend_url)
        if (
            url.scheme not in {"http", "https"}
            or not url.hostname
            or url.username is not None
            or url.password is not None
            or url.path not in {"", "/"}
            or url.query
            or url.fragment
        ):
            raise ValueError
        # Проверка диапазона порта.
        _ = url.port
    except ValueError:
        raise ValueError("Некорректный BACKEND_URL.") from None
    try:
        timezone = ZoneInfo(env.get("APP_TIME_ZONE", "Europe/Moscow"))
    except (ZoneInfoNotFoundError, ValueError):
        raise ValueError("Некорректный APP_TIME_ZONE.") from None
    return Settings(
        bot_token, service_token, backend_url.rstrip("/"), timezone
    )
