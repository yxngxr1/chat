# Локальный запуск

## Весь проект · Compose

Понадобятся Git, работающий Docker Engine и Docker Compose v2. Команды ниже создают новый клон.

```sh
git clone https://github.com/yxngxr1/chat.git
cd chat
cp .env.example .env
```

Файл `.env` в корне репозитория задаёт имя БД, пользователя, пароль, ключ подписи JWT и сроки жизни. Задайте локальные значения. В `JWT_*_EXPIRATION` задавайте секунды. Для HS256 задайте случайный ключ размером не менее 32 байт. В контейнере бэкенда Compose выставляет `DB_SERVER=chat_db`. [Переменные сборки](../../.env.example) · [Конфигурация Compose](../../docker-compose.yaml) · [Расчёт срока JWT](../../backend/chat/src/main/java/com/ssau/chat/security/service/JwtService.java)

Compose включает профили `dev,legacy-auth` и передаёт переменные `CHAT_DEMO_*` из корневого `.env` в Chat. По умолчанию стартовый пользователь не создаётся. Чтобы создать его, задайте вместе `CHAT_DEMO_USERNAME`, `CHAT_DEMO_EMAIL` и `CHAT_DEMO_PASSWORD`. Неполный набор останавливает запуск. Если у вас уже есть `.env`, добавьте нужные строки из образца. Пароль существующего пользователя сохранится.

Стартовый пользователь получает роль `ROLE_USER` даже с логином `admin`. Переменная `CHAT_DEMO_GENERATOR_PASSWORD` задаёт пароль для массово создаваемых пользователей. Для вызова генератора нужна роль `ROLE_ADMIN`.

Compose использует PostgreSQL 17.9. По умолчанию проект называется `vtelegramme`, том — `vtelegramme_chat-data`. На пустой БД [Flyway применяет V1, V2, V3 и V4](../../backend/chat/src/main/resources/db/migration), затем Hibernate проверяет её. При повторном запуске используйте тот же проект и файл окружения. Непустую схему без истории Flyway сервис отвергнет.

### Переход со старой локальной БД

Сохраните прежний том, версию приложения и файл окружения для отката. Даты в старой схеме записаны без зоны. Перенос данных требует подтверждения исходной зоны и отдельной миграции. Не включайте автоматический baseline и не очищайте том.

1. Выйдите из прежней сессии, закройте вкладки. Освободите порты 5432, 8080 и 4200, остановив прежний проект командой `docker compose stop` в его каталоге.
2. Создайте отдельный `db01.env` из `.env.example`. Задайте новые пароль БД и случайный `JWT_SECRET_KEY` (например, получите ключ через `openssl rand -hex 32`). Переменные оболочки имеют приоритет над файлом, поэтому запускайте в среде без прежних значений. Токены прежней базы не должны открывать аккаунт с тем же логином.
3. Для этого запуска укажите `export COMPOSE_PROJECT_NAME=chat-db01 COMPOSE_ENV_FILES=db01.env` в отдельном терминале. Проверьте имя тома перед запуском. Если `chat-db01_chat-data` уже занят, выберите свободное имя проекта. При чистой установке достаточно обычного `.env` и свободного тома по умолчанию.

```sh
docker compose config --quiet
docker compose config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["volumes"]["chat-data"]["name"])'
docker volume ls --format '{{.Name}}'
```

После сверки запустите весь проект и войдите заново. На чистой БД сначала зарегистрируйтесь, если нет стартового пользователя.

```sh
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

Для остановки используйте `docker compose down`. Для отката выйдите из новой сессии, остановите новый проект и в прежнем окружении запустите обе прежние версии с их томом и ключом JWT. Данные разных томов автоматически не объединяются. Именованный том `chat-data` сохраняет историю. Для диагностики старта сначала откройте `docker compose logs chat_db chat-service`. [Наблюдаемость](observability.md)

## Только API или интерфейс

- **Бэкенд.** Из `backend/chat/` с JDK 21 и пустой либо управляемой Flyway PostgreSQL создайте локальный `.env` по [образцу](../../backend/chat/.env.example). Для PostgreSQL на хосте укажите `DB_SERVER=localhost`. Для текущего Angular задайте `SPRING_PROFILES_ACTIVE=legacy-auth`. Команда запуска — `sh gradlew bootRun` (Windows — `gradlew.bat bootRun`). Wrapper загружает закреплённую версию Gradle при первом запуске.
- **Angular.** Из `frontend/web/` с Node.js 22 и npm выполните `npm ci` и `npm start`. UI работает на 4200, API нужен на 8080. [Скрипты](../../frontend/web/package.json) · [Адрес API](../../frontend/web/src/environment.ts)

### Демоданные

Обычный профиль запускается без демонстрационных пользователей и команд генератора. Для локальной разработки укажите `SPRING_PROFILES_ACTIVE=dev,legacy-auth`. Чтобы создать стартового пользователя, задайте вместе `CHAT_DEMO_USERNAME`, `CHAT_DEMO_EMAIL` и `CHAT_DEMO_PASSWORD`. Пустой набор пропускает создание, неполный останавливает запуск. Повторный запуск сохраняет существующую учётную запись. Для массовой генерации пользователей задайте `CHAT_DEMO_GENERATOR_PASSWORD`. Обе команды генератора требуют ADMIN. [Образец окружения](../../backend/chat/.env.example)

Для добавления сообщений в существующий чат администратор должен состоять в нём. Массовое заполнение создаёт историю только в новых чатах. Его размеры настраиваются с профилями `dev,legacy-auth` через `chat.demo.generator.users`, `chat.demo.generator.chats` и `chat.demo.generator.messages-per-user`. По умолчанию это 1 млн пользователей, 100 тыс. чатов и 100 сообщений от каждого участника. Для малого набора используйте 10, 1 и 1 соответственно.

## Первое обновление с Flyway V1 до V2

Этот порядок нужен для уже работающей БД с успешной V1. Новая установка пройдёт все четыре миграции автоматически. [V2](../../backend/chat/src/main/resources/db/migration/V2__message_events.sql) заполняет позиции всей истории и строит индекс. Перед обновлением оцените длительность и свободное место на копии данных. Остановите входящий трафик, генератор и все процессы Chat с доступом к этой БД. Исключите одновременное обновление стенда другими процессами.

**Compose.** С прежними настройками проекта выполните `docker compose stop chat-service`. Оставьте `chat_db` работающей. Дождитесь окончания транзакций, сохраните резервную копию через `docker compose exec -T chat_db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc'` с перенаправлением в новый защищённый файл вне репозитория. Проверьте копию на отдельной БД. Для обновления используйте `docker compose up -d --build` и прежний том.

**k3d.** На выделенном стенде с запущенной PostgreSQL в отдельном Bash из корня проверьте контекст и релиз. Сохраните параметры запуска, число реплик, образы и ревизию. Масштабируйте только Chat. Команда `make local-up` сама старые реплики не останавливает.

```bash
source deploy/common.sh
use_local_cluster
local_helm history "$release"
kube get deployment "$release-api"
kube scale deployment "$release-api" --replicas=0
kube wait --for=delete pod -l "app=$release-api" --timeout=3m
kube get pods -l "app=$release-api"
```

Убедитесь, что подов Chat нет и запрос ниже не показывает незавершённых транзакций приложения. Сохраните копию вне репозитория. Проверьте архив и пробное восстановление на отдельной БД до запуска обновления.

```bash
chat_sql() {
  kube exec -i "$release-db-0" -- sh -ec 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'
}
echo "SELECT pid, state FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid() AND xact_start IS NOT NULL" | chat_sql
backup_dir=$(mktemp -d)
kube exec "$release-db-0" -- sh -ec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$backup_dir/chat-v1.dump"
kube exec -i "$release-db-0" -- pg_restore --list < "$backup_dir/chat-v1.dump"
```

Повторите `make local-up` из чистого дерева с теми же `VALUES` и `AUTH`, включая `AUTH=1`, если был включён Keycloak. [Проверка перед Helm](../../deploy/local-up.sh) остановит обновление с V1, V2 или V3 при ненулевом числе желаемых реплик или наличии подов Chat, включая завершающиеся. Если PVC есть, а состояние схемы неизвестно, восстановите доступ к PostgreSQL с исходными Secret и PVC. При успешной V4 обычное обновление снова доступно.

**Проверка перед открытием трафика.** В k3d выполните `kube rollout status deployment/"$release-api"` и передайте SQL ниже в `chat_sql`. В Compose проверьте `docker compose ps`, логи старта Chat и выполните запросы через psql в `chat_db`. Ожидаются успешные V1, V2, V3 и V4 по одному разу, пустой результат второго запроса и отсутствие новых событий за старую переписку. Сверьте число сообщений и контрольные строки с копией.

```sql
SELECT version, success, checksum FROM flyway_schema_history WHERE version IN ('1','2','3','4') ORDER BY version;
SELECT c.id FROM chat c LEFT JOIN message m ON m.chat_id=c.id GROUP BY c.id
HAVING c.last_position <> count(m.id) OR c.last_position <> coalesce(max(m.created_position),0)
    OR bool_or(m.version <> 1);
SELECT (SELECT count(*) FROM message_change), (SELECT count(*) FROM message_outbox);
```

Проверка равенства счётчика числу строк применима только сразу после первого перехода до новых команд. После открытия записи учитывайте [ограничения отката](delivery.md#переход-на-v2-и-откат).

## Первое обновление с V2 до V3

Соблюдайте [порядок поставки и границу отката](delivery.md#переход-на-v3-и-откат). Для остановки всех реплик и копии БД примените команды [предыдущего раздела](#первое-обновление-с-flyway-v1-до-v2). В Compose перед обновлением выполните `docker compose stop chat-service`. Перед стартом убедитесь в отсутствии работающих процессов Chat. Сравните с копией ID и число пользователей, составы и позиции чатов, версии сообщений, event_id журнала и outbox. В V3 прежние строки `app_user` должны получить `ACTIVE` и пустую пару issuer/subject. Войдите заново. JWT до этого обновления больше не принимаются.

## Первое обновление с V3 до V4

Остановите все реплики Chat и издатель перед миграцией по [командам остановки и резервного копирования](#первое-обновление-с-flyway-v1-до-v2). Сохраните и проверьте копию V3. Старый издатель не понимает строки `read`, поэтому проверка перед Helm требует отсутствие подов Chat. После обновления проверьте успешную V4, сохранность сообщений и исходную нулевую позицию участников. `make local-delivery-smoke PROFILE=oidc` проверяет запись прочтения через REST, кадр WSS, доступ и повтор. [Граница отката](delivery.md#переход-на-v4-и-откат)

## Весь проект · локальный k3d

Старый PVC со схемой Hibernate оставьте прежнему релизу. Для V1 используйте чистый стенд с отдельными PVC и Secret. Из чистого рабочего дерева `make local-up` собирает образы Chat, Gateway и Angular с тегом по SHA текущего коммита, поднимает PostgreSQL и дожидается ответа API через Gateway. Первая установка создаёт Secret с паролем БД и ключом JWT и отдельный TLS Secret приложения. Повторный запуск использует прежние Secret и PVC. По умолчанию команда использует кластер `vtelegramme`, релиз Helm `chat` и namespace `vtelegramme-local`. [Карточка и проверенные версии](../backlog/operations/OPS-01.md)

Понадобятся работающий Docker, Git, Make, Bash, curl, jq, OpenSSL с поддержкой `req -addext`, Python 3 и доступные в PATH k3d 5.8.3, Helm 3.17.3 и kubectl 1.32.3. В первом терминале из корня `chat` выполните

```sh
make local-up
```

Откройте [интерфейс](http://localhost:8081) или отправьте из Bruno `GET http://localhost:8081/v3/api-docs`. Angular, API и SockJS доступны через один порт. Для проверки записи и истории запустите `make local-smoke`: команда регистрирует отдельного пользователя, создаёт чат и сообщение, обновляет Helm-релиз, перезапускает под PostgreSQL и читает сообщение через API.

Для двух реплик Chat и Gateway выполните `make local-up VALUES=deploy/values-test.yaml`. Обычный `make local-up` возвращает по одной реплике. Команда `k3d cluster stop vtelegramme` останавливает стенд с сохранением данных. Удаление кластера удаляет и его локальную базу.

### Gateway в k3d

Новый кластер публикует HTTP на `127.0.0.1:8081` и HTTPS на `127.0.0.1:8443`. [Ingress](../../deploy/chart/templates/ingress.yaml) принимает приложение на `https://chat.localhost:8443` и Keycloak на `https://auth.localhost:8443`. Оба порта должны быть свободны при запуске.

Если в старом кластере есть данные, остановите его с сохранением томов и выберите отдельный кластер для демо командой `export LOCAL_CLUSTER=delivery-demo`. В каждом терминале используйте один Docker и то же имя кластера. При первом запуске `local-up` создаст кластер с отдельной базой.

```sh
make local-up AUTH=1 VALUES=deploy/values-test.yaml
npm ci --prefix deploy/gateway-test --ignore-scripts
make local-gateway-smoke
```

В старых кластерах без порта 8443 команду `make local-tls` выполняют в отдельном терминале. Она использует временный проброс через kubectl. Если после закрытия WSS появляется `broken pipe`, для демо используйте новый кластер с портом на балансировщике. В новых кластерах `make local-tls` только подтверждает наличие порта.

[Проверка](../../deploy/gateway-smoke.sh) сверяет Ingress, поды и [ответы Gateway](../../deploy/gateway-test/smoke.mjs). Она создаёт пользователя Chat, проверяет старый SockJS/STOMP, запрет параметров URL и отказ гостю или неверному токену в `wss://chat.localhost:8443/ws/events`.

**Go Delivery.** В test с AUTH=1 [чарт](../../deploy/chart/templates/delivery.yaml) поднимает две реплики и внутренний Redis. Пароль создаётся в Secret `chat-redis`. В local и без Keycloak маршрут событий выключен. Для сквозного теста на том же стенде нужны зависимости Gateway выше и NSS certutil из [проверки входа](#keycloak-в-k3d).

```sh
npm ci --prefix deploy/auth-test --ignore-scripts
deploy/auth-test/node_modules/.bin/playwright install firefox
make local-delivery-smoke
```

Команда включает проверку Gateway. Затем две сессии Firefox регистрируют тестовых пользователей в Keycloak через PKCE. [Клиент WSS](../../deploy/gateway-test/delivery.mjs) открывает три соединения и проверяет адресную доставку из Redis до и после отключения одного устройства. В test с прежним входом уведомления публикует сам тест, а Angular использует STOMP. Для отправки через REST и получения событий в Angular используйте [профиль OIDC](#изолированный-chat-с-keycloak).

Для ручного запроса получите публичный CA приложения. В браузере импортируйте его только во временный профиль.

```sh
bash -c 'source deploy/common.sh; use_local_cluster; kube get secret chat-gateway-tls -o json' |
  jq -er '.data["ca.crt"] | @base64d' > "${TMPDIR:-/tmp}/vtelegramme-chat-ca.crt"
curl --cacert "${TMPDIR:-/tmp}/vtelegramme-chat-ca.crt" --resolve chat.localhost:8443:127.0.0.1 \
  -fsS https://chat.localhost:8443/v3/api-docs | jq .openapi
```

**Возврат к local.** Выполните `make local-up` и `make local-gateway-smoke PROFILE=local`. Проверка ожидает отсутствие Delivery и 404 на новом пути. Для сохранения Keycloak при переходе используйте `make local-up AUTH=1`. Не направляйте токены в старые версии test с echo. При необходимости откатить весь чарт выберите успешную ревизию с выключенным маршрутом событий через `helm history chat -n vtelegramme-local --kube-context "k3d-${LOCAL_CLUSTER:-vtelegramme}"` и выполните `helm rollback chat <ревизия> -n vtelegramme-local --kube-context "k3d-${LOCAL_CLUSTER:-vtelegramme}" --wait --timeout 8m`. Для обеих команд нужен kubeconfig этого кластера. В отдельном терминале Bash его можно получить через `source deploy/common.sh` и `use_local_cluster`. Откат к версии до GW-01 возвращает прямой маршрут API через Ingress. Сохраните локальные образы выбранной ревизии, PVC и Secret.

### Keycloak в k3d

[AUTH-01](../backlog/identity/AUTH-01.md) добавляет необязательный режим к чистому стенду с Flyway. Вход в Angular по-прежнему обслуживает Chat. Для realm Keycloak нужны отдельные учётные записи. Для генерации TLS нужен OpenSSL с поддержкой `req -addext`. Проверено на Docker ARM64 с 5 ГиБ памяти. Освободите loopback-порты 8081 и 8443.

Если старый кластер должен остаться на прежнем Docker, используйте отдельный Docker Engine. Например, в Colima создайте профиль командой `colima start auth01 --activate=false --cpu 3 --memory 5 --disk 25`. В каждом терминале задайте `export DOCKER_HOST="unix://$HOME/.colima/auth01/docker.sock"` и проверьте `docker info`, `k3d cluster list`. Переменная `DOCKER_CONTEXT` имеет приоритет над `DOCKER_HOST`. После проверки остановите отдельный профиль командой `colima stop auth01`.

В первом терминале запустите стенд из чистого рабочего дерева.

```sh
make local-up AUTH=1
make local-auth
```

Первая команда применяет [values-auth.yaml](../../deploy/values-auth.yaml) поверх local. Для двух реплик Chat используйте `make local-up AUTH=1 VALUES=deploy/values-test.yaml`. Вторая команда проверяет наличие порта 8443. Только для старых кластеров она держит проброс через kubectl до Ctrl+C.

**Проверка входа.** Нужны Node.js 22 или новее, npm и NSS `certutil` (в macOS пакет Homebrew `nss`, в Ubuntu — `libnss3-tools`). Оба терминала должны использовать один Docker. При первом запуске установите зависимости теста.

```sh
npm ci --prefix deploy/auth-test --ignore-scripts
deploy/auth-test/node_modules/.bin/playwright install firefox
make local-auth-smoke
```

[Тест](../../deploy/auth-smoke.sh) проверяет TLS и discovery, запускает временный pod с образом web для сравнения JWKS и создаёт отдельные профили Firefox. Только эти профили доверяют тестовому CA. [Сценарий Playwright](../../deploy/auth-test/sessions.mjs) перехватывает возврат на `http://localhost:8081/` до загрузки Angular. Регистрация, редактирование профиля, смена пароля, PKCE, обмен кода, refresh и обе консоли работают через реальный Ingress. Каждый прогон создаёт нового пользователя со случайным паролем. Тест использует временного администратора свежего стенда. Для проверки восстановления на изолированном стенде вместо обычного теста выполните `bash deploy/auth-smoke.sh --restart`. Он дополнительно пересоздаст поды БД Keycloak и самого Keycloak, проверит готовность БД и повторит вход с тем же профилем. Во время этой проверки вход временно недоступен.

**Ручная проверка.** Получите публичный сертификат CA и проверьте issuer без отключения TLS. Для ручного входа импортируйте этот сертификат только во временный профиль Firefox как доверенный центр для сайтов. Закрытый ключ CA уничтожается после установки.

```sh
bash -c 'source deploy/common.sh; use_local_cluster; kube get secret chat-keycloak-tls -o json' |
  jq -er '.data["ca.crt"] | @base64d' > "${TMPDIR:-/tmp}/vtelegramme-ca.crt"
curl --cacert "${TMPDIR:-/tmp}/vtelegramme-ca.crt" -fsS \
  https://auth.localhost:8443/realms/vtelegramme/.well-known/openid-configuration | jq .issuer
```

[Account Console](https://auth.localhost:8443/realms/vtelegramme/account/) показывает профиль и активные устройства. В [Admin Console](https://auth.localhost:8443/admin/master/console/) первый вход выполняет `bootstrap` из master. Его пароль лежит в ключе `KC_BOOTSTRAP_ADMIN_PASSWORD` Secret `chat-keycloak-admin` в namespace `vtelegramme-local`. Для долгоживущего стенда создайте в master постоянного администратора с индивидуальным паролем и ролью `admin`. Проверьте его вход в отдельном браузере и удалите временного пользователя. Смена содержимого Secret не сбрасывает пароль в существующей БД. [Восстановление доступа](https://www.keycloak.org/server/bootstrap-admin-recovery)

**Повторный запуск и откат.** Сохраняйте `AUTH=1` при каждом обновлении с Keycloak. Обычный `make local-up` удаляет компоненты Keycloak из релиза. PVC `data-chat-keycloak-db-0` и три Secret остаются. Включение флага возвращает прежний realm. Если у существующего PVC потерян `chat-keycloak-db`, восстановите исходный Secret с обоими паролями из защищённой копии. При истечении сертификата перевыпустите Secret `chat-keycloak-tls` и обновите доверие тестового профиля. Удаление кластера уничтожает локальные данные.

[Импорт JSON](../../deploy/chart/vtelegramme-realm.json) создаёт отсутствующий realm. Изменения уже созданного realm проводите отдельной версионированной миграцией через Admin REST API с проверкой на копии и планом возврата. Обновляйте JSON для новых установок вместе с миграцией. Откат Helm не отменяет изменения в самой БД.


### Изолированный Chat с Keycloak

Для входа через Angular нужны [зависимости проверки Delivery](#gateway-в-k3d), включая Firefox и NSS certutil, и отдельный кластер с чистыми БД. В старом realm до AUTH-03 нет HTTPS-адреса возврата. Повторный запуск Helm его не добавит. Освободите порты 8081 и 8443. Если их занимает `publisher-demo`, остановите его командой `k3d cluster stop publisher-demo` с сохранением томов.

```sh
export LOCAL_CLUSTER=auth03-demo
make local-up PROFILE=oidc
bash deploy/auth-smoke.sh --web
make local-delivery-smoke PROFILE=oidc
```

`PROFILE=oidc` применяет `values-oidc.yaml` поверх test, включает [вход Angular через Keycloak](../architecture/identity-access.md#angular-с-keycloak), запускает одну реплику Chat и две Delivery. Пароль Redis берётся из Secret `chat-redis`. При обновлении сохраняйте `LOCAL_CLUSTER` и `PROFILE=oidc`. Для возврата к прежнему кластеру выполните `k3d cluster stop auth03-demo`, `export LOCAL_CLUSTER=publisher-demo` и `k3d cluster start "$LOCAL_CLUSTER"`.

- [Проверка Angular](../../deploy/auth-test/web.mjs) открывает приложение в двух временных профилях Firefox с доверием обоим CA. Она создаёт двух пользователей и по одному чату SELF, ускоряет таймер браузера для настоящего refresh, проверяет смену сокета, выход из одной сессии и повторный вход. Затем открывает общий PRIVATE, проверяет один POST и по одной строке у обоих участников. Фоновая вкладка получателя не отправляет PUT прочтения; возврат к сообщению сохраняет позицию и показывает отправителю «Прочитано». Перезагрузка отправителя восстанавливает отметку через receipts. На время второй отправки проверка отключает WSS получателя и проверяет восстановление истории после `ready`. Доступ администратора не нужен.
- [Проверка Delivery](../../deploy/gateway-test/delivery.mjs) сохраняет HTTP callback на 8081. Она отправляет сообщения через HTTPS в SELF и PRIVATE и сверяет кадры WSS с UUID из outbox. Второй пользователь должен получить только PRIVATE.
- Для ручного входа импортируйте публичные CA [приложения](#gateway-в-k3d) и [Keycloak](#keycloak-в-k3d) в каждый временный профиль Firefox. Откройте [чат](https://chat.localhost:8443/) и выберите «Создать аккаунт» или «Войти через Keycloak». Нужны два отдельных профиля браузера, поскольку вкладки одного профиля используют общую сессию Keycloak.

Для ручной проверки у первого пользователя выберите «Начать диалог», найдите второго по нику и создайте чат. Откройте его и отправьте сообщение. После первого уведомления у второго пользователя появится диалог в списке. Откройте его и ответьте. Сообщение появится в первом браузере без перезагрузки. [Как обновляется история](../architecture/messaging.md#диалог-с-oidc)

Playwright принудительно считает страницы Firefox активными, поэтому проверка READ-02 эмулирует `visibilityState` и `hasFocus`; HTTP, геометрия строк, IntersectionObserver и WSS остаются настоящими. Для ручной проверки фоновой вкладки переключите получателя на другую вкладку до отправки, затем вернитесь к сообщению: «Отправлено» должно смениться на «Прочитано». Обновите страницу отправителя и убедитесь, что отметка сохранилась.

При первом запуске профиля создаётся Secret `chat-deletion`. Доставка не требует административных прав Keycloak. Для удаления учётных записей настройте отдельного клиента по шагу 1 ниже с тем же Secret.

`AUTH=1` сохраняет старый вход Angular. Для OIDC нужен отдельный релиз и чистая база. [Overlay](../../deploy/values-oidc.yaml) применяйте последним. Там указано только имя отдельного Secret `chat-deletion` с ключом `CHAT_KEYCLOAK_CLIENT_SECRET`. Сгенерируйте случайный секрет, минимум 32 байта. Передайте его отдельно от bootstrap и `chat-web`. Клиент импорта выключен до настройки. Не передавайте секрет в Helm values, командную строку, логи или репозиторий.

1. В выделенном realm нового или существующего Keycloak 26.8.2 выполните `node deploy/configure-deletion.mjs` из корня с переменными окружения `KEYCLOAK_URL` (HTTPS либо loopback), `KEYCLOAK_ADMIN_TOKEN` администратора настройки и `CHAT_KEYCLOAK_CLIENT_SECRET`. Удалите служебные переменные из окружения после вызова. Скрипт повторяемый. Он настраивает только `chat-deletion`, ограничивает scope роли и назначает service account роль `realm-management/manage-users`. Она шире удаления, поэтому нужен отдельный realm. В [26.8.2](https://github.com/keycloak/keycloak/blob/26.8.2/services/src/main/java/org/keycloak/services/resources/admin/AdminRoot.java) нужен также scope `kc-admin-api` и соответствующая аудитория Admin REST.
2. Запустите Chat без `legacy-auth` с `CHAT_KEYCLOAK_ISSUER=https://auth.localhost:8443/realms/vtelegramme`, `CHAT_KEYCLOAK_SERVER=http://chat-keycloak:8080` для локального релиза chat, `CHAT_KEYCLOAK_REALM=vtelegramme` и этим Secret. Адрес server задаётся без конечной косой черты. Для другого релиза замените DNS сервиса. Внутренний HTTP допускается на локальном стенде. Проверяйте `/api/users/me` с access token клиента `chat-web`.
3. При раздельных адресах UI и API разрешённые origins задаются через `CHAT_CLIENT_ORIGINS` списком через запятую. В Helm для входа через GW-01 разрешены `http://localhost:8081` и `https://chat.localhost:8443`. При прямом запуске Chat по умолчанию разрешены `http://localhost:4200`, `http://127.0.0.1:4200` и `http://localhost:8081`. Для SockJS разрешены запросы с credentials только с доверенных origins.

Для проверок без k3d из корня подготовьте JDK 21, Docker, Node.js, установленный Chrome, `npm ci --prefix deploy/auth-test`, `sh backend/chat/gradlew -p backend/chat bootJar`, `npm ci --prefix frontend/web` и `npm --prefix frontend/web run build`. [Проверка PKCE](../../deploy/auth-test/chat.mjs) запускается командой `node deploy/auth-test/chat.mjs`, [прежнего UI](../../deploy/auth-test/legacy.mjs) — `node deploy/auth-test/legacy.mjs`. Обе используют временные БД и loopback. Старый клиент проверяется в двух вкладках со сроком access token 18 секунд.
