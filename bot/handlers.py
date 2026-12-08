"""Обработчики личных диалогов Telegram."""

from collections.abc import Callable
from datetime import UTC, date, datetime, timedelta
from uuid import uuid4
from zoneinfo import ZoneInfo

from aiogram import F, Router
from aiogram.filters import CommandStart
from aiogram.fsm.context import FSMContext
from aiogram.types import CallbackQuery, Message

from bot.api import ApiClient, ApiError, Appointment, Service, Slot, Specialist
from bot.states import Dialog, current_action, show_screen

type Clock = Callable[[], datetime]


def interval_text(start: datetime, end: datetime) -> str:
    end_format = "%H:%M" if end.date() == start.date() else "%d.%m.%Y %H:%M"
    return f"{start:%d.%m.%Y %H:%M}–{end.strftime(end_format)}"


def appointment_text(item: Appointment) -> str:
    status = "Отменена" if item.status == "CANCELLED" else "Подтверждена"
    return (
        f"Запись №{item.id}\n{item.service_name}\n"
        f"{item.specialist_name}\n"
        f"{interval_text(item.start_at, item.end_at)}\n{status}"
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
    await state.set_data({"services": items})
    await show_screen(
        message,
        state,
        Dialog.service,
        "Выберите услугу." if items else "Пока нет доступных услуг.",
        [
            (f"{item.name} · {item.duration_minutes} мин", f"service:{i}")
            for i, item in enumerate(items)
        ]
        + [("В меню", "menu")],
    )


async def specialists(
    message: Message,
    state: FSMContext,
    api: ApiClient,
    user_id: int,
    service: Service,
) -> None:
    items = await api.specialists(user_id, service.id)
    await state.set_data({"service": service, "specialists": items})
    text = "Выберите специалиста." if items else "Нет доступных специалистов."
    await show_screen(
        message,
        state,
        Dialog.specialist,
        f"{service.name}\n{text}",
        [
            (item.display_name, f"specialist:{i}")
            for i, item in enumerate(items)
        ]
        + [("Назад", "book"), ("В меню", "menu")],
    )


async def days(
    message: Message,
    state: FSMContext,
    service: Service,
    specialist: Specialist,
    today: date,
) -> None:
    dates = [today + timedelta(days=i) for i in range(7)]
    await state.set_data(
        {
            "service": service,
            "specialist": specialist,
            "dates": dates,
        }
    )
    await show_screen(
        message,
        state,
        Dialog.day,
        f"{service.name}\n{specialist.display_name}\nВыберите дату.",
        [(day.strftime("%d.%m.%Y"), f"day:{i}") for i, day in enumerate(dates)]
        + [("Назад", "back_specialists"), ("В меню", "menu")],
    )


async def slots(
    message: Message,
    state: FSMContext,
    api: ApiClient,
    user_id: int,
    service: Service,
    specialist: Specialist,
    day: date,
    notice: str = "",
) -> None:
    available = await api.slots(user_id, service.id, specialist.id, day)
    await state.set_data(
        {
            "service": service,
            "specialist": specialist,
            "day": day,
            "slots": available.slots,
            "timezone_name": available.timezone,
        }
    )
    text = (
        f"Свободное время ({available.timezone})."
        if available.slots
        else "Свободного времени нет. Выберите другую дату или специалиста."
    )
    if notice:
        text = f"{notice}\n{text}"
    await show_screen(
        message,
        state,
        Dialog.slot,
        f"{service.name}\n{specialist.display_name}\n{day:%d.%m.%Y}\n{text}",
        [
            (interval_text(item.start_at, item.end_at), f"slot:{i}")
            for i, item in enumerate(available.slots)
        ]
        + [
            ("Другая дата", "back_days"),
            ("Другой специалист", "back_specialists"),
            ("В меню", "menu"),
        ],
    )


async def confirmation(
    message: Message,
    state: FSMContext,
    slot: Slot,
    service: Service,
    specialist: Specialist,
    day: date,
    timezone_name: str,
) -> None:
    await state.set_data(
        {
            "service": service,
            "specialist": specialist,
            "day": day,
            "slot": slot,
            "timezone_name": timezone_name,
            "request_key": uuid4().hex,
        }
    )
    duration = int(
        (
            slot.end_at.astimezone(UTC) - slot.start_at.astimezone(UTC)
        ).total_seconds()
        / 60
    )
    await show_screen(
        message,
        state,
        Dialog.confirmation,
        f"Проверьте данные записи.\n{service.name}\n"
        f"{specialist.display_name}\n"
        f"{interval_text(slot.start_at, slot.end_at)}\n"
        f"Длительность: {duration} мин\nЧасовой пояс: {timezone_name}",
        [
            ("Подтвердить", "confirm"),
            ("Назад", "back_slots"),
            ("В меню", "menu"),
        ],
    )


async def appointments(
    message: Message, state: FSMContext, api: ApiClient, user_id: int
) -> None:
    items = await api.appointments(user_id)
    text = "\n\n".join(appointment_text(item) for item in items)
    data = await state.get_data()
    buttons = [("В меню", "menu")]
    if data.get("confirmation_unknown"):
        buttons.insert(0, ("Повторить подтверждение", "confirm"))
    await show_screen(
        message,
        state,
        Dialog.appointments,
        text or "Будущих записей нет.",
        buttons,
    )


async def confirm(
    message: Message, state: FSMContext, api: ApiClient, user_id: int
) -> None:
    data = await state.get_data()
    slot: Slot = data["slot"]
    service: Service = data["service"]
    specialist: Specialist = data["specialist"]
    try:
        item = await api.create(
            user_id,
            service.id,
            specialist.id,
            slot.start_at.isoformat(),
            data["request_key"],
        )
    except ApiError as error:
        if error.code == "SLOT_TAKEN":
            await slots(
                message,
                state,
                api,
                user_id,
                service,
                specialist,
                data["day"],
                notice="Это время уже занято.",
            )
        elif error.code == "SERVICE_UNAVAILABLE":
            await state.update_data(confirmation_unknown=True)
            await show_screen(
                message,
                state,
                Dialog.confirmation,
                "Ответ сервера не получен. Результат пока неизвестен.",
                [
                    ("Повторить подтверждение", "confirm"),
                    ("Мои записи", "appointments"),
                    ("В меню", "menu"),
                ],
            )
        else:
            await state.clear()
            await show_screen(
                message,
                state,
                Dialog.menu,
                "Подтверждение отклонено. Начните выбор заново.",
                [("Записаться", "book"), ("Мои записи", "appointments")],
            )
        return
    await state.clear()
    title = (
        "Запись подтверждена."
        if item.status == "CONFIRMED"
        else "Запись найдена, текущий статус — отменена."
    )
    await show_screen(
        message,
        state,
        Dialog.menu,
        f"{title}\n\n{appointment_text(item)}",
        [("Мои записи", "appointments"), ("В меню", "menu")],
    )


async def handle_selection(
    action: str,
    message: Message,
    state: FSMContext,
    api: ApiClient,
    user_id: int,
    timezone: ZoneInfo,
    clock: Clock,
) -> None:
    name, _, index = action.partition(":")
    data = await state.get_data()
    match name:
        case "menu":
            await menu(message, state)
        case "book":
            await services(message, state, api, user_id)
        case "appointments":
            await appointments(message, state, api, user_id)
        case "service":
            await specialists(
                message, state, api, user_id, data["services"][int(index)]
            )
        case "back_specialists":
            await specialists(message, state, api, user_id, data["service"])
        case "specialist":
            await days(
                message,
                state,
                data["service"],
                data["specialists"][int(index)],
                clock().astimezone(timezone).date(),
            )
        case "back_days":
            await days(
                message,
                state,
                data["service"],
                data["specialist"],
                clock().astimezone(timezone).date(),
            )
        case "day":
            await slots(
                message,
                state,
                api,
                user_id,
                data["service"],
                data["specialist"],
                data["dates"][int(index)],
            )
        case "back_slots":
            await slots(
                message,
                state,
                api,
                user_id,
                data["service"],
                data["specialist"],
                data["day"],
            )
        case "slot":
            await confirmation(
                message,
                state,
                data["slots"][int(index)],
                data["service"],
                data["specialist"],
                data["day"],
                data["timezone_name"],
            )
        case "confirm":
            await confirm(message, state, api, user_id)


def build_router() -> Router:
    router = Router(name="booking")

    @router.message(CommandStart(), F.chat.type == "private")
    async def start(message: Message, state: FSMContext) -> None:
        await menu(message, state)

    @router.callback_query()
    async def callback(
        query: CallbackQuery,
        state: FSMContext,
        api: ApiClient,
        timezone: ZoneInfo,
        clock: Clock,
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
        try:
            await handle_selection(
                action,
                message,
                state,
                api,
                query.from_user.id,
                timezone,
                clock,
            )
        except ApiError:
            await message.answer(
                "Сервис временно недоступен. Повторите выбор."
            )

    return router
