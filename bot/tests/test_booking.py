import asyncio
import json
from datetime import UTC, date, datetime
from unittest.mock import AsyncMock
from zoneinfo import ZoneInfo

from pydantic import BaseModel

from bot.api import (
    ApiClient,
    ApiError,
    Appointment,
    AvailableSlots,
    Service,
    Specialist,
)
from bot.main import build_dispatcher
from bot.tests.telegram import TelegramHarness
from bot.tests.test_api import APPOINTMENT

DAY = date(2030, 1, 15)
SLOT_LABEL = "15.01.2030 11:00–12:00"
USER = 7001


def model[T: BaseModel](cls: type[T], data: object) -> T:
    return cls.model_validate_json(json.dumps(data))


def available(*slots: tuple[str, str]) -> AvailableSlots:
    return model(
        AvailableSlots,
        {
            "timezone": "Europe/Moscow",
            "slots": [
                {"startAt": start, "endAt": end} for start, end in slots
            ],
        },
    )


def setup() -> tuple[AsyncMock, TelegramHarness]:
    api = AsyncMock(spec=ApiClient)
    api.services.return_value = [
        model(
            Service,
            {
                "id": 2,
                "name": "Консультация",
                "durationMinutes": 60,
            },
        ),
    ]
    api.specialists.return_value = [
        model(Specialist, {"id": 1, "displayName": "Тест А"}),
        model(Specialist, {"id": 2, "displayName": "Тест Б"}),
    ]
    api.slots.return_value = available(
        (APPOINTMENT["startAt"], APPOINTMENT["endAt"])
    )
    api.create.return_value = model(Appointment, APPOINTMENT)
    api.appointments.return_value = [api.create.return_value]
    dispatcher = build_dispatcher(
        ZoneInfo("Europe/Moscow"),
        clock=lambda: datetime(2030, 1, 14, 21, 30, tzinfo=UTC),
    )
    return api, TelegramHarness(dispatcher, api)


async def to_dates(chat: TelegramHarness) -> None:
    await chat.start(USER)
    await chat.click(USER, "Записаться")
    await chat.click(USER, "Консультация · 60 мин")
    await chat.click(USER, "Тест А")


async def to_confirmation(chat: TelegramHarness) -> None:
    await to_dates(chat)
    await chat.click(USER, "15.01.2030")
    await chat.click(USER, SLOT_LABEL)


def test_booking_path_and_calendar() -> None:
    async def exercise() -> None:
        api, chat = setup()
        await to_dates(chat)
        markup = chat.last(USER).reply_markup
        assert markup is not None
        labels = [row[0].text for row in markup.inline_keyboard]
        assert labels[:7] == [f"{day:02d}.01.2030" for day in range(15, 22)]
        assert labels[7:] == ["Назад", "В меню"]
        await chat.click(USER, "15.01.2030")
        api.slots.assert_awaited_once_with(USER, 2, 1, DAY)
        await chat.click(USER, SLOT_LABEL)
        confirmation = chat.last(USER).text
        for value in [
            "Консультация",
            "Тест А",
            SLOT_LABEL,
            "60 мин",
            "Europe/Moscow",
        ]:
            assert value in confirmation
        api.create.assert_not_called()
        old = chat.data_for(USER, "Подтвердить")
        await chat.callback(USER, old)
        assert "Запись подтверждена" in chat.last(USER).text
        args = api.create.await_args.args
        assert args[:4] == (USER, 2, 1, "2030-01-15T11:00:00+03:00")
        assert len(args[4]) == 32
        await chat.callback(USER, old)
        assert "устарела" in chat.telegram.answers[-1].text
        assert api.create.await_count == 1
        await chat.click(USER, "Мои записи")
        assert "Запись №2" in chat.last(USER).text
        api.appointments.assert_awaited_once_with(USER, "future")
        for message in chat.telegram.messages:
            for row in message.reply_markup.inline_keyboard:
                for button in row:
                    assert 1 <= len(button.callback_data.encode()) <= 64
        assert len(chat.telegram.answers) == 8
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_empty_day_back_and_specialist_change() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.slots.side_effect = [
            available(),
            api.slots.return_value,
            api.slots.return_value,
        ]
        await to_dates(chat)
        await chat.click(USER, "16.01.2030")
        assert "Свободного времени нет" in chat.last(USER).text
        await chat.click(USER, "Другая дата")
        await chat.click(USER, "15.01.2030")
        await chat.click(USER, SLOT_LABEL)
        outdated = chat.data_for(USER, "Подтвердить")
        await chat.click(USER, "Назад")
        await chat.callback(USER, outdated)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(USER, "Другой специалист")
        await chat.click(USER, "Тест Б")
        assert "Тест Б" in chat.last(USER).text
        api.create.assert_not_called()
        api.cancel.assert_not_called()
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_busy_time_refreshes_same_date_and_specialist() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.slots.side_effect = [
            api.slots.return_value,
            available(),
        ]
        api.create.side_effect = ApiError("SLOT_TAKEN", 409)
        await to_confirmation(chat)
        await chat.click(USER, "Подтвердить")
        assert "Это время уже занято" in chat.last(USER).text
        assert "Свободного времени нет" in chat.last(USER).text
        assert len(api.slots.await_args_list) == 2
        assert api.slots.await_args_list[0] == api.slots.await_args_list[1]
        assert api.create.await_count == 1
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_unknown_confirmation_can_replay_same_key() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.create.side_effect = [
            ApiError("SERVICE_UNAVAILABLE"),
            api.create.return_value,
        ]
        await to_confirmation(chat)
        await chat.click(USER, "Подтвердить")
        assert "Результат пока неизвестен" in chat.last(USER).text
        await chat.click(USER, "Мои записи")
        assert "Запись №2" in chat.last(USER).text
        await chat.click(USER, "Повторить подтверждение")
        assert "Запись подтверждена" in chat.last(USER).text
        assert api.create.await_args_list[0] == api.create.await_args_list[1]
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())
