"""Синтетические Update и перехват вызовов Telegram API."""

from collections.abc import AsyncGenerator
from datetime import UTC, datetime
from typing import Any

from aiogram import Bot, Dispatcher
from aiogram.client.session.base import BaseSession
from aiogram.methods import AnswerCallbackQuery, SendMessage, TelegramMethod
from aiogram.types import Chat, Message, Update


class RecordingTelegram(BaseSession):
    def __init__(self) -> None:
        super().__init__()
        self.messages: list[SendMessage] = []
        self.answers: list[AnswerCallbackQuery] = []

    async def close(self) -> None:
        pass

    async def make_request(
        self,
        bot: Bot,
        method: TelegramMethod[Any],
        timeout: int | None = None,
    ) -> Any:
        if isinstance(method, SendMessage):
            self.messages.append(method)
            return Message(
                message_id=len(self.messages),
                date=datetime.now(UTC),
                chat=Chat(id=int(method.chat_id), type="private"),
                text=method.text,
            )
        if isinstance(method, AnswerCallbackQuery):
            self.answers.append(method)
            return True
        raise AssertionError(type(method).__name__)

    async def stream_content(
        self, *args: Any, **kwargs: Any
    ) -> AsyncGenerator[bytes, None]:
        raise AssertionError("Загрузка файлов не используется.")
        yield b""


class TelegramHarness:
    def __init__(self, dispatcher: Dispatcher, api: Any, **data: Any) -> None:
        self.dispatcher = dispatcher
        self.api = api
        self.data = data
        self.telegram = RecordingTelegram()
        self.bot = Bot("12345:SYNTHETIC", session=self.telegram)
        self.counter = 0

    def user(self, user_id: int) -> dict[str, Any]:
        return {"id": user_id, "is_bot": False, "first_name": "Тест"}

    async def feed(self, **event: Any) -> None:
        self.counter += 1
        update = Update.model_validate({"update_id": self.counter, **event})
        await self.dispatcher.feed_update(
            self.bot, update, api=self.api, **self.data
        )

    async def start(self, user_id: int) -> None:
        await self.feed(
            message={
                "message_id": self.counter + 1,
                "date": 1894700000,
                "chat": {"id": user_id, "type": "private"},
                "from": self.user(user_id),
                "text": "/start",
                "entities": [
                    {"type": "bot_command", "offset": 0, "length": 6}
                ],
            }
        )

    def last(self, user_id: int) -> SendMessage:
        return next(
            message
            for message in reversed(self.telegram.messages)
            if message.chat_id == user_id
        )

    def data_for(self, user_id: int, label: str) -> str:
        markup = self.last(user_id).reply_markup
        assert markup is not None
        return next(
            button.callback_data
            for row in markup.inline_keyboard
            for button in row
            if button.text == label and button.callback_data
        )

    async def click(self, user_id: int, label: str) -> None:
        await self.callback(user_id, self.data_for(user_id, label))

    async def callback(
        self, user_id: int, data: str, chat_id: int | None = None
    ) -> None:
        await self.feed(
            callback_query={
                "id": str(self.counter + 1),
                "from": self.user(user_id),
                "chat_instance": "synthetic",
                "data": data,
                "message": {
                    "message_id": self.counter + 1,
                    "date": 1894700000,
                    "chat": {"id": chat_id or user_id, "type": "private"},
                    "text": "Кнопка",
                },
            }
        )
