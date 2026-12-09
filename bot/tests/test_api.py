import asyncio
import json
from datetime import date
from typing import Self
from unittest.mock import Mock

import aiohttp
import pytest

from bot.api import ApiClient, ApiError

APPOINTMENT = {
    "id": 2,
    "specialistId": 1,
    "specialistName": "Тест А",
    "serviceId": 2,
    "serviceName": "Консультация",
    "startAt": "2030-01-15T11:00:00+03:00",
    "endAt": "2030-01-15T12:00:00+03:00",
    "status": "CONFIRMED",
    "createdAt": "2030-01-15T09:00:00+03:00",
    "cancelledAt": None,
}


class Response:
    def __init__(self, status: int, body: object) -> None:
        self.status = status
        self.body = body

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(self, *args: object) -> None:
        pass

    async def read(self) -> bytes:
        return json.dumps(self.body).encode()


def test_seven_api_operations() -> None:
    async def exercise() -> None:
        cancelled = APPOINTMENT | {
            "status": "CANCELLED",
            "cancelledAt": "2030-01-15T09:01:00+03:00",
        }
        session = Mock(spec=aiohttp.ClientSession)
        session.request.side_effect = [
            Response(200, {"status": "UP"}),
            Response(200, [{"id": 2, "name": "Тест", "durationMinutes": 60}]),
            Response(200, [{"id": 1, "displayName": "Тест А"}]),
            Response(
                200,
                {
                    "timezone": "Europe/Moscow",
                    "slots": [
                        {
                            "startAt": APPOINTMENT["startAt"],
                            "endAt": APPOINTMENT["endAt"],
                        }
                    ],
                },
            ),
            Response(201, APPOINTMENT),
            Response(200, APPOINTMENT),
            Response(200, [APPOINTMENT]),
            Response(200, cancelled),
        ]
        client = ApiClient(session, "http://127.0.0.1:8080", "test")
        assert (await client.health()).status == "UP"
        assert (await client.services(7001))[0].duration_minutes == 60
        assert (await client.specialists(7001, 2))[0].id == 1
        slots = await client.slots(7001, 2, 1, date(2030, 1, 15))
        start_at = slots.slots[0].start_at.isoformat()
        first = await client.create(7001, 2, 1, start_at, "same")
        repeat = await client.create(7001, 2, 1, start_at, "same")
        assert first == repeat
        assert await client.appointments(7001) == [first]
        assert (await client.cancel(7001, first.id)).status == "CANCELLED"

        calls = session.request.call_args_list
        assert [
            (c.args[0], c.args[1].split("/api/v1/")[1]) for c in calls
        ] == [
            ("GET", "health"),
            ("GET", "services"),
            ("GET", "specialists"),
            ("GET", "slots"),
            ("POST", "appointments"),
            ("POST", "appointments"),
            ("GET", "appointments/me"),
            ("POST", "appointments/2/cancel"),
        ]
        assert "Authorization" not in calls[0].kwargs["headers"]
        for call in calls[1:]:
            assert call.kwargs["headers"]["X-Telegram-User-Id"] == "7001"
            assert call.kwargs["headers"]["Authorization"] == "Bearer test"
            assert call.kwargs["allow_redirects"] is False
        assert calls[3].kwargs["params"] == {
            "serviceId": "2",
            "specialistId": "1",
            "date": "2030-01-15",
        }
        assert calls[4].kwargs["json"] == {
            "serviceId": 2,
            "specialistId": 1,
            "startAt": start_at,
        }
        assert calls[4].kwargs == calls[5].kwargs
        assert calls[4].kwargs["headers"]["Idempotency-Key"] == "same"
        assert calls[6].kwargs["params"] == {"scope": "future"}

    asyncio.run(exercise())


@pytest.mark.parametrize(
    "status,body,expected",
    [
        (409, {"code": "SLOT_TAKEN", "message": "Занято"}, "SLOT_TAKEN"),
        (404, {"code": "NOT_FOUND", "message": "Нет"}, "NOT_FOUND"),
        (200, {"unexpected": "secret"}, "SERVICE_UNAVAILABLE"),
        (302, {}, "SERVICE_UNAVAILABLE"),
    ],
)
def test_errors_are_safe(status: int, body: object, expected: str) -> None:
    async def exercise() -> None:
        session = Mock(spec=aiohttp.ClientSession)
        session.request.return_value = Response(status, body)
        client = ApiClient(session, "http://example.test", "fake-secret")
        with pytest.raises(ApiError) as failure:
            await client.services(7001)
        assert failure.value.code == expected
        assert failure.value.status == status
        assert "secret" not in str(failure.value)

    asyncio.run(exercise())


@pytest.mark.parametrize(
    "error",
    [
        TimeoutError("fake-secret"),
        aiohttp.ClientConnectionError("fake-secret"),
    ],
)
def test_transport_failure(error: Exception) -> None:
    async def exercise() -> None:
        session = Mock(spec=aiohttp.ClientSession)
        session.request.side_effect = error
        client = ApiClient(session, "http://example.test", "fake-secret")
        with pytest.raises(ApiError) as failure:
            await client.services(7001)
        assert failure.value.code == "SERVICE_UNAVAILABLE"
        assert failure.value.status is None
        assert "secret" not in str(failure.value)

    asyncio.run(exercise())
