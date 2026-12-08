import pytest

from bot.config import load_settings


def test_settings_and_secret_representation() -> None:
    settings = load_settings(
        {
            "BOT_TOKEN": "synthetic-telegram",
            "BOT_SERVICE_TOKEN": "synthetic-service",
            "BACKEND_URL": "http://127.0.0.1:8080/",
        }
    )
    assert settings.backend_url == "http://127.0.0.1:8080"
    assert str(settings.timezone) == "Europe/Moscow"
    assert "synthetic" not in repr(settings)


@pytest.mark.parametrize(
    "key,value",
    [
        ("BOT_TOKEN", ""),
        ("BOT_SERVICE_TOKEN", ""),
        ("BACKEND_URL", "http://user:password@example.test/"),
        ("BACKEND_URL", "file:///tmp/example"),
        ("APP_TIME_ZONE", "Unknown/Zone"),
    ],
)
def test_invalid_configuration(key: str, value: str) -> None:
    env = {"BOT_TOKEN": "test", "BOT_SERVICE_TOKEN": "test"}
    env[key] = value
    with pytest.raises(ValueError):
        load_settings(env)
