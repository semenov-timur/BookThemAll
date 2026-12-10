import asyncio
from unittest.mock import AsyncMock, patch

import pytest

from bot.api import ApiClient, ApiError, Health
from bot.main import wait_for_backend


def test_startup_retries_until_backend_is_ready() -> None:
    api = AsyncMock(spec=ApiClient)
    api.health.side_effect = [
        ApiError("SERVICE_UNAVAILABLE"),
        ApiError("SERVICE_UNAVAILABLE", 503),
        Health(status="UP"),
    ]
    with patch("bot.main.asyncio.sleep", new_callable=AsyncMock) as delay:
        asyncio.run(wait_for_backend(api))
    assert api.health.await_count == 3
    assert delay.await_count == 2


def test_startup_stops_after_five_failed_attempts() -> None:
    api = AsyncMock(spec=ApiClient)
    api.health.side_effect = ApiError("SERVICE_UNAVAILABLE")
    with patch("bot.main.asyncio.sleep", new_callable=AsyncMock) as delay:
        with pytest.raises(SystemExit, match="Сервер API не готов"):
            asyncio.run(wait_for_backend(api))
    assert api.health.await_count == 5
    assert delay.await_count == 4
