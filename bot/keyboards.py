"""Короткие ссылки на кнопки текущего экрана."""

from aiogram.types import InlineKeyboardButton, InlineKeyboardMarkup


def keyboard(screen_id: str, labels: list[str]) -> InlineKeyboardMarkup:
    return InlineKeyboardMarkup(
        inline_keyboard=[
            [
                InlineKeyboardButton(
                    text=label, callback_data=f"b:{screen_id}:{i}"
                )
            ]
            for i, label in enumerate(labels)
        ]
    )
