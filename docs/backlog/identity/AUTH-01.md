# AUTH-01 · Развернуть Keycloak и настроить вход через Ingress

**Оценка исполнения** — 5 ч. Окно исполнения и ревью — в [календаре Q4](../../roadmap/2026-Q4.md). Ревью и решение о приёмке — владелец проекта.

## Зачем

Нужен единый issuer для браузера, Chat и Delivery.

## Что делаем

В Helm добавить Keycloak, отдельную БД и декларативный realm для проекта. У Angular публичный OIDC-клиент с Authorization Code и PKCE S256.

**Точки входа.** [Helm](../../../deploy/chart) · [локальный запуск](../../../deploy/local-up.sh) · [окружения](../../operations/environments.md) · [текущий AuthService](../../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java) · [вход Angular](../../../frontend/web/src/app/services/auth.service.ts) · [целевая идентификация](../../architecture/identity-access.md)

## Границы

Пустая БД, без переноса пользователей. 2FA и федерация не нужны для первого релиза.

## Зависимости

[BUILD-02 · Перейти на монорепозиторий](../build/BUILD-02.md) · [OPS-01 · Поднимать локальный кластер k3d из сборочного репозитория](../operations/OPS-01.md)

## Работы и артефакты

### Основание

- На `b8de3f1` обе зависимости [приняты в Q4](../../roadmap/2026-Q4.md). [Чарт](../../../deploy/chart/templates) поднимает Chat, nginx и один PostgreSQL. [Ingress](../../../deploy/chart/templates/ingress.yaml) без host направляет запросы в Chat и UI. [k3d](../../../deploy/k3d.yaml) публикует только `127.0.0.1:8081 → 80` для приложений. [local-up.sh](../../../deploy/local-up.sh) повторно использует кластер и требует чистое дерево. Изменение YAML k3d само по себе порт существующему кластеру не добавит.
- 14.12.2026 кластер `vtelegramme` остановлен, у балансировщика подтверждён проброс 8081. Docker ARM64 располагает 1,91 ГиБ. Исходный `helm lint` прошёл с defaults, local и test, `helm template` показал одну и две реплики Chat соответственно. [Keycloak рекомендует](https://www.keycloak.org/server/containers) задать лимит памяти. Оценка 5 ч под риском. Сначала проверить совместный старт сервисов и расход памяти на одной реплике Chat, затем уточнить оценку.
- [LoginComponent](../../../frontend/web/src/app/components/login/login.component.ts) вызывает вход и регистрацию Chat. [AuthService](../../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java) и [UserService](../../../backend/chat/src/main/java/com/ssau/chat/service/UserService.java) выдают собственные JWT. [HttpProblemTests](../../../backend/chat/src/test/java/com/ssau/chat/HttpProblemTests.java) проверяет этот вход и refresh. Angular читает `id` из JWT и [использует hash-маршруты](../../../frontend/web/src/app/app.config.ts). Сохраняем этот сценарий и Compose. Здесь регистрируем клиент и проверяем его отдельно. Проверки JWT в сервисах относятся к [AUTH-02](AUTH-02.md) и [DEL-01](../realtime/DEL-01.md), переключение UI и отзыв WSS — к [AUTH-03](AUTH-03.md).
- [Keycloak](https://www.keycloak.org/server/importExport) при старте пропускает существующий realm. [Временный администратор](https://www.keycloak.org/server/bootstrap-admin-recovery) создаётся только при первом создании master. Повторный запуск не применит изменения JSON и не сменит пароль. [PostgreSQL 17 поддерживается](https://www.keycloak.org/server/db). В OCI-индексе `quay.io/keycloak/keycloak:26.8.2` проверены arm64 и amd64.

### Техплан v1

1. **Установка и данные (№ 1, 2).** Добавить в [Makefile](../../../Makefile) и [deploy](../../../deploy) режим `make local-up AUTH=1` с дополнительным `values-auth.yaml` поверх local или test. В чарте за флагом создать отдельные StatefulSet PostgreSQL 17.9, Service, PVC и БД `keycloak`. Для подключения Keycloak использовать отдельную роль без прав суперпользователя. Для БД, временного администратора master и TLS создать три отдельных Secret вне Helm. Генерировать пароли и ключи при первой установке, в values передавать только имена Secret. Исключить их содержимое из Git и логов. При утрате пароля БД с существующим PVC остановить запуск с инструкцией восстановления. Проверить рендер с флагом и без него, изоляцию Secret, подключение к БД и сохранность обоих PVC при обновлении.
2. **Keycloak и TLS (№ 1, 2).** В `deploy/chart/templates` добавить Deployment с одной репликой Keycloak 26.8.2, закрепить образ по digest индекса `sha256:8671e6d0c04be1cbad611282a4f01180c548af08a2b028686b00245e90c24406`, задать лимит памяти и ожидание БД. Запускать `start --import-realm`. Для startup/readiness использовать `/health/ready` на внутреннем 9000 с включённым health. Через Service на 8080 и отдельный TLS Ingress Traefik публиковать только прикладной порт на host `auth.localhost`. Включить HTTP за прокси, `KC_PROXY_HEADERS=xforwarded`, зафиксировать `KC_HOSTNAME=https://auth.localhost:8443`. Проверить совместный старт с Chat, отсутствие OOM и циклических перезапусков, перезапись заголовков прокси, приоритет host, доступ к консолям и отсутствие внешнего доступа к management. [Прокси](https://www.keycloak.org/server/reverseproxy) · [Hostname](https://www.keycloak.org/server/hostname)
   - Для local добавить `make local-auth` с `kubectl port-forward` в контексте k3d на `127.0.0.1:8443 → kube-system/svc/traefik:443`. Выдать локальный сертификат с SAN `auth.localhost`, доверять CA в тестовом профиле браузера и через `--cacert` в curl. Проверить разрешение имени на loopback и TLS без отключения проверки сертификата. Сохранить UI и API на 8081.
3. **Realm и контракт (№ 1, 2).** Поставлять через ConfigMap файл `/opt/keycloak/data/import/vtelegramme-realm.json` без пользователей и секретов. Включить регистрацию, редактирование логина и почты, смену пароля и Account Console со списком сессий. Сохранить штатные права account. Задать прикладные realm-роли `chat-user` по умолчанию и `chat-admin` по явному назначению, отдельно от управления Keycloak. Проверить права нового пользователя и токен после назначения и снятия роли.
   - Зарегистрировать публичный `chat-web` с Authorization Code и обязательным PKCE S256. Отключить implicit, direct grants, service accounts и offline-доступ для SPA. Для local разрешить только `http://localhost:8081/` для возврата и выхода, origin `http://localhost:8081`. Без фрагмента и масок. Двумя [мапперами audience](https://www.keycloak.org/docs/latest/server_admin/index.html#_audience_hardcoded) включить `chat-api` и `delivery-api` в access token. Проверить наличие `iss`, `sub`, `sid`, `exp`, обеих аудиторий и прикладных ролей в `realm_access.roles`. Проверить отказ без PKCE, с plain, неверным verifier и посторонним redirect URI.
4. **Проверка issuer (№ 1).** В `deploy/` добавить проверку discovery с хоста и из временного pod. Снаружи обращаться к `https://auth.localhost:8443/realms/vtelegramme`, внутри local — к `http://chat-keycloak:8080/realms/vtelegramme` через Service с `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`. Читать `/.well-known/openid-configuration` относительно каждого URL realm. В обоих ответах требовать точное совпадение `issuer` с публичным URL. Снаружи проверить HTTPS и порт 8443 у адресов авторизации, обмена кода и ключей. Из каждой точки загрузить ключи именно по возвращённому `jwks_uri`, сверить открытые ключи и проверить подпись выданного access token. Внутренний HTTP допустим только в изолированном local. Для удалённых сред адреса и доверие к TLS задаёт [OPS-02](../operations/OPS-02.md).
5. **Вход и отзыв (№ 1, 2).** В `deploy/` подготовить локальный браузерный тест для `chat-web`. Подменять корневую страницу только внутри теста Playwright, выполнять реальный обмен кода из origin SPA с проверкой state и PKCE. Использовать `response_mode=fragment`, чтобы код не попал в журнал nginx. Секреты и токены держать в памяти. В первом браузере зарегистрировать пользователя, изменить профиль и пароль. Во втором войти с новым паролем. Проверить одинаковые `iss/sub`, разные `sid`, успешный refresh в обоих и наличие двух сессий в Account Console. Через Admin Console завершить только первую. Повторить refresh с **последним** токеном каждой сессии. Для первой ожидать `invalid_grant`, для второй — новые токены и сохранение сессии. Отклонение уже выданного access token до истечения срока здесь не требуется.
6. **Повторный запуск и передача (№ 1, 2).** Прогнать `helm lint` и `helm template` с обоими наборами values с AUTH и без. Из чистого коммита проверить первую установку, повторный запуск с AUTH, пересоздание pod Keycloak и вход прежнего пользователя без дубликатов. Выполнить [make local-smoke](../../../deploy/local-smoke.sh). В карточку внести команды, версии, результат сравнения issuer, ключей и отзыва без кодов, токенов и паролей. Обновить [локальный запуск](../../operations/local.md), [окружения](../../operations/environments.md) и [вход](../../architecture/identity-access.md). Описать создание постоянного администратора и удаление временного, изменение существующего realm отдельной миграцией и откат запуском без AUTH с сохранением PVC и Secret. Проверить `python3 docs/tools/check_docs.py`.

### Согласование v1

15.12.2026 владелец выбрал исходный техплан v1 с отдельным экземпляром PostgreSQL для Keycloak и проверкой сессий через штатные консоли. Сохраняем три решения ниже.

- **Стенд.** Рекомендую включать Keycloak явно через `AUTH=1` и держать проброс TLS во втором терминале. Это сохраняет существующий кластер и лёгкий запуск Chat. Постоянный порт и запуск по умолчанию удобнее при ежедневной работе, но требуют обновления балансировщика и достаточной памяти. Вернуться к этому при переключении Angular.
- **База.** Рекомендую отдельный PostgreSQL с собственным PVC. Это позволяет поднять Keycloak на уже заполненном стенде без изменения инициализации Chat. Вторая БД в общем экземпляре экономит память, но требует управлять созданием ролей и правами на существующем томе. Если подтвердится нехватка памяти, пересмотреть выбор до изменения схемы установки.
- **Доступ сервисов.** Рекомендую один токен SPA с двумя явными аудиториями. Каждый сервис проверяет свою. Такой токен даёт доступ к обоим API в рамках прав пользователя. Раздельные токены уменьшают последствия утечки, но требуют отдельного получения и обновления для WebSocket. Пересмотреть при разделении клиентов или границ доверия.

### Независимое ревью v1

15.12.2026. Четыре замечания проверены. Уточнения для выполнения v1 сохраняют границы, контракт и критерии приёмки.

1. **Исходный стенд (шаги 1, 6).** Локальный k3d остановлен до коммита Flyway `67a229d`. Состояние схемы на его PVC неизвестно. [DB-01](../data/DB-01.md) сохранил старые тома, а [MigrationTests](../../../backend/chat/src/test/java/com/ssau/chat/MigrationTests.java) подтверждает отказ на непустой схеме без истории. Для первой установки использовать [чистый стенд](../../operations/local.md#весь-проект--локальный-k3d) с собственными PVC и Secret, исключить конфликт на 8081. До обновления существующего релиза проверить схему. Прежний том не очищать.
2. **Готовность (шаг 2).** [Проверка пула БД](https://github.com/keycloak/keycloak/blob/26.8.2/docs/guides/observability/health.adoc) требует метрик. Включить `KC_METRICS_ENABLED=true` вместе с health, проверить наличие проверки БД в `/health/ready` и восстановление после перезапуска пода БД Keycloak. Порт 9000 остаётся внутренним.
3. **Адреса для сервисов (шаг 4).** Внутри pod нельзя полагаться на доступ к `auth.localhost`. В документации для AUTH-02 и DEL-01 явно разделить публичный issuer и внутренний адрес ключей. До загрузки сверить внутренний `jwks_uri` с `http://chat-keycloak:8080/realms/vtelegramme/protocol/openid-connect/certs`.
4. **Выбор сессии (шаг 5).** В [Admin Console](https://github.com/keycloak/keycloak/blob/26.8.2/js/apps/admin-ui/src/sessions/SessionsTable.tsx) порядок строк и общий IP не идентифицируют браузер. Открыть Account Console только в первом контексте. Выбрать сессию с клиентами `account-console` и `chat-web`, до отправки запроса завершения сверить ID с `sid` первого токена.

### Реализация и проверки

15.12.2026 · ветка `codex/auth-01`. План и ревью — `f8971ae`. Диапазон реализации для VS Code — `f8971ae..c9f49e0`.

- [x] `fa15842` — [Deployment и TLS Ingress](../../../deploy/chart/templates/keycloak.yaml), [PostgreSQL](../../../deploy/chart/templates/keycloak-db.yaml), [realm](../../../deploy/chart/vtelegramme-realm.json), [генерация Secret](../../../deploy/auth-secrets.sh) и режим `AUTH=1`.
- [x] `da65aa4` — [зависимости Playwright](../../../deploy/auth-test/package-lock.json). `f6b3b15` — [проверка чарта](../../../deploy/check-chart.sh) в CI, [проверка discovery](../../../deploy/auth-smoke.sh), [браузерный сценарий](../../../deploy/auth-test/sessions.mjs) и [перезапуск](../../../deploy/auth-test/restart.sh).
- [x] `c9f49e0` — [команды стенда и откат](../../operations/local.md#keycloak-в-k3d), [границы local](../../operations/environments.md) и [контракт для Chat и Delivery](../../architecture/identity-access.md#контракт-локального-keycloak).

**Условия прогона.** Чистый k3d 5.8.3, k3s v1.32.3-k3s1, Helm 3.17.3, kubectl 1.32.3, Keycloak 26.8.2, PostgreSQL 17.9. Отдельный профиль Colima `auth01` на ARM64 с 3 CPU и 5 ГиБ. Исходники Chat и Angular собирались в локальном Docker с кэшем CI и переносились в профиль через `docker save` и `docker load` временным адаптером. До установки в k3d импортированы закреплённые образы PostgreSQL и Keycloak. Прежний кластер не запускался. На 1,91 ГиБ совместный запуск не проверялся.

| Проверка | Результат |
|---|---|
| `bash deploy/check-chart.sh`, `python3 -B -m unittest discover -s ci`, `python3 docs/tools/check_docs.py` | Lint с defaults, lint и template с local/test в обоих режимах, проверка ограничений SPA, 5 тестов CI, 64 страницы и 41 тикет. Все прошли локально. |
| `make local-up AUTH=1`, `make local-auth` | Ревизия Helm 1, пять готовых подов. В `pg_roles` у keycloak отключены superuser, createdb и createrole. Внутренний health показывает проверку пула БД. На внешних `/health/ready` и `/metrics` получен 404. При подстановке отсутствующего Secret с существующим PVC скрипт остановился до создания паролей. |
| `make local-smoke`, затем `make local-up AUTH=1 VALUES=deploy/values-test.yaml` | Ревизия 2 сохранила сообщение Chat после замены пода его БД. На ревизии 3 готовы 2/2 реплики Chat и 1/1 Keycloak. |
| `make local-up`, затем `make local-up AUTH=1` | На ревизии 4 Keycloak отключён. На ревизии 5 прежний realm найден, импорт пропущен. UID трёх Secret и обоих PVC сохранились. PVC Chat — `0672312b-5290-47a4-b4c9-0af083f284cb`, Keycloak — `ce8454b8-be89-4a4b-a21c-c107a1f92df9`. |
| `npm ci --prefix deploy/auth-test --ignore-scripts`, `bash deploy/auth-smoke.sh --restart` | На ревизии 5 повторно прошли оба критерия. После пересоздания подов PostgreSQL Keycloak и Keycloak вернулась готовность пула, вход с новым логином и паролем сохранил прежний `sub`, подпись подтверждена прежним ключом. Все 10 тестовых логинов уникальны. В конце пять подов Ready, рестартов контейнеров и событий OOM нет. |

## Приёмка

15.12.2026 владелец принял AUTH-01 по обоим критериям на локальном стенде. Результаты проверок зафиксированы в `ac0de4d`.

| № | Критерий приёмки | Как проверить | Подтверждение |
|---|---|---|---|
| 1 | Снаружи и из кластера issuer совпадает, JWKS доступен потребителям. | Проверить discovery, получение и обновление токена тестовым клиентом на local. | 15.12.2026, `make local-auth-smoke`. Оба issuer равны `https://auth.localhost:8443/realms/vtelegramme`. Внешние и внутренние JWKS совпали, подпись RS256 и обе аудитории проверены. Изменённые forwarded-заголовки не изменили discovery. Обмен и refresh успешны. Запросы без PKCE, с plain, чужим redirect и неверным verifier отклонены. |
| 2 | Пользователь входит и видит сессии, администратор может завершить одну из них. | Войти в двух браузерах, завершить одну сессию и убедиться, что её refresh отклоняется. | 15.12.2026, Playwright 1.66.0 и Firefox 162. Два профиля с одним `sub` и разными `sid`. Проверены смена логина, почты и пароля, выдача и снятие chat-admin. Account Console показала две сессии. Admin Console завершила выбранную по `sid` с HTTP 204. Последний refresh первой вернул 400 `invalid_grant`, второй — 200 с прежним `sid`. |
