import asyncio
from unittest.mock import AsyncMock

import pytest

from bot.api import ApiClient, ApiError, Appointment, Service, Specialist
from bot.main import build_dispatcher
from bot.tests.telegram import TelegramHarness
from bot.tests.test_api import APPOINTMENT
from bot.tests.test_booking import (
    USER,
    available,
    model,
    setup,
    to_confirmation,
)

CANCELLED = APPOINTMENT | {
    "status": "CANCELLED",
    "cancelledAt": "2030-01-15T09:20:00+03:00",
}


def labels(chat: TelegramHarness, user: int = USER) -> list[str]:
    markup = chat.last(user).reply_markup
    assert markup is not None
    return [button.text for row in markup.inline_keyboard for button in row]


async def to_cancel_prompt(chat: TelegramHarness, user: int = USER) -> None:
    await chat.start(user)
    await chat.click(user, "Мои записи")
    await chat.click(user, "Запись №2")
    await chat.click(user, "Отменить запись")


def test_own_details_confirmation_and_history() -> None:
    async def exercise() -> None:
        api = AsyncMock(spec=ApiClient)
        item = model(Appointment, APPOINTMENT)
        cancelled = model(Appointment, CANCELLED)
        past = model(
            Appointment,
            APPOINTMENT
            | {
                "id": 3,
                "startAt": "2030-01-14T11:00:00+03:00",
                "endAt": "2030-01-14T12:00:00+03:00",
                "createdAt": "2030-01-14T09:00:00+03:00",
            },
        )
        was_cancelled = False

        async def list_own(user: int, scope: str) -> list[Appointment]:
            if user != USER:
                return []
            if scope == "history":
                return [past, cancelled] if was_cancelled else [past]
            return [] if was_cancelled else [item]

        async def cancel(user: int, appointment_id: int) -> Appointment:
            nonlocal was_cancelled
            assert (user, appointment_id) == (USER, item.id)
            was_cancelled = True
            return cancelled

        api.appointments.side_effect = list_own
        api.cancel.side_effect = cancel
        chat = TelegramHarness(build_dispatcher(), api)
        await to_cancel_prompt(chat)
        assert "Подтвердите отмену записи" in chat.last(USER).text
        assert "Запись №2" in chat.last(USER).text
        old_confirm = chat.data_for(USER, "Да, отменить запись")
        api.cancel.assert_not_called()
        await chat.click(USER, "Назад")
        assert "Создана: 15.01.2030 09:00" in chat.last(USER).text
        assert "Подтверждена" in chat.last(USER).text
        await chat.callback(USER, old_confirm)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(USER, "Назад")
        assert "Запись №2" in chat.last(USER).text
        own_button = chat.data_for(USER, "Запись №2")
        await chat.start(USER + 1)
        await chat.click(USER + 1, "Мои записи")
        assert "Будущих записей нет" in chat.last(USER + 1).text
        await chat.callback(USER + 1, own_button)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(USER, "Запись №2")
        await chat.click(USER, "Отменить запись")
        await chat.click(USER, "В меню")
        api.cancel.assert_not_called()
        assert not was_cancelled
        await chat.click(USER, "Мои записи")
        await chat.click(USER, "Запись №2")
        await chat.click(USER, "Отменить запись")
        confirm = chat.data_for(USER, "Да, отменить запись")
        await chat.callback(USER, confirm)
        assert "Запись отменена." in chat.last(USER).text
        assert "Отменена: 15.01.2030 09:20" in chat.last(USER).text
        assert was_cancelled
        await chat.callback(USER, confirm)
        assert "устарела" in chat.telegram.answers[-1].text
        api.cancel.assert_awaited_once_with(USER, 2)
        await chat.click(USER, "Мои записи")
        assert "Будущих записей нет" in chat.last(USER).text
        await chat.click(USER, "История")
        assert "Запись №2" in chat.last(USER).text
        assert "Запись №3" in chat.last(USER).text
        await chat.click(USER, "Запись №2")
        assert "Отменена" in chat.last(USER).text
        assert "Отменить запись" not in labels(chat)
        await chat.click(USER, "Назад")
        await chat.click(USER, "Запись №3")
        assert "Подтверждена" in chat.last(USER).text
        assert "Отменить запись" not in labels(chat)
        await chat.click(USER, "Назад")
        await chat.click(USER, "Будущие записи")
        assert "Будущих записей нет" in chat.last(USER).text
        api.create.assert_not_called()
        assert len(chat.telegram.answers) == chat.counter - 2
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


@pytest.mark.parametrize(
    "code,status",
    [("NOT_FOUND", 404), ("INVALID_INPUT", 400)],
)
def test_cancel_rejection_offers_own_list(code: str, status: int) -> None:
    async def exercise() -> None:
        api = AsyncMock(spec=ApiClient)
        api.appointments.return_value = [model(Appointment, APPOINTMENT)]
        api.cancel.side_effect = ApiError(code, status)
        chat = TelegramHarness(build_dispatcher(), api)
        await to_cancel_prompt(chat)
        await chat.click(USER, "Да, отменить запись")
        assert "Запись недоступна для отмены" in chat.last(USER).text
        assert "Запись отменена" not in chat.last(USER).text
        assert "Запись №2" not in chat.last(USER).text
        api.cancel.assert_awaited_once_with(USER, 2)
        api.appointments.return_value = []
        await chat.click(USER, "Мои записи")
        assert "Будущих записей нет" in chat.last(USER).text
        api.appointments.assert_awaited_with(USER, "future")
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_cancel_unknown_result_retries_same_appointment() -> None:
    async def exercise() -> None:
        api = AsyncMock(spec=ApiClient)
        api.appointments.return_value = [model(Appointment, APPOINTMENT)]
        api.cancel.side_effect = [
            ApiError("SERVICE_UNAVAILABLE"),
            model(Appointment, CANCELLED),
        ]
        chat = TelegramHarness(build_dispatcher(), api)
        await to_cancel_prompt(chat)
        await chat.click(USER, "Да, отменить запись")
        assert "Результат отмены пока неизвестен" in chat.last(USER).text
        await chat.click(USER, "Повторить отмену")
        assert "Запись отменена." in chat.last(USER).text
        assert api.cancel.await_args_list[0] == api.cancel.await_args_list[1]
        assert api.cancel.await_count == 2
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_change_service_resets_selection_and_abort_does_not_cancel() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.services.return_value += [
            model(
                Service,
                {"id": 3, "name": "Осмотр", "durationMinutes": 30},
            )
        ]
        old_specialist = api.specialists.return_value[0]
        new_specialist = model(Specialist, {"id": 4, "displayName": "Тест В"})
        api.specialists.side_effect = [
            [old_specialist],
            [old_specialist],
            [new_specialist],
        ]
        api.slots.side_effect = [
            api.slots.return_value,
            api.slots.return_value,
            available(
                ("2030-01-16T10:00:00+03:00", "2030-01-16T10:30:00+03:00")
            ),
        ]
        await to_confirmation(chat)
        old = chat.data_for(USER, "Подтвердить")
        context = chat.dispatcher.fsm.get_context(
            bot=chat.bot, chat_id=USER, user_id=USER
        )
        original_key = (await context.get_data())["request_key"]
        await chat.click(USER, "Назад")
        await chat.click(USER, "Другой специалист")
        await chat.click(USER, "Назад")
        await chat.click(USER, "Осмотр · 30 мин")
        data = await context.get_data()
        assert data["service"].id == 3
        assert not {"specialist", "day", "slot", "request_key"} & data.keys()
        await chat.click(USER, "Тест В")
        await chat.click(USER, "16.01.2030")
        await chat.click(USER, "16.01.2030 10:00–10:30")
        data = await context.get_data()
        assert data["request_key"] != original_key
        assert "Осмотр" in chat.last(USER).text
        assert "Тест В" in chat.last(USER).text
        assert "30 мин" in chat.last(USER).text
        await chat.callback(USER, old)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(USER, "Прервать диалог")
        assert "Диалог записи прерван" in chat.last(USER).text
        data = await context.get_data()
        assert "request_key" not in data
        api.create.assert_not_called()
        api.cancel.assert_not_called()
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())
