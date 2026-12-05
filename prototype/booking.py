"""Процедурные операции с записями в памяти.

Состояние соответствует формату scenarios/base.json. Время передаётся
с часовым поясом, а дата поиска задаётся в часовом поясе организации.
"""

from datetime import UTC, date, datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo

type State = dict[str, Any]
type Record = dict[str, Any]
type Result = dict[str, Any]
type Interval = tuple[datetime, datetime]


def _find(records: list[Record], record_id: str) -> Record | None:
    return next(
        (record for record in records if record["id"] == record_id), None
    )


def _nonblank(value: str) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _aware(value: datetime) -> bool:
    return isinstance(value, datetime) and value.utcoffset() is not None


def _timestamp(value: str) -> datetime:
    return datetime.fromisoformat(value).astimezone(UTC)


def _organization_time(state: State, moment: datetime) -> str:
    return moment.astimezone(ZoneInfo(state["timezone"])).isoformat()


def _service_duration(
    state: State, specialist_id: str, service_id: str
) -> timedelta | None:
    specialist = _find(state["specialists"], specialist_id)
    service = _find(state["services"], service_id)
    if not specialist or not specialist["active"]:
        return None
    if not service or not service["active"]:
        return None
    compatible = any(
        pair["specialist_id"] == specialist_id
        and pair["service_id"] == service_id
        and pair["active"]
        for pair in state["specialist_services"]
    )
    if not compatible:
        return None
    return timedelta(minutes=service["duration_minutes"])


def _work_intervals(state: State, specialist_id: str) -> list[Interval]:
    return [
        (_timestamp(work["starts_at"]), _timestamp(work["ends_at"]))
        for work in state["work_intervals"]
        if work["specialist_id"] == specialist_id
    ]


def _busy_intervals(state: State, specialist_id: str) -> list[Interval]:
    return [
        (_timestamp(booking["starts_at"]), _timestamp(booking["ends_at"]))
        for booking in state["appointments"]
        if booking["specialist_id"] == specialist_id
        and booking["status"] == "CONFIRMED"
    ]


def _overlaps(start: datetime, end: datetime, busy: list[Interval]) -> bool:
    return any(
        start < busy_end and busy_start < end for busy_start, busy_end in busy
    )


def _appointment_result(code: str, appointment: Record) -> Result:
    return {
        "code": code,
        "appointment_id": appointment["id"],
        "status": appointment["status"],
    }


def available_slots(
    state: State,
    specialist_id: str,
    service_id: str,
    day: date,
    now: datetime,
) -> Result:
    """Вычислить допустимые начала на локальную дату без изменения данных."""
    if not _aware(now) or type(day) is not date:
        return {"code": "INVALID_INPUT"}
    duration = _service_duration(state, specialist_id, service_id)
    if duration is None:
        return {"code": "INVALID_INPUT"}

    zone = ZoneInfo(state["timezone"])
    now = now.astimezone(UTC)
    step = timedelta(minutes=state["slot_step_minutes"])
    work_intervals = _work_intervals(state, specialist_id)
    busy = _busy_intervals(state, specialist_id)
    starts: set[datetime] = set()
    for work_start, work_end in work_intervals:
        first_day = work_start.astimezone(zone).date()
        last_day = work_end.astimezone(zone).date()
        if not first_day <= day <= last_day:
            continue
        start = work_start
        while start < work_end:
            end = start + duration
            if (
                start.astimezone(zone).date() == day
                and start > now
                and end <= work_end
                and not _overlaps(start, end, busy)
            ):
                starts.add(start)
            start += step

    return {
        "code": "OK",
        "starts_at": [
            start.astimezone(zone).isoformat() for start in sorted(starts)
        ],
        "timezone": state["timezone"],
    }


def create_appointment(
    state: State,
    client_id: str,
    specialist_id: str,
    service_id: str,
    starts_at: datetime,
    request_key: str,
    now: datetime,
) -> Result:
    """Проверить и подтвердить запись либо вернуть результат повтора."""
    if (
        not _aware(now)
        or not _aware(starts_at)
        or not _nonblank(client_id)
        or not _nonblank(specialist_id)
        or not _nonblank(service_id)
        or not _nonblank(request_key)
        or _find(state["users"], client_id) is None
    ):
        return {"code": "INVALID_INPUT"}

    start = starts_at.astimezone(UTC)
    now = now.astimezone(UTC)
    appointments = state["appointments"]
    previous = next(
        (
            appointment
            for appointment in appointments
            if appointment["client_id"] == client_id
            and appointment["request_key"] == request_key
        ),
        None,
    )
    if previous is not None:
        if (
            previous["specialist_id"] == specialist_id
            and previous["service_id"] == service_id
            and _timestamp(previous["starts_at"]) == start
        ):
            return _appointment_result("REPLAYED", previous)
        return {"code": "IDEMPOTENCY_CONFLICT"}

    duration = _service_duration(state, specialist_id, service_id)
    if duration is None or start <= now:
        return {"code": "INVALID_INPUT"}
    end = start + duration
    step = timedelta(minutes=state["slot_step_minutes"])
    fits = any(
        work_start <= start < end <= work_end
        and (start - work_start) % step == timedelta(0)
        for work_start, work_end in _work_intervals(state, specialist_id)
    )
    if not fits:
        return {"code": "INVALID_INPUT"}
    if _overlaps(start, end, _busy_intervals(state, specialist_id)):
        return {"code": "SLOT_TAKEN"}

    used_ids = {appointment["id"] for appointment in appointments}
    number = 1
    while f"P{number}" in used_ids:
        number += 1
    appointment = {
        "id": f"P{number}",
        "client_id": client_id,
        "specialist_id": specialist_id,
        "service_id": service_id,
        "starts_at": _organization_time(state, start),
        "ends_at": _organization_time(state, end),
        "status": "CONFIRMED",
        "created_at": _organization_time(state, now),
        "cancelled_at": None,
        "request_key": request_key,
    }
    appointments.append(appointment)
    return _appointment_result("CREATED", appointment)


def list_appointments(
    state: State, client_id: str, scope: str, now: datetime
) -> Result:
    """Возвратить копии собственных будущих записей или истории."""
    if (
        not _aware(now)
        or scope not in ("future", "history")
        or _find(state["users"], client_id) is None
    ):
        return {"code": "INVALID_INPUT"}

    now = now.astimezone(UTC)
    appointments: list[Record] = []
    for appointment in state["appointments"]:
        if appointment["client_id"] != client_id:
            continue
        future = (
            appointment["status"] == "CONFIRMED"
            and _timestamp(appointment["starts_at"]) > now
        )
        if (scope == "future" and future) or (
            scope == "history" and not future
        ):
            appointments.append(appointment.copy())
    appointments.sort(
        key=lambda row: (_timestamp(row["starts_at"]), row["id"])
    )
    return {"code": "OK", "appointments": appointments}


def cancel_appointment(
    state: State, client_id: str, appointment_id: str, now: datetime
) -> Result:
    """Отменить собственную будущую запись, сохранив её историю."""
    if not _aware(now):
        return {"code": "INVALID_INPUT"}
    appointment = next(
        (
            appointment
            for appointment in state["appointments"]
            if appointment["id"] == appointment_id
            and appointment["client_id"] == client_id
        ),
        None,
    )
    if appointment is None:
        return {"code": "NOT_FOUND"}
    if appointment["status"] == "CANCELLED":
        return _appointment_result("OK", appointment)
    if _timestamp(appointment["starts_at"]) <= now.astimezone(UTC):
        return {"code": "INVALID_INPUT"}

    cancelled_at = _organization_time(state, now)
    appointment.update(status="CANCELLED", cancelled_at=cancelled_at)
    return _appointment_result("OK", appointment)
