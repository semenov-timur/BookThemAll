"""Консольная демонстрация на общей фикстуре BookThemAll."""

import json
from datetime import date, datetime, time
from pathlib import Path
from zoneinfo import ZoneInfo

from booking import (
    Record,
    Result,
    State,
    available_slots,
    cancel_appointment,
    create_appointment,
    list_appointments,
)


def format_time(value: str) -> str:
    return datetime.fromisoformat(value).strftime("%H:%M")


def print_appointments(title: str, appointments: list[Record]) -> None:
    print(f"{title} (записей: {len(appointments)})")
    if not appointments:
        print("  Список пуст.")
    for row in appointments:
        start = format_time(row["starts_at"])
        end = format_time(row["ends_at"])
        status = {
            "CONFIRMED": "подтверждена",
            "CANCELLED": "отменена",
        }[row["status"]]
        print(
            f"  {row['id']} | клиент {row['client_id']} | "
            f"{row['specialist_id']}/{row['service_id']} | "
            f"{start}–{end} | {status} ({row['status']})"
        )
        if row["cancelled_at"] is not None:
            print(f"    Время отмены: {format_time(row['cancelled_at'])}")


def print_result(title: str, result: Result) -> None:
    messages = {
        "OK": "выполнено",
        "CREATED": "запись создана",
        "REPLAYED": "возвращена ранее созданная запись",
        "SLOT_TAKEN": "время уже занято",
        "INVALID_INPUT": "недопустимые входные данные",
        "IDEMPOTENCY_CONFLICT": "ключ использован с другими параметрами",
        "NOT_FOUND": "запись не найдена",
    }
    code = result["code"]
    print(f"{title}: {messages[code]} ({code})")
    if "appointment_id" in result:
        print(
            f"  Запись {result['appointment_id']}, статус {result['status']}"
        )


def print_slots(title: str, result: Result) -> None:
    if result["code"] != "OK":
        print_result(title, result)
        return
    times = ", ".join(format_time(start) for start in result["starts_at"])
    print(f"{title}: {times or 'нет свободного времени'}")


def main() -> int:
    fixture = Path(__file__).resolve().parents[1] / "scenarios" / "base.json"
    with fixture.open(encoding="utf-8") as file:
        state: State = json.load(file)

    day = date.fromisoformat(state["date"])
    now = datetime.fromisoformat(state["now"])
    zone = ZoneInfo(state["timezone"])
    print("BookThemAll — демонстрация онлайн-записи")
    print(f"Дата и часы: {now:%d.%m.%Y %H:%M} ({state['timezone']})")
    print("Специалист А, U30 — 30 минут, U60 — 60 минут.")
    print_appointments("Исходное состояние", state["appointments"])

    print("\n1. Поиск свободного времени")
    print_slots("A/U30", available_slots(state, "A", "U30", day, now))
    hourly_slots = available_slots(state, "A", "U60", day, now)
    print_slots("A/U60", hourly_slots)
    if hourly_slots["code"] != "OK" or not hourly_slots["starts_at"]:
        print("Демонстрацию нельзя продолжить: свободного времени нет.")
        return 1
    chosen = datetime.fromisoformat(hourly_slots["starts_at"][0])
    print(f"C2 и C3 выбрали U60 на {chosen:%H:%M} до подтверждения.")

    print("\n2. Пересечение с исходной записью")
    occupied_start = datetime.combine(day, time(10), zone)
    result = create_appointment(
        state, "C2", "A", "U60", occupied_start, "demo-busy", now
    )
    print_result("Подтверждение C2 на 10:00", result)
    print_appointments("Состояние после попытки", state["appointments"])

    print("\n3. Создание и повтор команды")
    created = create_appointment(
        state, "C2", "A", "U60", chosen, "demo-c2", now
    )
    print_result(f"Подтверждение C2 на {chosen:%H:%M}", created)
    print_appointments("Состояние после создания", state["appointments"])
    if created["code"] != "CREATED":
        return 1
    appointment_id = created["appointment_id"]
    repeated = create_appointment(
        state, "C2", "A", "U60", chosen, "demo-c2", now
    )
    print_result("Повтор команды C2", repeated)
    print_appointments("Состояние после повтора", state["appointments"])

    print("\n4. Конфликт независимых подтверждений")
    result = create_appointment(
        state, "C3", "A", "U60", chosen, "demo-c3", now
    )
    print_result(f"Подтверждение C3 на {chosen:%H:%M}", result)
    print_appointments("Состояние после конфликта", state["appointments"])
    print_slots("A/U60", available_slots(state, "A", "U60", day, now))

    print("\n5. Просмотр будущих записей клиента")
    future = list_appointments(state, "C2", "future", now)
    print_appointments("Записи C2", future["appointments"])

    print("\n6. Отмена и повторный поиск")
    result = cancel_appointment(state, "C2", appointment_id, now)
    print_result(f"Отмена C2 записи {appointment_id}", result)
    print_appointments("Состояние после отмены", state["appointments"])
    history = list_appointments(state, "C2", "history", now)
    print_appointments("История C2", history["appointments"])
    print_slots("A/U60", available_slots(state, "A", "U60", day, now))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
