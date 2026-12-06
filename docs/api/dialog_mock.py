"""Локальный макет диалога на сохранённых ответах HTTP-испытаний."""

import argparse
import json
from datetime import datetime
from pathlib import Path
from typing import Any

type JsonObject = dict[str, Any]
type Trace = dict[tuple[str, int], JsonObject]

DEFAULT_TRACE = (
    Path(__file__).resolve().parents[1] / "evidence" / "t3-6-api.txt"
)


def read_trace(path: Path) -> Trace:
    """Прочитать ответы контроллеров без обращения к Telegram."""
    events: Trace = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.startswith("API "):
            continue
        event = json.loads(line.removeprefix("API "))
        key = (event["case"], event["step"])
        if key in events:
            raise ValueError(f"Повтор ответа в трассировке: {key}")
        events[key] = event
    return events


def response(
    trace: Trace, case: str, step: int, status: int
) -> JsonObject | list[JsonObject]:
    event = trace[(case, step)]
    if event["status"] != status:
        raise ValueError(f"Неожиданный HTTP-код: {case}, шаг {step}")
    return event["body"]


def object_body(trace: Trace, case: str, step: int, status: int) -> JsonObject:
    body = response(trace, case, step, status)
    if not isinstance(body, dict):
        raise TypeError("Ожидался объект ответа.")
    return body


def list_body(trace: Trace, case: str, step: int) -> list[JsonObject]:
    body = response(trace, case, step, 200)
    if not isinstance(body, list):
        raise TypeError("Ожидался список ответа.")
    return body


def local_time(value: str) -> str:
    return datetime.fromisoformat(value).strftime("%H:%M")


def appointment_text(row: JsonObject) -> str:
    date = datetime.fromisoformat(row["startAt"]).strftime("%d.%m.%Y")
    start = local_time(row["startAt"])
    end = local_time(row["endAt"])
    return (
        f"Запись №{row['id']}, {row['serviceName']}, "
        f"{row['specialistName']}, {date}, {start}–{end}"
    )


def slot_buttons(slots: JsonObject) -> str:
    if not slots["slots"]:
        return "Свободного времени нет. Выберите другую дату или специалиста."
    return " | ".join(local_time(slot["startAt"]) for slot in slots["slots"])


def render_dialog(trace: Trace) -> str:
    services = list_body(trace, "DIALOG", 1)
    specialists = list_body(trace, "DIALOG", 2)
    slots = object_body(trace, "DIALOG", 3, 200)
    created = object_body(trace, "DIALOG", 4, 201)
    own = list_body(trace, "DIALOG", 5)
    cancelled = object_body(trace, "DIALOG", 6, 200)
    future = list_body(trace, "DIALOG", 7)
    history = list_body(trace, "DIALOG", 8)
    empty_slots = object_body(trace, "DIALOG", 9, 200)
    chosen_service = next(
        service
        for service in services
        if service["id"] == created["serviceId"]
    )
    chosen_specialist = next(
        person
        for person in specialists
        if person["id"] == created["specialistId"]
    )
    chosen_slot = next(
        slot
        for slot in slots["slots"]
        if slot["startAt"] == created["startAt"]
    )
    assert created["status"] == "CONFIRMED" and own == [created]
    assert cancelled["id"] == created["id"]
    assert cancelled["status"] == "CANCELLED" and cancelled["cancelledAt"]
    assert future == [] and history == [cancelled]
    assert empty_slots["slots"] == []

    service_buttons = " | ".join(service["name"] for service in services)
    specialist_buttons = " | ".join(
        person["displayName"] for person in specialists
    )
    date = datetime.fromisoformat(chosen_slot["startAt"]).strftime("%d.%m.%Y")
    lines = [
        "Успешный диалог (HTTP-ответы DIALOG 1–9)",
        "Клиент: /start",
        "Бот: [Записаться] [Мои записи]",
        "Клиент: Записаться",
        f"Бот: Выберите услугу. [{service_buttons}]",
        f"Клиент: {chosen_service['name']}",
        f"Бот: Выберите специалиста. [{specialist_buttons}]",
        f"Клиент: {chosen_specialist['displayName']}",
        f"Бот: Выберите дату. [Дата {date}] [Назад] [В меню]",
        f"Клиент: {date}",
        f"Бот: Свободное время ({slots['timezone']}): [{slot_buttons(slots)}]",
        f"Клиент: {local_time(chosen_slot['startAt'])}",
        (
            f"Бот: {chosen_service['name']}, "
            f"{chosen_specialist['displayName']}, {date}, "
            f"{local_time(chosen_slot['startAt'])}–"
            f"{local_time(chosen_slot['endAt'])}, "
            f"{chosen_service['durationMinutes']} мин, {slots['timezone']}."
        ),
        "Бот: [Подтвердить] [Назад] [В меню]",
        "Клиент: Подтвердить",
        f"Бот: Запись подтверждена. {appointment_text(created)}.",
        "Клиент: Мои записи",
        f"Бот: {appointment_text(own[0])}. [Отменить запись] [В меню]",
        "Клиент: Отменить запись",
        "Бот: Подтвердить отмену? [Да] [Назад]",
        "Клиент: Да",
        f"Бот: Запись №{cancelled['id']} отменена.",
        "Клиент: Мои записи",
        "Бот: Будущих записей нет. [История] [Записаться] [В меню]",
        "Клиент: История",
        f"Бот: {appointment_text(history[0])}. Статус: Отменена.",
        "Клиент: Выбрать дату 19.01.2030",
        f"Бот: {slot_buttons(empty_slots)} [Назад] [В меню]",
    ]

    stale = object_body(trace, "S16.1", 4, 409)
    refreshed = object_body(trace, "S16.1", 5, 200)
    assert stale["code"] == "SLOT_TAKEN"
    lines += [
        "",
        "Устаревшее подтверждение (HTTP-ответы S16.1, шаги 4–5)",
        "Клиент: Подтвердить выбранное ранее время",
        f"Бот: {stale['message']}",
        f"Бот: Обновлённые варианты: [{slot_buttons(refreshed)}] [Назад]",
    ]

    first = object_body(trace, "S12.1", 1, 201)
    replay = object_body(trace, "S12.1", 2, 200)
    assert first == replay
    lines += [
        "",
        "Потерянный ответ (имитация пропуска ответа S12.1, шаг 1)",
        "Клиент: Подтвердить",
        "Бот: Ответ сервера не получен. Результат пока неизвестен.",
        "Бот: [Мои записи] [Повторить подтверждение]",
        "Клиент: Повторить подтверждение с сохранённым ключом",
        f"Бот: {appointment_text(replay)}. Запись подтверждена (HTTP 200).",
    ]
    foreign = object_body(trace, "S5", 1, 404)
    missing = object_body(trace, "S5", 2, 404)
    unauthorized = object_body(trace, "S13.1", 1, 401)
    outage = object_body(trace, "FAILURE", 1, 503)
    assert foreign == missing and foreign["code"] == "NOT_FOUND"
    assert unauthorized["code"] == "UNAUTHENTICATED"
    assert outage["code"] == "SERVICE_UNAVAILABLE"
    lines += [
        "",
        "Отказы (HTTP-ответы S5, S13.1 и искусственный сбой)",
        f"Бот (чужая или отсутствующая запись): {foreign['message']}",
        "Бот (401): Сервис временно недоступен.",
        f"Бот (503): {outage['message']} [Повторить] [В меню]",
    ]
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--responses", type=Path, default=DEFAULT_TRACE)
    args = parser.parse_args()
    print(render_dialog(read_trace(args.responses)))


if __name__ == "__main__":
    main()
