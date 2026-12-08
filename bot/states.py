"""Состояния интерфейса, изолированные по пользователю и чату."""

import re
from secrets import token_hex

from aiogram.fsm.context import FSMContext
from aiogram.fsm.state import State, StatesGroup
from aiogram.types import Message

from bot.keyboards import keyboard


class Dialog(StatesGroup):
    menu = State()
    service = State()
    specialist = State()
    day = State()
    slot = State()
    confirmation = State()
    appointments = State()
    appointment_detail = State()
    cancel_confirmation = State()


type Button = tuple[str, str]


async def show_screen(
    message: Message,
    state: FSMContext,
    step: State,
    text: str,
    buttons: list[Button],
) -> None:
    screen_id = token_hex(8)
    await state.set_state(step)
    await state.update_data(
        screen_id=screen_id,
        actions=[action for _, action in buttons],
    )
    await message.answer(
        text, reply_markup=keyboard(screen_id, [label for label, _ in buttons])
    )


async def current_action(
    state: FSMContext, callback_data: str | None
) -> str | None:
    if await state.get_state() is None:
        return None
    match = re.fullmatch(r"b:([0-9a-f]{16}):([0-9]{1,6})", callback_data or "")
    if not match:
        return None
    data = await state.get_data()
    screen_id, index = match.groups()
    if screen_id != data.get("screen_id"):
        return None
    actions: list[str] = data.get("actions", [])
    position = int(index)
    return actions[position] if position < len(actions) else None
