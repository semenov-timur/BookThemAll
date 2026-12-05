"""Проверка обычной точки входа и повторяемости демонстрации."""

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def test_demo_is_reproducible(tmp_path: Path) -> None:
    fixture = ROOT / "scenarios" / "base.json"
    original = fixture.read_bytes()
    command = [sys.executable, str(ROOT / "prototype" / "main.py")]
    first = subprocess.run(
        command, cwd=ROOT, capture_output=True, text=True, check=True
    )
    second = subprocess.run(
        command, cwd=tmp_path, capture_output=True, text=True, check=True
    )
    assert first.stderr == second.stderr == ""
    assert first.stdout == second.stdout
    assert fixture.read_bytes() == original

    output = first.stdout
    assert "A/U30: 10:00, 11:00, 11:30" in output
    assert [
        line for line in output.splitlines() if line.startswith("A/U60:")
    ] == [
        "A/U60: 11:00",
        "A/U60: нет свободного времени",
        "A/U60: 11:00",
    ]
    assert output.count("(SLOT_TAKEN)") == 2
    assert output.count("(CREATED)") == 1
    assert output.count("(REPLAYED)") == 1
    assert "Состояние после попытки (записей: 1)" in output
    assert "Состояние после создания (записей: 2)" in output
    assert "Состояние после повтора (записей: 2)" in output
    assert "Состояние после конфликта (записей: 2)" in output
    assert "Отмена C2 записи P2: выполнено (OK)" in output
    final = output.split("Состояние после отмены", maxsplit=1)[1]
    assert final.startswith(" (записей: 2)")
    assert (
        "P1 | клиент C1 | A/U30 | 10:30–11:00 | подтверждена (CONFIRMED)"
        in final
    )
    assert (
        "P2 | клиент C2 | A/U60 | 11:00–12:00 | отменена (CANCELLED)" in final
    )
    assert "Время отмены: 09:00" in final
