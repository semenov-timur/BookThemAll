"""Запуск одного процесса long polling и его зависимости."""

import asyncio

import aiohttp
from aiogram import Bot, Dispatcher
from aiogram.fsm.storage.memory import MemoryStorage, SimpleEventIsolation
from aiogram.fsm.strategy import FSMStrategy
from aiogram.utils.token import TokenValidationError, validate_token

from bot.api import ApiClient
from bot.config import load_settings
from bot.handlers import build_router


def build_dispatcher() -> Dispatcher:
    dispatcher = Dispatcher(
        storage=MemoryStorage(),
        events_isolation=SimpleEventIsolation(),
        fsm_strategy=FSMStrategy.USER_IN_CHAT,
    )
    dispatcher.include_router(build_router())
    return dispatcher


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
        dispatcher = build_dispatcher()
        await dispatcher.start_polling(
            bot,
            api=api,
            timezone=settings.timezone,
            close_bot_session=False,
        )


def main() -> None:
    asyncio.run(run())
