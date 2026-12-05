"""Проверки процедурного бронирования на общих контрольных данных."""

import json
from copy import deepcopy
from datetime import date, datetime, timedelta
from pathlib import Path

import pytest

from prototype.booking import (
    Record,
    Result,
    State,
    available_slots,
    cancel_appointment,
    create_appointment,
    list_appointments,
)

SCENARIOS = Path(__file__).resolve().parents[2] / "scenarios"
PYTHON_CASES: list[Record] = [
    case
    for case in json.loads(
        (SCENARIOS / "cases.json").read_text(encoding="utf-8")
    )
    if "python" in case["checks"] and not case.get("optional_feature")
]
if not PYTHON_CASES:
    raise ValueError("В наборе отсутствуют обязательные случаи Python.")


@pytest.fixture
def state() -> State:
    """Каждый тест получает заново загруженное состояние."""
    return json.loads((SCENARIOS / "base.json").read_text(encoding="utf-8"))


def execute_step(state: State, step: Record, now: datetime) -> Result:
    operation = step["operation"]
    if operation == "available_slots":
        return available_slots(
            state,
            step["specialist_id"],
            step["service_id"],
            date.fromisoformat(step["date"]),
            now,
        )
    if operation == "create_appointment":
        return create_appointment(
            state,
            step["client_id"],
            step["specialist_id"],
            step["service_id"],
            datetime.fromisoformat(step["starts_at"]),
            step["request_key"],
            now,
        )
    if operation == "list_appointments":
        return list_appointments(state, step["client_id"], step["scope"], now)
    if operation == "cancel_appointment":
        return cancel_appointment(
            state, step["client_id"], step["appointment_id"], now
        )
    pytest.fail(f"Неизвестная операция Python: {operation}")


def normalize_result(result: Result, step: Record, before: State) -> Result:
    """Сверить полные строки просмотра и привести ответ к формату JSON."""
    if "appointments" not in result:
        return result
    assert set(result) == {"code", "appointments"}
    records = {row["id"]: row for row in before["appointments"]}
    for row in result["appointments"]:
        assert row["client_id"] == step["client_id"]
        assert row == records[row["id"]]
    return {
        "code": result["code"],
        "appointment_ids": [row["id"] for row in result["appointments"]],
    }


@pytest.mark.parametrize(
    "case", PYTHON_CASES, ids=[case["id"] for case in PYTHON_CASES]
)
def test_common_case(state: State, case: Record) -> None:
    state.update(deepcopy(case["setup"]))
    now = datetime.fromisoformat(state["now"])
    for index, (step, expected) in enumerate(
        zip(case["steps"], case["expected"]["steps"], strict=True), start=1
    ):
        if "now" in step:
            now = datetime.fromisoformat(step["now"])
        before = deepcopy(state)
        label = f"{case['id']}, шаг {index}: {step['operation']}"
        result = normalize_result(execute_step(state, step, now), step, before)
        expected_result = {
            key: value
            for key, value in expected["result"].items()
            if key != "http_status"
        }
        assert result == expected_result, label

        rows = expected["appointments"]
        if rows == "unchanged":
            assert state == before, label
        else:
            assert len(state["appointments"]) == len(rows), label
            # Порядок хранения не влияет на сравнение всех полей записей.
            actual_state = {
                **state,
                "appointments": sorted(
                    state["appointments"], key=lambda row: row["id"]
                ),
            }
            before["appointments"] = sorted(rows, key=lambda row: row["id"])
            assert actual_state == before, label


def test_repeat_after_cancel_and_catalog_change(state: State) -> None:
    now = datetime.fromisoformat(state["now"])
    late = now + timedelta(hours=3)
    expected = deepcopy(state)
    expected["appointments"][0].update(
        status="CANCELLED", cancelled_at=state["now"]
    )
    assert cancel_appointment(state, "C1", "P1", now) == {
        "code": "OK",
        "appointment_id": "P1",
        "status": "CANCELLED",
    }
    assert state == expected
    state["services"][0]["duration_minutes"] = 60
    expected["services"][0]["duration_minutes"] = 60
    assert cancel_appointment(state, "C1", "P1", late) == {
        "code": "OK",
        "appointment_id": "P1",
        "status": "CANCELLED",
    }
    assert state == expected
    assert create_appointment(
        state,
        "C1",
        "A",
        "U30",
        datetime.fromisoformat("2030-01-15T07:30:00+00:00"),
        "initial-p1",
        late,
    ) == {
        "code": "REPLAYED",
        "appointment_id": "P1",
        "status": "CANCELLED",
    }
    assert state == expected


def test_invalid_inputs_leave_state_unchanged(state: State) -> None:
    before = deepcopy(state)
    now = datetime.fromisoformat(state["now"])
    start = datetime.fromisoformat("2030-01-15T11:00:00+03:00")
    invalid = {"code": "INVALID_INPUT"}
    assert (
        create_appointment(state, "C2", "A", "U30", start, "   ", now)
        == invalid
    )
    assert state == before
    assert (
        create_appointment(
            state, "C2", "A", "U30", start.replace(tzinfo=None), "new", now
        )
        == invalid
    )
    assert state == before
    assert (
        create_appointment(state, "UNKNOWN", "A", "U30", start, "new", now)
        == invalid
    )
    assert state == before
    assert list_appointments(state, "C1", "bad", now) == invalid
    assert state == before
    assert (
        available_slots(
            state, "A", "U30", date(2030, 1, 15), now.replace(tzinfo=None)
        )
        == invalid
    )
    assert state == before
    assert (
        cancel_appointment(state, "C1", "P1", now.replace(tzinfo=None))
        == invalid
    )
    assert state == before


def test_scope_and_copies(state: State) -> None:
    before = deepcopy(state)
    now = datetime.fromisoformat(state["now"])
    assert list_appointments(state, "C2", "future", now) == {
        "code": "OK",
        "appointments": [],
    }
    result = list_appointments(state, "C1", "future", now)
    assert result == {"code": "OK", "appointments": before["appointments"]}
    result["appointments"][0]["status"] = "CANCELLED"
    assert state == before
    exact_start = datetime.fromisoformat(
        before["appointments"][0]["starts_at"]
    )
    assert list_appointments(state, "C1", "future", exact_start) == {
        "code": "OK",
        "appointments": [],
    }
    assert list_appointments(state, "C1", "history", exact_start) == {
        "code": "OK",
        "appointments": before["appointments"],
    }
    assert state == before


def test_empty_collections_and_unique_slots(state: State) -> None:
    now = datetime.fromisoformat(state["now"])
    day = date.fromisoformat(state["date"])
    state["appointments"] = []
    first = deepcopy(state["work_intervals"][0])
    state["work_intervals"] = [{**first, "id": "WA2"}, first]
    before = deepcopy(state)
    assert available_slots(state, "A", "U30", day, now) == {
        "code": "OK",
        "starts_at": [
            f"2030-01-15T{start}:00+03:00"
            for start in ("10:00", "10:30", "11:00", "11:30")
        ],
        "timezone": "Europe/Moscow",
    }
    for scope in ("future", "history"):
        assert list_appointments(state, "C1", scope, now) == {
            "code": "OK",
            "appointments": [],
        }
    assert state == before

    state["work_intervals"] = []
    before = deepcopy(state)
    assert available_slots(state, "A", "U30", day, now) == {
        "code": "OK",
        "starts_at": [],
        "timezone": "Europe/Moscow",
    }
    assert create_appointment(
        state,
        "C2",
        "A",
        "U30",
        datetime.fromisoformat("2030-01-15T11:00:00+03:00"),
        "empty",
        now,
    ) == {"code": "INVALID_INPUT"}
    assert state == before

    state["specialists"] = []
    before = deepcopy(state)
    assert available_slots(state, "A", "U30", day, now) == {
        "code": "INVALID_INPUT",
    }
    assert state == before


def test_overnight_shift_and_local_date(state: State) -> None:
    now = datetime.fromisoformat(state["now"])
    state["work_intervals"] = [
        {
            "id": "WN",
            "specialist_id": "B",
            "starts_at": "2030-01-15T23:15:00+03:00",
            "ends_at": "2030-01-16T01:15:00+03:00",
        }
    ]
    before = deepcopy(state)
    assert available_slots(state, "B", "U30", date(2030, 1, 16), now) == {
        "code": "OK",
        "starts_at": [
            "2030-01-16T00:15:00+03:00",
            "2030-01-16T00:45:00+03:00",
        ],
        "timezone": "Europe/Moscow",
    }
    assert state == before
    assert create_appointment(
        state,
        "C2",
        "B",
        "U30",
        datetime.fromisoformat("2030-01-15T21:15:00+00:00"),
        "night",
        now,
    ) == {"code": "CREATED", "appointment_id": "P2", "status": "CONFIRMED"}
    before["appointments"].append(
        {
            "id": "P2",
            "client_id": "C2",
            "specialist_id": "B",
            "service_id": "U30",
            "starts_at": "2030-01-16T00:15:00+03:00",
            "ends_at": "2030-01-16T00:45:00+03:00",
            "status": "CONFIRMED",
            "created_at": state["now"],
            "cancelled_at": None,
            "request_key": "night",
        }
    )
    assert state == before


def test_same_key_is_independent_for_each_client(state: State) -> None:
    now = datetime.fromisoformat(state["now"])
    start = datetime.fromisoformat("2030-01-15T11:00:00+03:00")
    initial = deepcopy(state["appointments"])
    first = create_appointment(state, "C2", "A", "U30", start, "same", now)
    second = create_appointment(state, "C3", "B", "U30", start, "same", now)
    assert first == {
        "code": "CREATED",
        "appointment_id": "P2",
        "status": "CONFIRMED",
    }
    assert second == {
        "code": "CREATED",
        "appointment_id": "P3",
        "status": "CONFIRMED",
    }
    assert len(state["appointments"]) == 3
    assert state["appointments"][:1] == initial
    for row, owner, specialist in zip(
        state["appointments"][1:], ("C2", "C3"), ("A", "B"), strict=True
    ):
        assert row["client_id"] == owner
        assert row["specialist_id"] == specialist
        assert row["request_key"] == "same"
        assert row["starts_at"] == start.isoformat()
        assert row["ends_at"] == "2030-01-15T11:30:00+03:00"
        assert row["status"] == "CONFIRMED"


def test_preimplementation_example(state: State) -> None:
    before = deepcopy(state)
    now = datetime.fromisoformat(state["now"])
    day = date.fromisoformat(state["date"])
    assert available_slots(state, "A", "U60", day, now)["starts_at"] == [
        "2030-01-15T11:00:00+03:00",
    ]
    assert state == before
    occupied = datetime.fromisoformat("2030-01-15T10:00:00+03:00")
    assert create_appointment(
        state, "C2", "A", "U60", occupied, "busy", now
    ) == {"code": "SLOT_TAKEN"}
    assert state == before

    start = datetime.fromisoformat("2030-01-15T11:00:00+03:00")
    assert create_appointment(
        state, "C2", "A", "U60", start, "success", now
    ) == {"code": "CREATED", "appointment_id": "P2", "status": "CONFIRMED"}
    before["appointments"].append(
        {
            "id": "P2",
            "client_id": "C2",
            "specialist_id": "A",
            "service_id": "U60",
            "starts_at": "2030-01-15T11:00:00+03:00",
            "ends_at": "2030-01-15T12:00:00+03:00",
            "status": "CONFIRMED",
            "created_at": state["now"],
            "cancelled_at": None,
            "request_key": "success",
        }
    )
    assert state == before
    assert create_appointment(
        state, "C2", "A", "U60", start, "success", now
    ) == {"code": "REPLAYED", "appointment_id": "P2", "status": "CONFIRMED"}
    assert state == before
    assert cancel_appointment(state, "C2", "P2", now) == {
        "code": "OK",
        "appointment_id": "P2",
        "status": "CANCELLED",
    }
    before["appointments"][1].update(
        status="CANCELLED", cancelled_at=state["now"]
    )
    assert state == before


@pytest.mark.parametrize(
    "offset, expected_code",
    [
        pytest.param(-1, "CREATED", id="before-start"),
        pytest.param(0, "INVALID_INPUT", id="at-start"),
        pytest.param(1, "INVALID_INPUT", id="after-start"),
    ],
)
def test_strict_future_boundary(
    state: State, offset: int, expected_code: str
) -> None:
    before = deepcopy(state)
    start = datetime.fromisoformat("2030-01-15T10:00:00+03:00")
    now = start + timedelta(seconds=offset)
    slots = available_slots(state, "B", "U30", start.date(), now)
    assert slots["code"] == "OK"
    assert (start.isoformat() in slots["starts_at"]) == (
        expected_code == "CREATED"
    )
    assert state == before
    result = create_appointment(state, "C2", "B", "U30", start, "edge", now)
    assert result["code"] == expected_code
    if expected_code == "CREATED":
        before["appointments"].append(
            {
                "id": "P2",
                "client_id": "C2",
                "specialist_id": "B",
                "service_id": "U30",
                "starts_at": start.isoformat(),
                "ends_at": "2030-01-15T10:30:00+03:00",
                "status": "CONFIRMED",
                "created_at": now.isoformat(),
                "cancelled_at": None,
                "request_key": "edge",
            }
        )
        assert result == {
            "code": "CREATED",
            "appointment_id": "P2",
            "status": "CONFIRMED",
        }
    else:
        assert result == {"code": "INVALID_INPUT"}
    assert state == before
