# BookThemAll

Университетская практика по теме «Работа сервиса онлайн-записи к специалистам». Цель проекта — исследовать и реализовать запись клиента на услугу к специалисту, включая выбор доступного времени, подтверждение, просмотр и отмену записи через Telegram.

Ключевой критерий будущей реализации — у одного специалиста не может быть двух действующих записей с пересекающимися временными интервалами, в том числе при одновременном подтверждении.

## Состояние проекта

Подготовительный, исследовательский и аналитический этапы завершены. Подготовлены [контекстная модель IDEF0 A-0](docs/diagrams/idef0-context.png), её [декомпозиция A0](docs/diagrams/idef0-decomposition.png), [логическая ER-модель](docs/diagrams/er-logical.png), блок-схемы и процедурный прототип Python с 34 успешно пройденными тестами. На третьем этапе созданы каркас [серверного модуля](backend/pom.xml) и [объектная модель Java](docs/diagrams/uml-classes.png), реализованы прикладные операции записи в памяти и REST-контроллеры. Пройдены 78 JUnit-тестов, 2 сценария опционального переноса пропущены. Фактические ответы и состояния Java и Python совпали во всех 49 шагах 23 общих случаев.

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

## Локальная PostgreSQL

В `compose.yaml` зафиксирован PostgreSQL 17.11 по digest образа. Сервис `db` публикуется на loopback, имеет проверку готовности и именованный том `pgdata`. Для локального запуска используйте параметры из `.env.example` как учебный пример или собственный `.env` с паролем. Три независимых проекта Compose позволяют разделить рабочие, демонстрационные и тестовые данные.

Проверенные команды для локального образа из корня проекта:

```sh
docker compose --env-file .env.example -p bookthemall up -d --wait --pull never db
POSTGRES_DB=bookthemall_demo POSTGRES_PORT=55434 docker compose --env-file .env.example -p bookthemall-demo up -d --wait --pull never db
POSTGRES_DB=bookthemall_test POSTGRES_PORT=55433 docker compose --env-file .env.example -p bookthemall-test up -d --wait --pull never db
```

| Назначение | Проект | База | Порт | Том |
|---|---|---|---|---|
| Рабочее | bookthemall | bookthemall | 55432 | bookthemall_pgdata |
| Демонстрация | bookthemall-demo | bookthemall_demo | 55434 | bookthemall-demo_pgdata |
| Испытания | bookthemall-test | bookthemall_test | 55433 | bookthemall-test_pgdata |

На этапе T4.1 подтверждены состояние healthy, версия сервера, три раздельные базы и тома. Контрольная строка в отдельной тестовой таблице сохранилась при остановке и повторном старте, после проверки тестовая таблица удалена. [Доказательство T4.1](docs/evidence/t4-1-postgres.txt). Миграции [V1 и V2](backend/src/main/resources/db/migration) применяются Flyway; их повторный запуск сохраняет схему. На учебной тестовой базе выполнена чистая и повторная миграция, проверены пересечение и соседство интервалов. Проверка выполняется из `backend/` с JDK 17 и локальным Maven-кэшем, задав `BOOKTHEMALL_TEST_DB_URL=jdbc:postgresql://127.0.0.1:55433/bookthemall_test`, `POSTGRES_USER` и `POSTGRES_PASSWORD` из примера локального окружения.

```sh
./mvnw -o -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" -Dtest=PostgresMigrationTests test
```

При отсутствии тестового URL тест БД пропускается. [Физическая схема](docs/diagrams/er-physical.png) получена из фактических метаданных.

## Проверка ORM и демонстрационное заполнение

Профиль `postgres` подключает Flyway и Hibernate `ddl-auto=validate`, `memory` сохраняет независимые испытания в памяти. Для проверки ORM на уже запущенной выделенной БД задайте тестовый JDBC URL и локальные учётные данные (см. выше), затем выполните `clean verify` в `backend/`.

Отдельный профиль `demo` автоматически выбирает `bookthemall_demo` на порту 55434. Подготовьте JAR и запущенный демонстрационный контейнер, задайте `POSTGRES_USER` и `POSTGRES_PASSWORD` из локального примера. Из корня проекта проверена команда:

```sh
"$JAVA_HOME/bin/java" -jar backend/target/bookthemall-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=demo --spring.main.web-application-type=none
```

Два запуска в один день сохраняют два вымышленных специалиста, две услуги, четыре пары и 14 рабочих интервалов. График рассчитан на семь будущих дней. Произвольные записи в базе не перезаписываются. На этапе T4.3 проверены ORM и загрузка данных, на T4.4 подключены постоянные прикладные операции. [Доказательство T4.3](docs/evidence/t4-3-orm-demo.txt).

## Сборка серверного модуля

Серверный проект использует Temurin 17.0.20.1, Spring Boot 4.2.0 и Maven 3.10.3. Maven Wrapper 3.3.4 входит в репозиторий, версия и SHA-256 архивного дистрибутива закреплены в [maven-wrapper.properties](backend/.mvn/wrapper/maven-wrapper.properties). В `pom.xml` указаны Spring MVC, Bean Validation и тестовые стартеры. Подготовлены доменная модель, прикладные интерфейсы, порты и хранилище в памяти. BookingApplicationService реализует оба прикладных интерфейса, принимает три порта хранения, BookingTransaction, Clock и часовой пояс организации. Контракт семи операций описан в [OpenAPI 3.1.2](docs/api/openapi.yaml) и проверен по общим сценариям. Семь HTTP-операций реализованы и проверены с хранилищами в памяти и PostgreSQL; профиль postgres используется по умолчанию.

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

Повторная сборка с тем же окружением и аргументом `-o` успешно выполнена из локального кэша. На задаче T3.1 получено четыре пройденных теста. После подготовки объектной модели в T3.2 успешно выполняются 16 тестов, включая 9 проверок доменных типов и 3 проверки хранилища. Команда запуска собранного приложения в локальном режиме с PostgreSQL проверена в T4.4. Запустите нужный контейнер и задайте POSTGRES_USER, POSTGRES_PASSWORD и BOT_SERVICE_TOKEN в окружении процесса. При проверке использовался BOOKTHEMALL_DB_URL=jdbc:postgresql://127.0.0.1:55433/bookthemall_test; рабочий URL по умолчанию — jdbc:postgresql://127.0.0.1:55432/bookthemall.

```sh
(
  cd backend
  export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  "$JAVA_HOME/bin/java" -jar target/bookthemall-backend-0.0.1-SNAPSHOT.jar \
    --server.port=0
)
```

Tomcat выбирает свободный порт и выводит его в журнал. Адрес локального запуска — 127.0.0.1. Перед проверкой API задайте `BOT_SERVICE_TOKEN` в окружении процесса; `APP_TIME_ZONE` по умолчанию равен Europe/Moscow. Техническая операция GET /api/v1/health возвращает 200 и UP при настроенном секрете, при отсутствии корректной конфигурации — 503. Бизнес-операции требуют заголовки Authorization со схемой Bearer и X-Telegram-User-Id. Для остановки процесса в терминале нажмите Ctrl+C. На выделенной PostgreSQL проверен запуск упакованного JAR с временным секретом, 11 сетевых запросов, повтор после перезапуска и конечное состояние БД. Для наполнения каталога используется отдельный профиль demo, рабочая база исходно пуста. [Протокол T4.4](docs/evidence/t4-4-postgres-api.txt).

Объектная модель представлена на [UML-диаграмме классов](docs/diagrams/uml-classes.png). В ней отражены пакеты `domain`, `application`, `ports`, `persistence` и `errors`. Общие вычисления интервалов выполняются в TimeInterval и WorkInterval, состояние записи изменяется через Appointment. InMemoryBookingRepository и PostgresBookingRepository реализуют три интерфейса получения и хранения данных. BookingTransaction задаёт границу транзакций. Проверки модели и соответствия диаграммы скомпилированным классам зафиксированы в [протоколе T3.2](docs/evidence/t3-2-model.txt).

Контракт фиксирует JSON-поля, положительные числовые идентификаторы, ISO-даты и моменты с явным смещением, заголовки служебной аутентификации и идемпотентности, ответы и ошибки. Для просмотра собственных записей предусмотрен параметр `scope=future|history`. Схемы и примеры проверены валидатором OpenAPI 0.9.0 и JSON Schema 2020-12 в отдельном временном окружении. Результаты и условия проверки зафиксированы в [протоколе T3.3](docs/evidence/t3-3-openapi.txt). Реальные ответы MVC и упакованного приложения проверены по этой спецификации.

Прикладные операции в памяти проверяются набором [BookingApplicationServiceTests](backend/src/test/java/ru/bookthemall/backend/application/BookingApplicationServiceTests.java). В автономной чистой сборке Maven выполнены 26 JUnit-тестов, из них 10 прикладных, включая проверку состояния после отказов и две параллельные команды в памяти. [Протокол T3.4](docs/evidence/t3-4-application.txt) содержит результат и сверку UML. Первое испытание конкурентных транзакций PostgreSQL выполнено в T4.4.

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

Контроллеры проверяются наборами [HttpApiScenarioTests](backend/src/test/java/ru/bookthemall/backend/application/HttpApiScenarioTests.java), [HttpApiBoundaryTests](backend/src/test/java/ru/bookthemall/backend/application/HttpApiBoundaryTests.java) и [ApiWiringTests](backend/src/test/java/ru/bookthemall/backend/ApiWiringTests.java). На T3.6 в полной автономной сборке — 78 пройденных JUnit-тестов и два пропущенных опциональных случая. По общим HTTP-данным проверены 19 последовательных случаев (42 ответа), две параллельные пары в памяти, основной путь диалога, служебная аутентификация, валидация и безопасные ошибки. Все 114 сохранённых HTTP-тел прошли проверку схем OpenAPI, 13 именованных примеров совпали. Сценарий S18.1 подтверждён при перезапуске JAR с PostgreSQL. С тестовым JDBC URL чистая сборка выполняет 84 теста успешно, два опциональных случая пропускаются. PostgresApiTests проверяет сквозную цепочку S2 → S3 → просмотр → отмена → повторный поиск, конкуренцию S7 и S16.3, регистрацию и конфликт ключа. [Протокол T4.4](docs/evidence/t4-4-postgres-api.txt).

Локальный [макет диалога](docs/api/dialog_mock.py) читает записанные тестовые HTTP-ответы и воспроизводит пользовательские сообщения и кнопки. Для запуска из корня проекта:

```sh
python3.14 docs/api/dialog_mock.py
```

Макет демонстрирует успешное подтверждение, свои записи и отмену, пустое расписание, обновление времени при конфликте и имитацию потери ответа с повтором той же команды. Фактическая трассировка и текст макета сохранены в [доказательстве T3.6](docs/evidence/t3-6-api.txt).

Итоговое сравнение обеих парадигм приведено в § 3.3 [отчёта](report/report.md): 23 обязательных случая, 49 совпадающих ответов и полных снимков состояния, три отдельно проверенных повтора идентификаторов. Таблица содержит также два опциональных случая переноса. [Доказательство повторного сопоставления T3.7](docs/evidence/t3-7-comparison.txt) включает независимые фактические трассировки Python и Java.


## Клиент Telegram и испытания

Модуль `bot/` использует Python 3.14.7, aiogram 3.34.0, aiohttp 3.14.5 и Pydantic 2.14.4. Закреплены зависимости выполнения и отдельный набор средств проверки. Для создания окружения использован Python 3.14.7; команды из корня репозитория:

```sh
python3.14 -m venv bot/.venv
bot/.venv/bin/python -m pip install -r bot/requirements-dev.txt
bot/.venv/bin/python -m pip check
bot/.venv/bin/python -m pytest -q bot/tests
bot/.venv/bin/ruff check bot
bot/.venv/bin/ruff check --select E,F,I --line-length 79 bot
```

На T4.5 прошли 13 тестов бота: параметры всех семи HTTP-операций, повтор команды, безопасные ошибки, настройки, меню, изоляция диалогов и проверка коротких кнопок. Новый асинхронный клиент проверен с реальным сервером и выделенной PostgreSQL. Профиль и записи синтетического клиента удалены после испытания; [протокол T4.5](docs/evidence/t4-5-bot-client.txt).

Точка входа — `bot/.venv/bin/python -m bot`. Задайте `BOT_TOKEN`, `BOT_SERVICE_TOKEN` (тот же секрет, что у Java), `BACKEND_URL` (адрес запущенного API, по умолчанию http://127.0.0.1:8080) и согласованный `APP_TIME_ZONE`. Значения приведены в [.env.example](.env.example) без токенов. Испытания обработчиков выполняются без подключения к Telegram; без токена точка входа завершается с сообщением о настройках. Реальный long polling проверен на выделенном тестовом боте в двух разрешённых личных чатах. Реализован основной путь /start → «Записаться» → услуга → специалист → дата → время → подтверждение → «Мои записи». Семь дат рассчитываются от текущей даты организации, доступные интервалы поступают из API. При пустом результате можно выбрать другую дату или специалиста. До записи отображаются услуга, специалист, дата, интервал, длительность и часовой пояс. После S3 успешный ответ содержит запись, при SLOT_TAKEN обновляется доступность. На T4.6 пройдены 17 тестов бота, отдельно два синтетических диалога с реальным Java API (18 callback-ответов и проверка двух строк БД). [Доказательство T4.6](docs/evidence/t4-6-booking-dialog.txt).


В «Мои записи» доступны отдельные будущие записи и история. Каждую строку можно открыть для просмотра сведений и времени создания, а у отменённой записи отображается момент отмены. Кнопка «Отменить запись» появляется у подтверждённых будущих записей и открывает отдельный экран подтверждения. Только кнопка «Да, отменить запись» отправляет POST отмены. «Назад», «В меню» и «Прервать диалог» служат для навигации, смены выбора и завершения незаконченного диалога. После отмены клиент получает сохранённый статус, а кнопки ведут к будущим записям и истории. На T4.7 успешно выполнено 22 теста бота и 34 теста процедурного прототипа, а также отдельное испытание S5, S6 и S15 с реальным Java API и PostgreSQL. Получены 33 callback-ответа, сохранены две строки записей (одна подтверждённая). [Доказательство T4.7](docs/evidence/t4-7-cancel-dialog.txt).


Для проверки устойчивости предусмотрена воспроизводимая команда при собранном JAR и запущенной пустой базе проекта bookthemall-test:

```sh
bot/.venv/bin/python -m docs.testing.network_scenarios bot
```

Испытание использует синтетические Telegram Update с реальным Java API и отдельной PostgreSQL, включая независимые выборы, попытку чужого подтверждения, устаревший выбор, потерю ответа после фиксации и повтор команды. На T4.8 пройдены 29 тестов бота и сетевые S13.2, S13.3, S16.2, S18.2. Реальный Telegram требует отдельного разрешённого чата; ход внешнего испытания учитывается в [протоколе T4.8](docs/evidence/t4-8-resilience.txt).


Для независимого испытания конкуренции и сохранности данных на той же тестовой БД используются команды:

```sh
bot/.venv/bin/python -m docs.testing.network_scenarios race
bot/.venv/bin/python -m docs.testing.network_scenarios restart
```

В S7 оба клиента получили одинаковую доступность до барьера, независимые HTTP-соединения дали HTTP 201 и HTTP 409 SLOT_TAKEN, новое SQL-чтение подтвердило одну новую запись и отсутствие пересечений. Проверены прямой отказ PostgreSQL S14.3 с SQLSTATE 23P01, последовательный конфликт S16.1 и пара повторов S16.3. [Протокол T4.11](docs/evidence/t4-11-network-race.txt), [иллюстрация фактического вывода S7](docs/diagrams/s7-network-result.png).


Повтор полного диалога со сменой процесса Java выполняется на изолированном тестовом наборе:

```sh
bot/.venv/bin/python -m docs.testing.network_scenarios lifecycle
```

Проверены два синтетических Telegram-диалога, реальный HTTP API, сохранение записи после перезапуска сервера, отмена и возобновление доступности. [Протокол T4.12](docs/evidence/t4-12-lifecycle.txt).


21.12.2026 вручную пройдена также реальная цепочка в двух личных чатах Telegram на отдельном проекте Compose `bookthemall-telegram-test`. После подтверждения первого клиента второй получил SLOT_TAKEN. Сервер перезапущен с сохранённым томом, полный снимок записи совпал. После отмены первый клиент увидел запись в истории, второй занял освобождённое время. Итоговое SQL-чтение подтвердило две строки, два владельца, один интервал и ноль активных пересечений. Тестовый polling и Java-сервер остановлены, испытательная PostgreSQL сохранена. Секреты хранятся в локальном игнорируемом `.env`.


## Оценка качества кода

Для измерения покрытия добавлена закреплённая версия Coverage.py 7.18.0 в оба тестовых окружения. Установите актуальные `requirements-dev.txt` (см. команды создания окружений выше). Модули измеряются отдельно, конфигурация [.coveragerc](.coveragerc) включает ветви и дочерний запуск консольной демонстрации, исключает тесты и зависимости.

Из корня проекта проверены команды:

```sh
bot/.venv/bin/ruff check --isolated --select E,F,I --line-length 79 --target-version py314 prototype bot docs/api/dialog_mock.py docs/testing/network_scenarios.py
bot/.venv/bin/ruff check --isolated --select B,UP --target-version py314 prototype bot docs/api/dialog_mock.py docs/testing/network_scenarios.py

export BOOKTHEMALL_QUALITY_ROOT="$PWD" COVERAGE_RCFILE="$PWD/.coveragerc"
for quality_module in prototype bot; do
  mkdir -p "$quality_module/.local/quality"
  export COVERAGE_FILE="$PWD/$quality_module/.local/quality/.coverage"
  "$quality_module/.venv/bin/python" -m coverage erase
  "$quality_module/.venv/bin/python" -m coverage run -m pytest -q "$quality_module/tests"
  "$quality_module/.venv/bin/python" -m coverage combine
  "$quality_module/.venv/bin/python" -m coverage report --include="*/$quality_module/*" -m
  "$quality_module/.venv/bin/python" -m coverage json --include="*/$quality_module/*" -o "$quality_module/.local/quality/coverage.json"
  "$quality_module/.venv/bin/python" -m coverage html --include="*/$quality_module/*" -d "$quality_module/.local/quality/html"
done
```

HTML-отчёты сохраняются в `prototype/.local/quality/html/index.html` и `bot/.local/quality/html/index.html`. Для Java с запущенной тестовой PostgreSQL и параметрами JDK 17/Maven из раздела сборки выполнены online и offline прогоны (offline доступен после первой загрузки плагинов):

```sh
# В backend/ с BOOKTHEMALL_TEST_DB_URL, POSTGRES_USER и POSTGRES_PASSWORD тестовой базы
./mvnw -Pquality -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" clean verify
./mvnw -o -Pquality -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" clean verify
```

Профиль `quality` включает JaCoCo 0.8.16 и Checkstyle 12.3.1 с конфигурацией Google Checks. Локальные отчёты — `backend/target/site/jacoco/index.html`, `backend/target/site/jacoco/jacoco.xml` и `backend/target/checkstyle-result.xml`. Предупреждения Checkstyle регистрируются без остановки сборки, покрытие измеряется без фиксированного проходного порога.

На T4.14 выполнены 34 теста прототипа, 29 тестов бота и 92 Java-теста с двумя опциональными пропусками. Основной набор Ruff не выявил замечаний в 22 файлах, дополнительный дал два замечания в тестах. Checkstyle зафиксировал 206 предупреждений. Покрытие операторов прототипа — 96,95 %, бота — 92,88 %, строк Java — 88,01 %. Раздельные показатели ветвей, данные по компонентам и интерпретация приведены в [доказательстве T4.14](docs/evidence/t4-14-quality.txt).

На T4.15 устранены два предупреждения Ruff в тестовом инструментарии. Повтор с объединённым набором E/F/I/B/UP прошёл без замечаний. Покрытие и число пройденных тестов совпали с T4.14, Checkstyle сохранил 206 предупреждений оформления. Все R1–R8 подтверждены в обязательных сценариях, включая повтор сетевого испытания race, bot и lifecycle. [Итоговая матрица требований](docs/testing/results.md#requirements-verification) и [доказательство T4.15](docs/evidence/t4-15-requirements.txt).
