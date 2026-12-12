# Локальный запуск

## Весь проект · Compose

Понадобятся Git, работающий Docker Engine и Docker Compose v2. Команды ниже создают новый клон.

```sh
git clone https://github.com/yxngxr1/chat.git
cd chat
cp .env.example .env
```

Файл `.env` в корне репозитория задаёт имя БД, пользователя, пароль, ключ подписи JWT и сроки жизни. Задайте локальные значения. `JwtService` умножает время жизни на 1000 при расчёте даты в миллисекундах, поэтому в переменных `JWT_*_EXPIRATION` нужны секунды. Для HS256 задайте случайный ключ размером не менее 32 байт. В контейнере бэкенда Compose выставляет `DB_SERVER=chat_db`. [Переменные сборки](../../.env.example) · [Конфигурация Compose](../../docker-compose.yaml) · [Расчёт срока JWT](../../backend/chat/src/main/java/com/ssau/chat/security/service/JwtService.java)

Compose включает профиль `dev` и передаёт переменные `CHAT_DEMO_*` из корневого `.env` в Chat. По умолчанию стартовый пользователь не создаётся. Чтобы создать его, задайте вместе `CHAT_DEMO_USERNAME`, `CHAT_DEMO_EMAIL` и `CHAT_DEMO_PASSWORD`. Неполный набор останавливает запуск. Если у вас уже есть `.env`, добавьте нужные строки из образца. Пароль существующего пользователя сохранится.

Стартовый пользователь получает роль `ROLE_USER` даже с логином `admin`. Переменная `CHAT_DEMO_GENERATOR_PASSWORD` задаёт пароль для массово создаваемых пользователей. Для вызова генератора нужна роль `ROLE_ADMIN`.

Для нового тома Compose использует PostgreSQL 17.9. Имя проекта по умолчанию — `vtelegramme`, имя тома — `vtelegramme_chat-data`. При переезде передайте прежнее имя проекта через `docker compose -p <имя>` или `COMPOSE_PROJECT_NAME` и используйте прежние настройки окружения. До запуска сравните поле `volumes.chat-data.name` из `docker compose config --format json` с именем существующего тома. Сверьте major-версию PostgreSQL и путь к данным. После запуска проверьте чтение прежней записи.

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
| PostgreSQL | Порт 5432 опубликован на хосте. `pg_isready` сообщает о приёме подключений. Compose запускает Java после успешной проверки готовности PostgreSQL. |

Для остановки используйте `docker compose down`. Именованный том `chat-data` сохраняет историю. Для диагностики старта сначала откройте `docker compose logs chat_db chat-service`. [Наблюдаемость](observability.md)

## Только API или интерфейс

- **Бэкенд.** Из `backend/chat/` с JDK 21 и доступной PostgreSQL создайте локальный `.env` по [образцу](../../backend/chat/.env.example). Для PostgreSQL на хосте укажите `DB_SERVER=localhost`. Команда запуска — `sh gradlew bootRun` (Windows — `gradlew.bat bootRun`). Wrapper загружает закреплённую версию Gradle при первом запуске.
- **Angular.** Из `frontend/web/` с Node.js 22 и npm выполните `npm ci` и `npm start`. UI работает на 4200, API нужен на 8080. [Скрипты](../../frontend/web/package.json) · [Адрес API](../../frontend/web/src/environment.ts)

### Демоданные

Обычный профиль запускается без демонстрационных пользователей и команд генератора. Для локальной разработки укажите `SPRING_PROFILES_ACTIVE=dev`. Чтобы создать стартового пользователя, задайте вместе `CHAT_DEMO_USERNAME`, `CHAT_DEMO_EMAIL` и `CHAT_DEMO_PASSWORD`. Пустой набор пропускает создание, неполный останавливает запуск. Повторный запуск сохраняет существующую учётную запись. Для массовой генерации пользователей задайте `CHAT_DEMO_GENERATOR_PASSWORD`. Обе команды генератора требуют ADMIN. [Образец окружения](../../backend/chat/.env.example)

## Весь проект · локальный k3d

Команда `make local-up` из корня `chat` собирает образы Chat и Angular с тегом по SHA текущего коммита, поднимает PostgreSQL и дожидается ответа API. Первая установка создаёт Secret с паролем БД и ключом JWT. Повторный запуск использует тот же Secret и PVC. При переносе прежнего стенда команда использует кластер `vtelegramme`, релиз Helm `chat` и namespace `vtelegramme-local`. [Карточка и проверенные версии](../backlog/operations/OPS-01.md)

Понадобятся работающий Docker, Git, Make, Bash, curl, jq, OpenSSL, Python 3 и доступные в PATH k3d 5.8.3, Helm 3.17.3 и kubectl 1.32.3. В первом терминале из корня `chat` выполните:

```sh
make local-up
```

Откройте [интерфейс](http://localhost:8081) или отправьте из Bruno `GET http://localhost:8081/v3/api-docs`. Angular, API и SockJS доступны через один порт. Для проверки записи и истории запустите `make local-smoke`: команда регистрирует отдельного пользователя, создаёт чат и сообщение, обновляет Helm-релиз, перезапускает под PostgreSQL и читает сообщение через API.

Для проверки двух реплик Chat выполните `make local-up VALUES=deploy/values-test.yaml`. Обычный `make local-up` возвращает одну реплику. Команда `k3d cluster stop vtelegramme` останавливает стенд с сохранением данных. Удаление кластера удаляет и его локальную базу.
