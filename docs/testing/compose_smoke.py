"""Проверка запуска Compose только с отдельным демонстрационным каталогом.

Передать файл через stdin контейнеру bot, аргумент create или restore.
Вызовы выполняются от одного синтетического клиента.
"""

import argparse
import asyncio
import os
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import aiohttp

from bot.api import ApiClient
from bot.main import wait_for_backend

CLIENT_ID = 95016
REQUEST_KEY = "compose-smoke"
DEMO_ID = 1_000_001


async def check(phase: str) -> None:
    day = datetime.now(ZoneInfo("Europe/Moscow")).date() + timedelta(days=1)
    async with aiohttp.ClientSession(
        timeout=aiohttp.ClientTimeout(total=10)
    ) as session:
        api = ApiClient(
            session, os.environ["BACKEND_URL"], os.environ["BOT_SERVICE_TOKEN"]
        )
        await wait_for_backend(api)
        assert (await api.health()).status == "UP"
        services = await api.services(CLIENT_ID)
        assert [(s.id, s.duration_minutes) for s in services] == [
            (DEMO_ID, 30), (DEMO_ID + 1, 60)
        ], "Требуется выделенный демонстрационный каталог."
        specialists = await api.specialists(CLIENT_ID, DEMO_ID)
        assert [s.id for s in specialists] == [DEMO_ID, DEMO_ID + 1]
        available = await api.slots(CLIENT_ID, DEMO_ID, DEMO_ID, day)
        if phase == "create":
            assert not await api.appointments(CLIENT_ID, "future")
            assert not await api.appointments(CLIENT_ID, "history")
            assert len(available.slots) == 16
            first = available.slots[0].start_at.isoformat()
            item = await api.create(
                CLIENT_ID, DEMO_ID, DEMO_ID, first, REQUEST_KEY
            )
            assert item.status == "CONFIRMED"
            replay = await api.create(
                CLIENT_ID, DEMO_ID, DEMO_ID, first, REQUEST_KEY
            )
            assert item == replay
            assert await api.appointments(CLIENT_ID, "future") == [item]
            available = await api.slots(CLIENT_ID, DEMO_ID, DEMO_ID, day)
            assert len(available.slots) == 15
            print("API UP; 2 услуги, 2 специалиста, 16→15 интервалов.")
            print("CONFIRMED, повтор с прежним ID, запись в списке.")
        else:
            items = await api.appointments(CLIENT_ID, "future")
            assert len(items) == 1 and items[0].status == "CONFIRMED"
            assert len(available.slots) == 15
            replay = await api.create(
                CLIENT_ID, DEMO_ID, DEMO_ID,
                items[0].start_at.isoformat(), REQUEST_KEY
            )
            assert replay == items[0]
            cancelled = await api.cancel(CLIENT_ID, items[0].id)
            assert cancelled.status == "CANCELLED"
            assert await api.appointments(CLIENT_ID, "history") == [cancelled]
            available = await api.slots(CLIENT_ID, DEMO_ID, DEMO_ID, day)
            assert len(available.slots) == 16
            print("Запись и повтор с прежним ID после перезапуска.")
            print("CANCELLED в истории, 16 свободных интервалов.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("phase", choices=("create", "restore"))
    asyncio.run(check(parser.parse_args().phase))
