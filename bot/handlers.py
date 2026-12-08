"""Обработчики личных диалогов Telegram."""

from aiogram import F, Router
from aiogram.filters import CommandStart
from aiogram.fsm.context import FSMContext
from aiogram.types import CallbackQuery, Message

from bot.api import ApiClient, ApiError, Appointment
from bot.states import Dialog, current_action, show_screen


def appointment_text(item: Appointment) -> str:
    start = item.start_at.strftime("%d.%m.%Y %H:%M")
    end = item.end_at.strftime(
        "%H:%M"
        if item.end_at.date() == item.start_at.date()
        else "%d.%m.%Y %H:%M"
    )
    status = "Отменена" if item.status == "CANCELLED" else "Подтверждена"
    return (
        f"Запись №{item.id}\n{item.service_name}\n"
        f"{item.specialist_name}\n{start}–{end}\n{status}"
    )


async def menu(message: Message, state: FSMContext) -> None:
    await state.clear()
    await show_screen(
        message,
        state,
        Dialog.menu,
        "Выберите действие.",
        [("Записаться", "book"), ("Мои записи", "appointments")],
    )


async def services(
    message: Message, state: FSMContext, api: ApiClient, user_id: int
) -> None:
    items = await api.services(user_id)
    text = "\n".join(
        f"{item.name} · {item.duration_minutes} мин" for item in items
    )
    await show_screen(
        message,
        state,
        Dialog.service,
        text or "Пока нет доступных услуг.",
        [("В меню", "menu")],
    )


async def appointments(
    message: Message, state: FSMContext, api: ApiClient, user_id: int
) -> None:
    items = await api.appointments(user_id)
    text = "\n\n".join(appointment_text(item) for item in items)
    await show_screen(
        message,
        state,
        Dialog.appointments,
        text or "Будущих записей нет.",
        [("В меню", "menu")],
    )


def build_router() -> Router:
    router = Router(name="booking")

    @router.message(CommandStart(), F.chat.type == "private")
    async def start(message: Message, state: FSMContext) -> None:
        await menu(message, state)

    @router.callback_query()
    async def callback(
        query: CallbackQuery, state: FSMContext, api: ApiClient
    ) -> None:
        message = query.message
        if (
            not isinstance(message, Message)
            or message.chat.type != "private"
            or message.chat.id != query.from_user.id
        ):
            await query.answer("Откройте личный чат с ботом.")
            return

        action = await current_action(state, query.data)
        if action is None:
            await query.answer("Кнопка устарела. Откройте /start.")
            return
        await query.answer()
        user_id = query.from_user.id
        try:
            if action == "menu":
                await menu(message, state)
            elif action == "book":
                await services(message, state, api, user_id)
            elif action == "appointments":
                await appointments(message, state, api, user_id)
        except ApiError:
            await message.answer(
                "Сервис временно недоступен. Повторите выбор."
            )

    return router
