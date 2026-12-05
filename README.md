# BookThemAll

Университетская практика по теме «Работа сервиса онлайн-записи к специалистам». Цель проекта — исследовать и реализовать запись клиента на услугу к специалисту, включая выбор доступного времени, подтверждение, просмотр и отмену записи через Telegram.

Ключевой критерий будущей реализации — у одного специалиста не может быть двух действующих записей с пересекающимися временными интервалами, в том числе при одновременном подтверждении.

## Состояние проекта

Подготовительный и исследовательский этапы завершены. Начат аналитический этап, подготовлены [контекстная модель IDEF0 A-0](docs/diagrams/idef0-context.png), её [декомпозиция A0](docs/diagrams/idef0-decomposition.png) и [логическая ER-модель](docs/diagrams/er-logical.png). Программная реализация предстоит в следующих задачах.

- [План разработки](PLAN.md) — этапы, правила и контрольные сценарии.
- [Требования](docs/requirements.md) — участники, границы, матрица R1–R9 и критерии приёмки.
- [Реестр источников](docs/sources.md) — даты, фрагменты публикаций, тезисы и связь с библиографией.
- [Журнал прогресса](docs/progress.md) — ближайшая задача и подтверждённые результаты.
- [Отчёт практики](report/report.md) — исходник для Texturn.

## Архитектура будущего решения

| Компонент | Назначение |
|---|---|
| `prototype/` | Самостоятельный процедурный прототип Python, работающий с данными в памяти |
| `backend/` | Java и Spring Boot, серверные правила, REST API и транзакции |
| `bot/` | Python и aiogram, клиентский диалог Telegram и обращение к API |
| PostgreSQL | Хранение расписания и записей, защита от пересечений |
| [`scenarios/`](scenarios/README.md) | Общие входы и ожидаемые результаты для обеих реализаций, зафиксированные тестовые часы |

## Проверка среды разработки

Проверка выполнена на macOS 18.12.2026. Установлены Git 2.56.0, Python 3.14.7 и 3.15.0, JDK 17.0.20.1 и 25.0.5, Docker 29.9.2, Compose v5.6.1, Visual Studio Code 1.150.0. Выбран Python 3.14.7 для прототипа и бота, предварительно выбран JDK 17 для серверного модуля.

В корне проекта выполнены следующие команды.

```sh
git --version
git rev-parse --show-toplevel
git status --short --branch
python3 --version
python3.14 --version
python3.14 -m pip --version
java -version
javac -version
/usr/libexec/java_home -v 17 --exec java -version
/usr/libexec/java_home -v 17 --exec javac -version
docker --version
docker compose version
docker info --format '{{.ServerVersion}}'
```

Проверен выбор JDK 17 на время отдельной командной сессии.

```sh
(
  export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  export PATH="$JAVA_HOME/bin:$PATH"
  java -version
  javac -version
)
```

Для проверки редактора использовалась команда `/Applications/Visual\ Studio\ Code.app/Contents/Resources/app/bin/code --version`.

При недоступном Docker Engine запущен установленный Docker Desktop командой `docker desktop start --timeout 30`, после чего `docker info` подтвердил версию сервера 29.9.2. В ограниченной среде для доступа к сокету Docker требуется разрешение системы выполнения команд.

Проверено создание двух временных окружений посредством `python3.14 -m venv`, запуск pytest 9.2.0 и Ruff 0.17.8 в отдельном временном окружении, а также выполнение пробного класса Java на JDK 17. Подробные результаты находятся в [журнале](docs/progress.md#environment). Зависимости бота и Maven Wrapper будут добавлены при разработке соответствующих модулей.

## Подготовка процедурного прототипа

Функции из [prototype/booking.py](prototype/booking.py) используют стандартную библиотеку Python и валидное исходное состояние по формату [контрольных данных](scenarios/README.md). Текущее время и начало записи передаются как `datetime` с часовым поясом, дата поиска — как `date`. Ответы представляются словарями с прикладным кодом результата. Просмотр возвращает копии записей клиента, создание и отмена изменяют переданный список записей при успешном выполнении.

Проверенные команды подготовки локального окружения и статической проверки из корня проекта (macOS, Python 3.14.7).

```sh
python3.14 -m venv prototype/.venv
prototype/.venv/bin/python -m pip install -r prototype/requirements-dev.txt
prototype/.venv/bin/python -m pip check
prototype/.venv/bin/python -m ruff check prototype
prototype/.venv/bin/python -m ruff check --select E,F,I --line-length 79 prototype
```

В [requirements-dev.txt](prototype/requirements-dev.txt) закреплены версии pytest, Ruff и их зависимостей. Предварительная сверка функций описана в [протоколе](docs/testing/results.md). Команды демонстрации и постоянных тестов будут добавлены после T2.9 и T2.10.
