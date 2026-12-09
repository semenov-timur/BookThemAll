import asyncio

from bot.api import ApiError, Appointment
from bot.main import build_dispatcher
from bot.tests.telegram import TelegramHarness
from bot.tests.test_booking import USER, available, setup, to_confirmation


def test_empty_catalog_and_recovery() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.services.side_effect = [[], api.services.return_value]
        await chat.start(USER)
        await chat.click(USER, "Записаться")
        assert "Пока нет доступных услуг" in chat.last(USER).text
        api.specialists.assert_not_called()
        await chat.click(USER, "В меню")
        await chat.click(USER, "Записаться")
        assert chat.data_for(USER, "Консультация · 60 мин")
        api.create.assert_not_called()
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_inactive_service_refreshes_catalog() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.services.side_effect = [api.services.return_value, []]
        api.specialists.side_effect = ApiError("INVALID_INPUT", 400)
        await chat.start(USER)
        await chat.click(USER, "Записаться")
        old = chat.data_for(USER, "Консультация · 60 мин")
        await chat.callback(USER, old)
        assert "Услуга больше недоступна" in chat.last(USER).text
        assert "Пока нет доступных услуг" in chat.last(USER).text
        await chat.callback(USER, old)
        assert "устарела" in chat.telegram.answers[-1].text
        assert api.services.await_count == 2
        api.create.assert_not_called()
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_invalid_confirmation_refreshes_specialists() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.specialists.side_effect = [
            api.specialists.return_value,
            [api.specialists.return_value[1]],
        ]
        api.create.side_effect = ApiError("INVALID_INPUT", 400)
        await to_confirmation(chat)
        old = chat.data_for(USER, "Подтвердить")
        await chat.callback(USER, old)
        assert "Обновите выбор" in chat.last(USER).text
        assert chat.data_for(USER, "Тест Б")
        await chat.callback(USER, old)
        assert "устарела" in chat.telegram.answers[-1].text
        assert api.create.await_count == 1
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_conflict_with_failed_refresh_never_reuses_confirmation() -> None:
    async def exercise() -> None:
        api, chat = setup()
        api.slots.side_effect = [
            api.slots.return_value,
            ApiError("SERVICE_UNAVAILABLE"),
            available(),
        ]
        api.create.side_effect = ApiError("SLOT_TAKEN", 409)
        await to_confirmation(chat)
        old = chat.data_for(USER, "Подтвердить")
        await chat.callback(USER, old)
        assert "Не удалось обновить интервалы" in chat.last(USER).text
        await chat.callback(USER, old)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(USER, "Обновить время")
        assert "Свободного времени нет" in chat.last(USER).text
        assert api.slots.await_count == 3
        assert api.create.await_count == 1
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())


def test_parallel_repeat_and_restart_reject_old_buttons() -> None:
    async def exercise() -> None:
        api, chat = setup()

        async def create(*args: object) -> Appointment:
            await asyncio.sleep(0)
            return api.create.return_value

        api.create.side_effect = create
        await to_confirmation(chat)
        old = chat.data_for(USER, "Подтвердить")
        await asyncio.gather(
            chat.callback(USER, old),
            chat.callback(USER, old),
        )
        assert api.create.await_count == 1
        assert "Запись подтверждена" in chat.last(USER).text
        assert any(
            "устарела" in (answer.text or "")
            for answer in chat.telegram.answers
        )
        await chat.dispatcher.storage.close()

        restarted = TelegramHarness(build_dispatcher(), api)
        await restarted.callback(USER, old)
        assert "устарела" in restarted.telegram.answers[-1].text
        await restarted.start(USER)
        await restarted.click(USER, "Мои записи")
        assert "Запись №2" in restarted.last(USER).text
        assert api.create.await_count == 1
        await restarted.dispatcher.storage.close()

    asyncio.run(exercise())


def test_foreign_confirmation_is_never_forwarded() -> None:
    async def exercise() -> None:
        api, chat = setup()
        await to_confirmation(chat)
        foreign = chat.data_for(USER, "Подтвердить")
        await chat.start(USER + 1)
        await chat.callback(USER + 1, foreign)
        assert "устарела" in chat.telegram.answers[-1].text
        api.create.assert_not_called()
        await chat.click(USER, "Подтвердить")
        assert api.create.await_args.args[0] == USER
        assert api.create.await_count == 1
        api.appointments.return_value = []
        await chat.click(USER + 1, "Мои записи")
        assert "Будущих записей нет" in chat.last(USER + 1).text
        await chat.dispatcher.storage.close()

    asyncio.run(exercise())
