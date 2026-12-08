import asyncio
from unittest.mock import AsyncMock

from bot.api import ApiClient, Service
from bot.main import build_dispatcher
from bot.tests.telegram import TelegramHarness


def test_menu_state_and_private_sender() -> None:
    async def exercise() -> None:
        api = AsyncMock(spec=ApiClient)
        api.services.return_value = [
            Service.model_validate_json(
                '{"id":2,"name":"Консультация","durationMinutes":60}'
            )
        ]
        api.appointments.return_value = []
        dispatcher = build_dispatcher()
        chat = TelegramHarness(dispatcher, api)
        await chat.start(7001)
        book = chat.data_for(7001, "Записаться")
        assert 1 <= len(book.encode()) <= 64
        await chat.start(7002)
        await chat.callback(7002, book)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.callback(7001, book, chat_id=7002)
        assert "личный чат" in chat.telegram.answers[-1].text
        api.services.assert_not_called()
        await chat.callback(7001, book)
        assert chat.data_for(7001, "Консультация · 60 мин")
        api.services.assert_awaited_once_with(7001)
        await chat.callback(7001, book)
        assert "устарела" in chat.telegram.answers[-1].text
        await chat.click(7002, "Мои записи")
        assert "Будущих записей нет" in chat.last(7002).text
        api.appointments.assert_awaited_once_with(7002, "future")
        await chat.click(7001, "В меню")
        assert "Выберите действие" in chat.last(7001).text
        assert len(chat.telegram.answers) == 6
        await dispatcher.storage.close()

    asyncio.run(exercise())
