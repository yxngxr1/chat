# Локальный запуск

## Весь проект · Compose

Понадобятся Git, работающий Docker Engine и Docker Compose v2. Команды ниже создают новый клон.

```sh
git clone --recurse-submodules https://github.com/yxngxr1/vtelegramme.git
cd vtelegramme
git submodule status
cp .env.example .env
```

Для ранее созданного клона достаточно `git submodule update --init --recursive`. Файл `.env` в корне сборочного репозитория задаёт имя БД, пользователя, пароль, ключ подписи JWT и сроки жизни. Задайте локальные значения. `JwtService` умножает время жизни на 1000 при расчёте даты в миллисекундах, поэтому в переменных `JWT_*_EXPIRATION` нужны секунды. Для HS256 задайте случайный ключ размером не менее 32 байт. В контейнере бэкенда Compose выставляет `DB_SERVER=chat_db`. [Переменные сборки](https://github.com/yxngxr1/vtelegramme/blob/22f5064d54791badfe1c2208e11af0dfb1dbf619/.env.example) · [Конфигурация Compose](https://github.com/yxngxr1/vtelegramme/blob/22f5064d54791badfe1c2208e11af0dfb1dbf619/docker-compose.yaml) · [Расчёт срока JWT](../../src/main/java/com/ssau/chat/security/service/JwtService.java)

**Версия PostgreSQL.** Сейчас образ указан как `postgres` без версии, а том смонтирован в `/var/lib/postgresql/data`. У официального образа с версии 18 изменились расположение данных и рекомендуемая точка монтирования. Для нового локального стенда с текущим Compose можно закрепить совместимый тег `postgres:17` через `docker-compose.override.yml`. Версия существующего тома определяет совместимую major-версию сервера. [Описание официального образа](https://hub.docker.com/_/postgres)

```yaml
services:
  chat_db:
    image: postgres:17
```

```sh
docker compose config --quiet
docker compose up -d --build
docker compose ps
docker compose exec chat_db sh -c 'pg_isready -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
curl -fsS http://localhost:8080/v3/api-docs > /dev/null
```

| Компонент | Адрес и признак готовности |
|---|---|
| Angular | `http://localhost:4200` показывает интерфейс входа. Приложение использует hash-маршруты и вызывает API по имени текущего хоста на порту 8080. |
| Java API | `http://localhost:8080/swagger-ui/index.html` открывает Swagger UI, `/v3/api-docs` отдаёт JSON. |
| PostgreSQL | Порт 5432 опубликован на хосте. `pg_isready` сообщает о приёме подключений. При старте Java проверяйте готовность базы отдельно от порядка запуска контейнеров. |

Для остановки используйте `docker compose down`. Именованный том `chat-data` сохраняет историю. Для диагностики старта сначала откройте `docker compose logs chat_db chat-service`. [Наблюдаемость](observability.md)

## Только API или интерфейс

- **Бэкенд.** Из корня `chat-service` с JDK 21 и доступной PostgreSQL создайте локальный `.env` по [образцу](../../.env.example). Для PostgreSQL на хосте укажите `DB_SERVER=localhost`. Команда запуска — `sh gradlew bootRun` (Windows — `gradlew.bat bootRun`). Wrapper загружает закреплённую версию Gradle при первом запуске.
- **Angular.** Из корня `chat-web` с совместимым Node.js и npm выполните `npm ci` и `npm start`. UI работает на 4200, API нужен на 8080. [Скрипты](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/package.json) · [Адрес API](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/src/environment.ts)

### Демоданные

Обычный профиль запускается без демонстрационных пользователей и команд генератора. Для локальной разработки укажите `SPRING_PROFILES_ACTIVE=dev`. Чтобы создать стартового пользователя, задайте вместе `CHAT_DEMO_USERNAME`, `CHAT_DEMO_EMAIL` и `CHAT_DEMO_PASSWORD`. Пустой набор пропускает создание, неполный останавливает запуск. Повторный запуск сохраняет существующую учётную запись. Для массовой генерации пользователей задайте `CHAT_DEMO_GENERATOR_PASSWORD`. Обе команды генератора требуют ADMIN. [Образец окружения](../../.env.example)

## Весь проект · локальный k3d

В сборочном репозитории `vtelegramme` команда `make local-up` собирает закреплённые версии Chat и Angular, поднимает PostgreSQL и дожидается ответа API. Первая установка создаёт Secret с паролем БД и ключом JWT. Повторный запуск использует тот же Secret и PVC. Для OPS-01 используйте локальную ветку `codex/ops-01` с обеими ревизиями подмодулей. [Карточка и проверенные версии](../backlog/operations/OPS-01.md)

Понадобятся работающий Docker, Git, Make, Bash, curl, jq, OpenSSL, Python 3 и доступные в PATH k3d 5.8.3, Helm 3.17.3 и kubectl 1.32.3. В первом терминале из корня сборочного репозитория выполните:

```sh
make local-up
```

Откройте [интерфейс](http://localhost:8081) или отправьте из Bruno `GET http://localhost:8081/v3/api-docs`. Angular, API и SockJS доступны через один порт. Для проверки записи и истории запустите `make local-smoke`: команда регистрирует отдельного пользователя, создаёт чат и сообщение, обновляет Helm-релиз, перезапускает под PostgreSQL и читает сообщение через API.

Для проверки двух реплик Chat выполните `make local-up VALUES=deploy/values-test.yaml`. Обычный `make local-up` возвращает одну реплику. Команда `k3d cluster stop vtelegramme` останавливает стенд с сохранением данных. Удаление кластера удаляет и его локальную базу.
