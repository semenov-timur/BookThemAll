# BookThemAll

Университетская практика по теме «Работа сервиса онлайн-записи к специалистам». Цель проекта — исследовать и реализовать запись клиента на услугу к специалисту, включая выбор доступного времени, подтверждение, просмотр и отмену записи через Telegram.

Ключевой критерий будущей реализации — у одного специалиста не может быть двух действующих записей с пересекающимися временными интервалами, в том числе при одновременном подтверждении.

## Состояние проекта

Подготовительный, исследовательский и аналитический этапы завершены. Подготовлены [контекстная модель IDEF0 A-0](docs/diagrams/idef0-context.png), её [декомпозиция A0](docs/diagrams/idef0-decomposition.png), [логическая ER-модель](docs/diagrams/er-logical.png), блок-схемы и процедурный прототип Python с 34 успешно пройденными тестами. На третьем этапе созданы каркас [серверного модуля](backend/pom.xml) и [объектная модель Java](docs/diagrams/uml-classes.png), реализованы прикладные операции записи в памяти, 49 JUnit-тестов пройдены, 2 сценария опционального переноса пропущены. Фактические ответы и состояния Java и Python совпали во всех 49 шагах 23 общих случаев.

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

Проверка выполнена на macOS 18.12.2026. Установлены Git 2.56.0, Python 3.14.7 и 3.15.0, JDK 17.0.20.1 и 25.0.5, Docker 29.9.2, Compose v5.6.1, Visual Studio Code 1.150.0. Выбраны Python 3.14.7 для прототипа и бота и JDK 17.0.20.1 для серверного модуля. 19.12.2026 выбор JDK подтверждён сборкой Spring Boot 4.2.0 на Maven 3.10.3.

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

Проверено создание двух временных окружений посредством `python3.14 -m venv`, запуск pytest 9.2.0 и Ruff 0.17.8 в отдельном временном окружении, а также выполнение пробного класса Java на JDK 17. Подробные результаты находятся в [журнале](docs/progress.md#environment). Зависимости бота будут закреплены при создании его модуля.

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

В [requirements-dev.txt](prototype/requirements-dev.txt) закреплены версии pytest, Ruff и их зависимостей. Предварительная сверка функций описана в [протоколе](docs/testing/results.md).

## Демонстрация процедурного прототипа

Из корня проекта выполните проверенную команду.

```sh
prototype/.venv/bin/python prototype/main.py
```

Программа загружает `scenarios/base.json` при каждом запуске и использует заданные там часы. Для специалиста А выводятся доступные начала услуг U30 и U60. Затем демонстрируются отказ при пересечении с исходной записью P1, создание записи P2 для клиента C2 на 11:00, повтор той же команды, конфликт подтверждения клиента C3, просмотр собственных записей и отмена P2. До и после действий выводятся строки записей, их количество и статусы. После отмены вновь доступно 11:00 для U60.

Повторные запуски дают одинаковый вывод, исходный JSON сохраняется. Фактический вывод находится в [доказательстве T2.9](docs/evidence/t2-9-demo.txt).

## Проверка процедурного прототипа

Выполните из корня проекта после подготовки окружения.

```sh
prototype/.venv/bin/python -m pytest -q prototype/tests
prototype/.venv/bin/python -m pytest -v prototype/tests
```

В [test_booking.py](prototype/tests/test_booking.py) параметризованы 23 обязательных случая уровня Python из общего JSON (49 шагов) и реализованы десять дополнительных проверок. Для каждого независимого случая заново загружается базовое состояние. Сравниваются прикладной ответ, количество и все поля записей, на отказах и при чтении проверяется неизменность состояния. Дополнительно [test_demo.py](prototype/tests/test_demo.py) проверяет запуск программы и одинаковый вывод из разных директорий. S8 и S19 относятся к возможному расширению R9.

Результат последнего прогона — `34 passed` в корне и чистой копии исходников и контрольных данных. [Протокол](docs/testing/results.md) и [вывод команд](docs/evidence/t2-10-python.txt) сохранены.

## Сборка серверного модуля

Серверный проект использует Temurin 17.0.20.1, Spring Boot 4.2.0 и Maven 3.10.3. Maven Wrapper 3.3.4 входит в репозиторий, версия и SHA-256 архивного дистрибутива закреплены в [maven-wrapper.properties](backend/.mvn/wrapper/maven-wrapper.properties). В `pom.xml` указаны Spring MVC, Bean Validation и тестовые стартеры. Подготовлены доменная модель, прикладные интерфейсы, порты и хранилище в памяти. BookingApplicationService реализует оба прикладных интерфейса, принимает три порта хранения, Clock и часовой пояс организации. Контракт семи операций описан в [OpenAPI 3.1.2](docs/api/openapi.yaml) и проверен по общим сценариям. Реализация HTTP-контроллеров предстоит.

На macOS из корня проекта выполнены следующие команды с явным выбором JDK 17. Кэш Maven помещается в игнорируемый каталог `backend/.local/maven`.

```sh
(
  cd backend
  export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  export PATH="$JAVA_HOME/bin:$PATH"
  export MAVEN_USER_HOME="$PWD/.local/maven"
  ./mvnw -v
  ./mvnw -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" clean verify
)
```

Первая сборка загружает зависимости. Фаза `verify` компилирует приложение под Java 17, выполняет JUnit-тесты и формирует исполняемый `backend/target/bookthemall-backend-0.0.1-SNAPSHOT.jar`. На стадии подготовки проверены запуск контекста, HTTP-обработка JSON и валидация тестового запроса. Подключение внешней базы данных для этих проверок не требуется.

Повторная сборка с тем же окружением и аргументом `-o` успешно выполнена из локального кэша. На задаче T3.1 получено четыре пройденных теста. После подготовки объектной модели в T3.2 успешно выполняются 16 тестов, включая 9 проверок доменных типов и 3 проверки хранилища. Команда запуска собранного приложения в локальном режиме проверена отдельно в T3.1.

```sh
(
  cd backend
  export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  "$JAVA_HOME/bin/java" -jar target/bookthemall-backend-0.0.1-SNAPSHOT.jar \
    --server.address=127.0.0.1 --server.port=0 --spring.main.banner-mode=off
)
```

Tomcat выбирает свободный порт и выводит его в журнал. В текущем каркасе запрос к `/` возвращает HTTP 404. Для остановки процесса в терминале нажмите Ctrl+C. Результаты проверки сохранены в [протоколе](docs/testing/results.md) и [доказательстве T3.1](docs/evidence/t3-1-backend.txt).

Объектная модель представлена на [UML-диаграмме классов](docs/diagrams/uml-classes.png). В ней отражены пакеты `domain`, `application`, `ports`, `persistence` и `errors`. Общие вычисления интервалов выполняются в TimeInterval и WorkInterval, состояние записи изменяется через Appointment. InMemoryBookingRepository реализует три интерфейса получения и хранения данных. Проверки модели и соответствия диаграммы скомпилированным классам зафиксированы в [протоколе T3.2](docs/evidence/t3-2-model.txt).

Контракт фиксирует JSON-поля, положительные числовые идентификаторы, ISO-даты и моменты с явным смещением, заголовки служебной аутентификации и идемпотентности, ответы и ошибки. Для просмотра собственных записей предусмотрен параметр `scope=future|history`. Схемы и примеры проверены валидатором OpenAPI 0.9.0 и JSON Schema 2020-12 в отдельном временном окружении. Результаты и условия проверки зафиксированы в [протоколе T3.3](docs/evidence/t3-3-openapi.txt). HTTP-вызовы операций бронирования будут проверяться после создания контроллеров.

Прикладные операции в памяти проверяются набором [BookingApplicationServiceTests](backend/src/test/java/ru/bookthemall/backend/application/BookingApplicationServiceTests.java). В автономной чистой сборке Maven выполнены 26 JUnit-тестов, из них 10 прикладных, включая проверку состояния после отказов и две параллельные команды в памяти. [Протокол T3.4](docs/evidence/t3-4-application.txt) содержит результат и сверку UML. Проверка конкурентных транзакций PostgreSQL предусмотрена на этапе интеграции.

В [SharedScenarioTests](backend/src/test/java/ru/bookthemall/backend/application/SharedScenarioTests.java) параметризованно загружаются общие `base.json` и `cases.json`. Maven копирует их из `scenarios/` в ресурсы тестов. Для выборочного автономного прогона на macOS из корня проекта выполнена команда:

```sh
(
  cd backend
  export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  export PATH="$JAVA_HOME/bin:$PATH"
  export MAVEN_USER_HOME="$PWD/.local/maven"
  ./mvnw -o -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" -Dtest=SharedScenarioTests test
)
```

В чистой копии серверного модуля и общих JSON получена та же трассировка 49 шагов, включая фактически возвращённые ID. S8 и S19 помечены пропущенными до согласования переноса R9. В полной автономной сборке Maven — 49 пройденных тестов и 2 пропуска, ошибки отсутствуют. [Протокол и трассировка T3.5](docs/evidence/t3-5-shared-scenarios.txt).
