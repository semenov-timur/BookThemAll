"""Запуск одного процесса long polling и его зависимости."""

import asyncio
from datetime import UTC, datetime
from zoneinfo import ZoneInfo

import aiohttp
from aiogram import Bot, Dispatcher
from aiogram.fsm.storage.memory import MemoryStorage, SimpleEventIsolation
from aiogram.fsm.strategy import FSMStrategy
from aiogram.utils.token import TokenValidationError, validate_token

from bot.api import ApiClient, ApiError
from bot.config import load_settings
from bot.handlers import Clock, build_router


def build_dispatcher(
    timezone: ZoneInfo | None = None, clock: Clock | None = None
) -> Dispatcher:
    dispatcher = Dispatcher(
        storage=MemoryStorage(),
        events_isolation=SimpleEventIsolation(),
        fsm_strategy=FSMStrategy.USER_IN_CHAT,
        timezone=timezone or ZoneInfo("Europe/Moscow"),
        clock=clock or (lambda: datetime.now(UTC)),
    )
    dispatcher.include_router(build_router())
    return dispatcher


async def wait_for_backend(api: ApiClient) -> None:
    for attempt in range(5):
        try:
            await api.health()
            return
        except ApiError:
            if attempt < 4:
                await asyncio.sleep(2)
    raise SystemExit("Сервер API не готов. Проверьте BACKEND_URL и сервер.")


async def run() -> None:
    try:
        settings = load_settings()
        validate_token(settings.bot_token)
    except (ValueError, TokenValidationError):
        raise SystemExit(
            "Проверьте BOT_TOKEN, BOT_SERVICE_TOKEN, "
            "BACKEND_URL и APP_TIME_ZONE."
        ) from None

    async with (
        Bot(settings.bot_token) as bot,
        aiohttp.ClientSession(
            timeout=aiohttp.ClientTimeout(total=10)
        ) as session,
    ):
        api = ApiClient(session, settings.backend_url, settings.service_token)
        await wait_for_backend(api)
        dispatcher = build_dispatcher(settings.timezone)
        await dispatcher.start_polling(
            bot,
            api=api,
            close_bot_session=False,
        )


def main() -> None:
    asyncio.run(run())
