"""Асинхронный клиент семи операций согласованного REST API."""

from datetime import date
from typing import Annotated, Literal

import aiohttp
from pydantic import (
    AwareDatetime,
    BaseModel,
    ConfigDict,
    Field,
    TypeAdapter,
    ValidationError,
)

type PositiveId = Annotated[int, Field(gt=0, le=9223372036854775807)]


class ResponseModel(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)


class Service(ResponseModel):
    id: PositiveId
    name: str
    duration_minutes: Annotated[int, Field(gt=0, le=2147483647)] = Field(
        alias="durationMinutes"
    )


class Specialist(ResponseModel):
    id: PositiveId
    display_name: str = Field(alias="displayName")


class Slot(ResponseModel):
    start_at: AwareDatetime = Field(alias="startAt")
    end_at: AwareDatetime = Field(alias="endAt")


class AvailableSlots(ResponseModel):
    timezone: str
    slots: list[Slot]


class Appointment(ResponseModel):
    id: PositiveId
    specialist_id: PositiveId = Field(alias="specialistId")
    specialist_name: str = Field(alias="specialistName")
    service_id: PositiveId = Field(alias="serviceId")
    service_name: str = Field(alias="serviceName")
    start_at: AwareDatetime = Field(alias="startAt")
    end_at: AwareDatetime = Field(alias="endAt")
    status: Literal["CONFIRMED", "CANCELLED"]
    created_at: AwareDatetime = Field(alias="createdAt")
    cancelled_at: AwareDatetime | None = Field(alias="cancelledAt")


class Health(ResponseModel):
    status: Literal["UP"]


type ErrorCode = Literal[
    "INVALID_INPUT",
    "UNAUTHENTICATED",
    "NOT_FOUND",
    "SLOT_TAKEN",
    "IDEMPOTENCY_CONFLICT",
    "SERVICE_UNAVAILABLE",
]


class ErrorBody(ResponseModel):
    code: ErrorCode
    message: str


class ApiError(Exception):
    """Безопасная ошибка без тела ответа, URL и служебного секрета."""

    def __init__(self, code: ErrorCode, status: int | None = None) -> None:
        super().__init__(code)
        self.code = code
        self.status = status


ERROR_STATUSES = {
    "INVALID_INPUT": 400,
    "UNAUTHENTICATED": 401,
    "NOT_FOUND": 404,
    "SLOT_TAKEN": 409,
    "IDEMPOTENCY_CONFLICT": 409,
    "SERVICE_UNAVAILABLE": 503,
}


class ApiClient:
    def __init__(
        self, session: aiohttp.ClientSession, base_url: str, token: str
    ) -> None:
        self._session = session
        self._base_url = base_url.rstrip("/")
        self._token = token

    async def _request[T](
        self,
        method: str,
        path: str,
        expected: set[int],
        adapter: TypeAdapter[T],
        *,
        user_id: int | None = None,
        params: dict[str, str] | None = None,
        body: dict[str, int | str] | None = None,
        request_key: str | None = None,
    ) -> T:
        headers = {"Accept": "application/json"}
        if user_id is not None:
            headers["Authorization"] = f"Bearer {self._token}"
            headers["X-Telegram-User-Id"] = str(user_id)
        if request_key is not None:
            headers["Idempotency-Key"] = request_key
        try:
            async with self._session.request(
                method,
                f"{self._base_url}/api/v1/{path}",
                headers=headers,
                params=params,
                json=body,
                allow_redirects=False,
            ) as response:
                actual = await response.read()
                status = response.status
        except (aiohttp.ClientError, TimeoutError):
            raise ApiError("SERVICE_UNAVAILABLE") from None
        try:
            if status in expected:
                return adapter.validate_json(actual)
            error = ErrorBody.model_validate_json(actual)
            if ERROR_STATUSES[error.code] == status:
                raise ApiError(error.code, status)
        except ValidationError:
            pass
        raise ApiError("SERVICE_UNAVAILABLE", status)

    async def health(self) -> Health:
        return await self._request("GET", "health", {200}, TypeAdapter(Health))

    async def services(self, user_id: int) -> list[Service]:
        return await self._request(
            "GET",
            "services",
            {200},
            TypeAdapter(list[Service]),
            user_id=user_id,
        )

    async def specialists(
        self, user_id: int, service_id: int
    ) -> list[Specialist]:
        return await self._request(
            "GET",
            "specialists",
            {200},
            TypeAdapter(list[Specialist]),
            user_id=user_id,
            params={"serviceId": str(service_id)},
        )

    async def slots(
        self, user_id: int, service_id: int, specialist_id: int, day: date
    ) -> AvailableSlots:
        return await self._request(
            "GET",
            "slots",
            {200},
            TypeAdapter(AvailableSlots),
            user_id=user_id,
            params={
                "serviceId": str(service_id),
                "specialistId": str(specialist_id),
                "date": day.isoformat(),
            },
        )

    async def create(
        self,
        user_id: int,
        service_id: int,
        specialist_id: int,
        start_at: str,
        request_key: str,
    ) -> Appointment:
        return await self._request(
            "POST",
            "appointments",
            {200, 201},
            TypeAdapter(Appointment),
            user_id=user_id,
            body={
                "serviceId": service_id,
                "specialistId": specialist_id,
                "startAt": start_at,
            },
            request_key=request_key,
        )

    async def appointments(
        self, user_id: int, scope: Literal["future", "history"] = "future"
    ) -> list[Appointment]:
        return await self._request(
            "GET",
            "appointments/me",
            {200},
            TypeAdapter(list[Appointment]),
            user_id=user_id,
            params={"scope": scope},
        )

    async def cancel(self, user_id: int, appointment_id: int) -> Appointment:
        return await self._request(
            "POST",
            f"appointments/{appointment_id}/cancel",
            {200},
            TypeAdapter(Appointment),
            user_id=user_id,
        )
