# VTelegramme

Сборочный репозиторий фиксирует совместимые версии Spring-бэкенда (`chat-service`) и Angular (`chat-web-ui`). Начните с чистого клона:

```sh
git clone --branch codex/ops-01 --recurse-submodules https://github.com/yxngxr1/vtelegramme.git
cd vtelegramme
```

## Весь стенд одной командой

Нужны работающий Docker, Git, Make, Bash, curl, jq, OpenSSL, Python 3 и доступные в `PATH` [k3d 5.8.3](https://github.com/k3d-io/k3d/releases/tag/v5.8.3), [Helm 3.17.3](https://github.com/helm/helm/releases/tag/v3.17.3) и [kubectl 1.32.3](https://kubernetes.io/releases/download/).

```sh
make local-up
```

Откройте [чат](http://localhost:8081) и войдите с логином `admin` и паролем `admin`. Это обычный локальный демопользователь. Для проверки через Bruno отправьте `GET http://localhost:8081/v3/api-docs`.

Команда собирает образы подмодулей и устанавливает релиз Helm в namespace `vtelegramme-local` кластера `vtelegramme` (k3s v1.32.3-k3s1). Traefik принимает запросы на `127.0.0.1:8081`. Пути `/api`, `/v3/api-docs` и `/ws` ведут в Spring, остальные — в nginx. Порт 8080 остаётся свободен для Spring, запущенного напрямую или через Compose.

| Действие | Команда |
|---|---|
| Проверить UI и API, записать сообщение, обновить релиз, перезапустить под БД и прочитать сообщение | `make local-smoke` |
| Проверить две реплики Spring | `make local-up VALUES=deploy/values-test.yaml` |
| Вернуть одну реплику или запустить стенд повторно | `make local-up` |
| Остановить с сохранением данных | `k3d cluster stop vtelegramme` |

Пароль БД и ключ JWT создаются один раз. При повторном запуске используются тот же Secret и том PostgreSQL. У каждой реплики Spring свой брокер STOMP в памяти.

## Compose и разработка отдельных компонентов

Для первого запуска Compose скопируйте `.env.example` в `.env`, задайте пароль БД и ключ JWT (для генерации подойдёт `openssl rand -hex 32`). Для нового тома используется PostgreSQL 17.9. Перед подключением существующего тома сверьте major-версию сервера и путь к данным.

| Что запустить | Команда | Адрес на ноутбуке |
|---|---|---|
| Все три контейнера | `docker compose up -d --build` | UI — 4200, API — 8080 |
| Только БД | `docker compose up -d chat_db` | PostgreSQL — 5432 |
| API и БД для Bruno | `docker compose up -d --build chat-service` | [OpenAPI](http://localhost:8080/v3/api-docs) |
| Только nginx с Angular | `docker compose up -d --build chat-web-ui` | [UI](http://localhost:4200), для входа нужен API на 8080 |
| Angular с автоперезагрузкой | `cd chat-web-ui && npm ci && npm start` (Node 22) | UI — 4200, API — 8080 |
| Spring из исходников | `cd chat-service && sh gradlew bootRun` (JDK 21) | API — 8080 |

Для `bootRun` сначала запустите БД. Скопируйте настройки подключения и JWT из корневого `.env` в `chat-service/.env` и укажите `DB_SERVER=localhost:5432`. Compose и k3d включают dev-профиль с демопользователем. У запуска из исходников по умолчанию обычный профиль. Команда `docker compose down` остановит контейнеры и сохранит том.

## Данные и резервная копия

PVC переживает замену пода и остановку стенда. Удаление кластера удаляет локальную БД. Автоматическая выгрузка во внешнее хранилище и восстановление на момент времени запланированы в [DR-01](https://github.com/yxngxr1/chat/blob/fc76b8b5a981c72e2cf532dee8a384adb99d6e81/docs/backlog/operations/DR-01.md).

Ручная копия из k3d сохраняется в файл на ноутбуке. В Bash или zsh выполните:

```sh
export KUBECONFIG="$(mktemp)"
k3d kubeconfig get vtelegramme > "$KUBECONFIG"
umask 077
dump="$HOME/chat-$(date +%Y%m%d-%H%M%S).dump"
kubectl -n vtelegramme-local exec chat-db-0 -- pg_dump -U chat -d chat -Fc > "$dump"
```

Для пробного восстановления используйте **новую пустую БД**. Следующие команды создают её в локальном PostgreSQL, загружают копию и проверяют чтение пользователей:

```sh
restore_db="chat_restore_$(date +%Y%m%d_%H%M%S)"
kubectl -n vtelegramme-local exec chat-db-0 -- createdb -U chat "$restore_db" &&
  kubectl -n vtelegramme-local exec -i chat-db-0 -- pg_restore -U chat \
    --single-transaction --no-owner --no-acl -d "$restore_db" < "$dump" &&
  kubectl -n vtelegramme-local exec chat-db-0 -- psql -U chat -d "$restore_db" -c 'SELECT count(*) FROM app_user'
```
