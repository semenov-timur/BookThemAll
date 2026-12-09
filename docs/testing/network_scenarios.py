"""Сетевые испытания на выделенном проекте bookthemall-test.

Запуск из корня: bot/.venv/bin/python -m docs.testing.network_scenarios bot
Требуется собранный backend JAR и запущенная пустая тестовая PostgreSQL.
"""

import argparse
import asyncio
import json
import os
import queue
import re
import subprocess
import threading
import time
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import UTC, datetime
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from zoneinfo import ZoneInfo

import aiohttp

from bot.api import ApiClient, ApiError, Appointment
from bot.main import build_dispatcher
from bot.tests.telegram import TelegramHarness

ROOT = Path(__file__).resolve().parents[2]
DATABASE = "bookthemall_test"
TOKEN = "synthetic-network-practice"
CLIENT1 = 93001
CLIENT2 = 93002
CLIENT3 = 93003
CLOCK = datetime(2030, 1, 14, 21, 30, tzinfo=UTC)


def sql(query: str) -> str:
    result = subprocess.check_output(
        [
            "docker",
            "compose",
            "--env-file",
            ".env.example",
            "-p",
            "bookthemall-test",
            "exec",
            "-T",
            "db",
            "psql",
            "-U",
            "bookthemall",
            "-d",
            DATABASE,
            "-v",
            "ON_ERROR_STOP=1",
            "-Atc",
            query,
        ],
        cwd=ROOT,
        text=True,
    )
    return result.strip()


def start_backend() -> tuple[subprocess.Popen[str], str]:
    java_home = subprocess.check_output(
        ["/usr/libexec/java_home", "-v", "17"], text=True
    ).strip()
    env = os.environ | {
        "BOOKTHEMALL_DB_URL": f"jdbc:postgresql://127.0.0.1:55433/{DATABASE}",
        "POSTGRES_USER": "bookthemall",
        "POSTGRES_PASSWORD": "bookthemall_local_example",
        "BOT_SERVICE_TOKEN": TOKEN,
        "APP_TIME_ZONE": "Europe/Moscow",
    }
    process = subprocess.Popen(
        [
            str(Path(java_home) / "bin/java"),
            "-jar",
            str(
                ROOT / "backend/target/bookthemall-backend-0.0.1-SNAPSHOT.jar"
            ),
            "--spring.profiles.active=postgres",
            "--server.port=0",
        ],
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    ports: queue.Queue[str] = queue.Queue()

    def read_log() -> None:
        assert process.stdout is not None
        for line in process.stdout:
            match = re.search(r"Tomcat started on port (\d+)", line)
            if match:
                ports.put(match[1])

    threading.Thread(target=read_log, daemon=True).start()
    try:
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError("Сервер завершился при запуске.")
            try:
                return process, f"http://127.0.0.1:{ports.get(timeout=0.5)}"
            except queue.Empty:
                continue
        raise RuntimeError("Истёк срок ожидания запуска сервера.")
    except BaseException:
        stop_backend(process)
        raise


def stop_backend(process: subprocess.Popen[str]) -> None:
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=5)


def count_rows() -> str:
    return sql(
        "SELECT (SELECT count(*) FROM users)"
        "+(SELECT count(*) FROM specialists)"
        "+(SELECT count(*) FROM services)"
        "+(SELECT count(*) FROM appointments)"
        "+(SELECT count(*) FROM work_intervals)"
    )


@contextmanager
def fixture() -> Iterator[None]:
    if sql("SELECT current_database()") != DATABASE or count_rows() != "0":
        raise RuntimeError(
            "Требуется пустая выделенная база bookthemall_test."
        )
    sql("""
        BEGIN;
        INSERT INTO users (id,telegram_id)
        VALUES (83001,93001),(83002,93002),(83003,93003);
        INSERT INTO specialists (id,display_name)
        VALUES (83001,'Тест А'),(83002,'Тест Б');
        INSERT INTO services (id,name,duration_minutes)
        VALUES (83001,'Тест 30',30),(83002,'Тест 60',60);
        INSERT INTO specialist_services (specialist_id,service_id)
        VALUES (83001,83001),(83001,83002),(83002,83001),(83002,83002);
        INSERT INTO work_intervals (id,specialist_id,starts_at,ends_at)
        VALUES (83001,83001,'2030-01-15 10:00+03','2030-01-15 12:00+03'),
               (83002,83002,'2030-01-15 10:00+03','2030-01-15 12:00+03');
        INSERT INTO appointments (id,client_id,specialist_id,service_id,
                  starts_at,ends_at,status,created_at,request_key)
        VALUES (83001,83001,83001,83001,'2030-01-15 10:30+03',
               '2030-01-15 11:00+03','CONFIRMED',
               '2026-12-20 08:00+03','network-p1');
        COMMIT;
    """)
    try:
        yield
    finally:
        sql("""
            BEGIN;
            DELETE FROM appointments WHERE client_id IN (83001,83002,83003);
            DELETE FROM work_intervals WHERE id IN (83001,83002);
            DELETE FROM specialist_services
            WHERE specialist_id IN (83001,83002);
            DELETE FROM services WHERE id IN (83001,83002);
            DELETE FROM specialists WHERE id IN (83001,83002);
            DELETE FROM users WHERE id IN (83001,83002,83003);
            COMMIT;
        """)
        assert count_rows() == "0"
        print("Тестовая фикстура удалена.")


def reset_bookings() -> None:
    sql("DELETE FROM appointments WHERE client_id IN (83002,83003)")
    assert sql("SELECT count(*) FROM appointments") == "1"


def harness(api: ApiClient) -> TelegramHarness:
    dispatcher = build_dispatcher(
        ZoneInfo("Europe/Moscow"), clock=lambda: CLOCK
    )
    return TelegramHarness(dispatcher, api)


async def prepare(
    chat: TelegramHarness,
    user: int,
    service: int = 30,
    specialist: str = "А",
    interval: str = "11:00–11:30",
) -> str:
    await chat.start(user)
    await chat.click(user, "Записаться")
    await chat.click(user, f"Тест {service} · {service} мин")
    await chat.click(user, f"Тест {specialist}")
    await chat.click(user, "15.01.2030")
    await chat.click(user, f"15.01.2030 {interval}")
    return chat.data_for(user, "Подтвердить")


def assert_count(expected: int) -> None:
    assert int(sql("SELECT count(*) FROM appointments")) == expected


class LostResponseClient(ApiClient):
    """Имитация потери первого ответа после реальной фиксации команды."""

    def __init__(
        self,
        session: aiohttp.ClientSession,
        base_url: str,
        token: str,
    ) -> None:
        super().__init__(session, base_url, token)
        self.committed: Appointment | None = None
        self.keys: list[str] = []

    async def create(
        self,
        user_id: int,
        service_id: int,
        specialist_id: int,
        start_at: str,
        request_key: str,
    ) -> Appointment:
        self.keys.append(request_key)
        item = await super().create(
            user_id, service_id, specialist_id, start_at, request_key
        )
        if self.committed is None:
            self.committed = item
            raise ApiError("SERVICE_UNAVAILABLE")
        return item


async def bot_cases(base_url: str) -> None:
    async with aiohttp.ClientSession(
        timeout=aiohttp.ClientTimeout(total=10)
    ) as session:
        api = ApiClient(session, base_url, TOKEN)
        assert (await api.health()).status == "UP"

        chat = harness(api)
        await chat.start(CLIENT2)
        await chat.click(CLIENT2, "Записаться")
        await chat.click(CLIENT2, "Тест 60 · 60 мин")
        await chat.click(CLIENT2, "Тест А")
        await chat.click(CLIENT2, "15.01.2030")
        assert chat.data_for(CLIENT2, "15.01.2030 11:00–12:00")
        assert (
            len(
                (
                    await api.slots(
                        CLIENT2,
                        83002,
                        83001,
                        CLOCK.astimezone(ZoneInfo("Europe/Moscow")).date(),
                    )
                ).slots
            )
            == 1
        )
        await chat.click(CLIENT2, "В меню")
        await chat.click(CLIENT2, "Записаться")
        await chat.click(CLIENT2, "Тест 30 · 30 мин")
        await chat.click(CLIENT2, "Тест Б")
        await chat.click(CLIENT2, "19.01.2030")
        assert "Свободного времени нет" in chat.last(CLIENT2).text
        assert chat.data_for(CLIENT2, "Другая дата")
        assert chat.data_for(CLIENT2, "Другой специалист")
        assert_count(1)
        print("S2/S10.5: U60 в 11:00; день 19.01 у Б пуст, P1 сохранена.")
        await chat.dispatcher.storage.close()

        chat = harness(api)
        first = await prepare(chat, CLIENT2)
        second = await prepare(chat, CLIENT3, 60, "Б", "10:00–11:00")
        assert_count(1)
        await asyncio.gather(
            chat.callback(CLIENT2, first), chat.callback(CLIENT3, second)
        )
        own2, own3 = await asyncio.gather(
            api.appointments(CLIENT2), api.appointments(CLIENT3)
        )
        assert len(own2) == len(own3) == 1
        assert own2[0].specialist_id == 83001 and own2[0].service_id == 83001
        assert own3[0].specialist_id == 83002 and own3[0].service_id == 83002
        await chat.click(CLIENT2, "Мои записи")
        await chat.click(CLIENT3, "Мои записи")
        assert f"Запись №{own2[0].id}" in chat.last(CLIENT2).text
        assert f"Запись №{own3[0].id}" in chat.last(CLIENT3).text
        assert_count(3)
        print(
            "S13.2: два независимых выбора, две записи с верными владельцами."
        )
        await chat.dispatcher.storage.close()
        reset_bookings()

        chat = harness(api)
        first = await prepare(chat, CLIENT2)
        await chat.start(CLIENT3)
        await chat.callback(CLIENT3, first)
        assert "устарела" in chat.telegram.answers[-1].text
        assert_count(1)
        await chat.callback(CLIENT2, first)
        await chat.click(CLIENT3, "Мои записи")
        assert "Будущих записей нет" in chat.last(CLIENT3).text
        assert_count(2)
        print("S13.3: чужая кнопка отклонена; одна новая запись у C2.")
        await chat.dispatcher.storage.close()
        reset_bookings()

        chat = harness(api)
        first = await prepare(chat, CLIENT2)
        second = await prepare(chat, CLIENT3)
        assert_count(1)
        await chat.callback(CLIENT2, first)
        await chat.callback(CLIENT3, second)
        assert "Это время уже занято" in chat.last(CLIENT3).text
        assert chat.data_for(CLIENT3, "15.01.2030 10:00–10:30")
        assert chat.data_for(CLIENT3, "15.01.2030 11:30–12:00")
        assert_count(2)
        print("S16.2: SLOT_TAKEN, обновлены начала 10:00 и 11:30.")
        await chat.dispatcher.storage.close()
        reset_bookings()

        lost_api = LostResponseClient(session, base_url, TOKEN)
        chat = harness(lost_api)
        first = await prepare(chat, CLIENT2)
        await chat.callback(CLIENT2, first)
        assert "Результат пока неизвестен" in chat.last(CLIENT2).text
        assert_count(2)
        await chat.click(CLIENT2, "Мои записи")
        assert lost_api.committed is not None
        assert f"Запись №{lost_api.committed.id}" in chat.last(CLIENT2).text
        await chat.click(CLIENT2, "Повторить подтверждение")
        assert len(lost_api.keys) == 2 and lost_api.keys[0] == lost_api.keys[1]
        assert await api.appointments(CLIENT2) == [lost_api.committed]
        assert_count(2)
        await chat.dispatcher.storage.close()
        restarted = harness(api)
        await restarted.callback(CLIENT2, first)
        assert "устарела" in restarted.telegram.answers[-1].text
        await restarted.start(CLIENT2)
        await restarted.click(CLIENT2, "Мои записи")
        assert (
            f"Запись №{lost_api.committed.id}" in restarted.last(CLIENT2).text
        )
        assert_count(2)
        print("S18.2: ответ отброшен после commit, прежний ключ, один ID;")
        print("перезапуск FSM, старая кнопка отклонена, P2 сохранена.")
        await restarted.dispatcher.storage.close()


def http_request(
    base_url: str,
    path: str,
    user: int,
    *,
    method: str = "GET",
    body: dict[str, int | str] | None = None,
    key: str | None = None,
) -> tuple[int, object]:
    headers = {
        "Authorization": f"Bearer {TOKEN}",
        "X-Telegram-User-Id": str(user),
        "Connection": "close",
    }
    if body is not None:
        headers["Content-Type"] = "application/json"
    if key is not None:
        headers["Idempotency-Key"] = key
    request = Request(
        f"{base_url}/api/v1/{path}",
        method=method,
        headers=headers,
        data=json.dumps(body).encode() if body is not None else None,
    )
    try:
        response = urlopen(request, timeout=12)
    except HTTPError as error:
        response = error
    with response:
        return response.status, json.load(response)


def restart_case() -> None:
    body = {
        "specialistId": 83001,
        "serviceId": 83001,
        "startAt": "2030-01-15T11:00:00+03:00",
    }
    process, base_url = start_backend()
    try:
        # Успешный HTTP-ответ искусственно отброшен после фиксации.
        status, _ = http_request(
            base_url,
            "appointments",
            CLIENT2,
            method="POST",
            body=body,
            key="s18-lost",
        )
        assert status == 201
        assert_count(2)
        status, visible = http_request(base_url, "appointments/me", CLIENT2)
        assert (
            status == 200 and isinstance(visible, list) and len(visible) == 1
        )
        before = sql(
            "SELECT id,status,request_key FROM appointments ORDER BY id"
        )
        print("S18.1: 201 отброшен, список владельца содержит P2; строки=2")
        stop_backend(process)
        process, base_url = start_backend()
        assert (
            sql("SELECT id,status,request_key FROM appointments ORDER BY id")
            == before
        )
        status, visible_after = http_request(
            base_url, "appointments/me", CLIENT2
        )
        assert status == 200 and visible_after == visible
        status, repeated = http_request(
            base_url,
            "appointments",
            CLIENT2,
            method="POST",
            body=body,
            key="s18-lost",
        )
        assert status == 200 and repeated == visible[0]
        assert_count(2)
        print("S18.1: JAR перезапущен, P2 сохранена, повтор 200, прежний ID")
    finally:
        stop_backend(process)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scenario", choices=["bot", "restart"])
    scenario = parser.parse_args().scenario
    with fixture():
        if scenario == "restart":
            restart_case()
        else:
            process, base_url = start_backend()
            try:
                asyncio.run(bot_cases(base_url))
            finally:
                stop_backend(process)


if __name__ == "__main__":
    main()
