# Сборка, проверки и релизы

## Сейчас

| Что собрать или проверить | Точка входа |
|---|---|
| Бэкенд | JDK 21, Gradle Wrapper 8.12.1, Spring Boot 3.4.4. Для [тестов записи](../../backend/chat/src/test/java/com/ssau/chat/ChatWriteTests.java) нужен Docker с доступом к PostgreSQL 17.9 через Testcontainers. Из `backend/chat/` выполнить `sh gradlew clean test bootJar`. Тесты сами запускают БД без локального `.env`. [Проверка старта](../../backend/chat/src/test/java/com/ssau/chat/MigrationTests.java) охватывает чистую установку, переход с заполненной V1 на V2, откат при ошибке миграции, повторный запуск и отказ на старой схеме. Результат — `build/libs/chat.jar`. Для запуска с настроенной БД выполнить `java -jar build/libs/chat.jar`. [Сборка](../../backend/chat/build.gradle.kts) · [Тест](../../backend/chat/src/test/java/com/ssau/chat/ChatApplicationTests.java) |
| Образ бэкенда | `docker build -t chat-service:local backend/chat` из корня собирает `bootJar` на JDK 21 и копирует его в образ с JRE 21. Тесты запускаются отдельной командой из строки выше. Интерфейс поставляется отдельным контейнером. [Dockerfile](../../backend/chat/Dockerfile) |
| Angular | Из `frontend/web/` выполнить `npm ci` и `npm run build`. `npm test` запускает Karma/Jasmine. Для HTTP-ошибок из `frontend/web/` выполнить `npm test -- --watch=false --browsers=ChromeHeadless --include='src/app/**/*.http-errors.spec.ts'`. Dockerfile собирает интерфейс через Node и отдаёт статику из nginx. [Скрипты](../../frontend/web/package.json) · [Конфигурация](../../frontend/web/angular.json) · [Dockerfile](../../frontend/web/Dockerfile) |
| API Gateway | JDK 21, Kotlin 2.3.21, Gradle Wrapper 8.14.9, Spring Boot 4.1.4 и Spring Cloud 2025.1.6. В `backend/gateway/` выполнить `sh gradlew clean build`, из корня — `docker build -t gateway:local backend/gateway`. [Сборка](../../backend/gateway/build.gradle.kts) · [Dockerfile](../../backend/gateway/Dockerfile) |
| Состав версии | Локальный k3d маркирует образы Chat, Gateway, Angular и Go Delivery полным SHA текущего коммита. Delivery собирается в test с AUTH=1. [Версии](../repositories.md) |

### Проверка времени и переход на V1

Из `frontend/web/` запустите [тесты истории](../../frontend/web/src/app/components/chat-dialog/chat-dialog.component.spec.ts) в двух зонах. Проверьте в выводе `History time zone`, что браузер действительно сменил зону.

```sh
for zone in UTC Europe/Moscow; do
  TZ="$zone" npm test -- --watch=false --browsers=ChromeHeadless --include=src/app/components/chat-dialog/chat-dialog.component.spec.ts || exit 1
done
```

Выпускайте сервер и Angular вместе. Старый клиент может отправить дату без зоны, и сервер вернёт 400. Для первого перехода нужны отдельный том, новый ключ JWT и повторный вход. При откате восстановите прежний комплект. [Инструкция для локального стенда](local.md#переход-со-старой-локальной-бд)

### Переход на V2 и откат

При первом обновлении [остановите запись и сохраните копию V1](local.md#первое-обновление-с-flyway-v1-до-v2). Старый Chat не заполняет обязательные поля при отправке, а его PUT и DELETE обходят журнал. Смешанный запуск этих двух версий опасен. [Тест скрипта обновления](../../deploy/test-local-up.sh) входит в `bash deploy/check-chart.sh` и заменяет команды кластера подставными ответами.

- При ошибке транзакции V2 PostgreSQL вернётся к V1. Проверьте историю Flyway и данные, устраните причину и повторите запуск. Схему без истории Flyway не помечайте как V1.
- Если V2 уже зафиксирована, до возобновления записи можно вернуть предыдущую сборку вместе с проверенной копией V1. Сохраните том V2 отдельно.
- После появления новых записей сохраняйте текущую БД. Выпустите исправление или верните образ, совместимый с установленной схемой и журналом. Откат Helm сам по себе схему не меняет. В [N4](coverage.md#нагрузка-обрывы-отказ-и-восстановление) проверьте чтение сообщения, записанного перед откатом, и появление новой пары журнала и outbox при следующей отправке.

### Переход на V3 и откат

1. Сначала раздайте обновлённый Angular и перезагрузите старые вкладки. Закройте входящий трафик. Остановите все реплики V2, включая завершающиеся поды, и фоновые процессы. Дождитесь отсутствия соединений с БД. [Проверка Helm](../../deploy/local-up.sh) при переходе с V1 или V2 требует нулевое число реплик и отсутствие подов. Для Chat используется Recreate. Подготовьте проверенную согласованную копию V2 и её совместимые приложение и ключи.
2. Окно возврата к V2 ограничено остановленным стендом. До старта V3 исключите любые прикладные действия, включая создание профиля на GET и фоновые обращения к Keycloak. Перед заменой БД выполните `psql -X -v ON_ERROR_STOP=1 -f deploy/check-v2-rollback.sql` из корня **на текущей базе** с установленными параметрами подключения. [Проверка](../../deploy/check-v2-rollback.sql) требует отключённых клиентов и ровно успешные V1 и V2. Любая ошибка останавливает восстановление. Сохраняйте блокировку запуска процессов до окончания операции. Восстанавливайте копию в отдельный том, сохраняя исходный.
3. Закройте окно отката перед запуском Chat с V3. При сбое миграции оставьте сервис остановленным, сверьте Flyway и устраните причину. Если DDL целиком откачена и подтверждена V2, повторите проверку из пункта 2. Исключите автоматический откат релиза. После фиксации V3 сохраняйте V3 даже до открытия трафика. Проверьте [данные и повторный вход](local.md#первое-обновление-с-v2-до-v3) до снятия блокировки.
4. После открытия допускается только совместимая сборка с проверкой состояния профиля и повторами удаления. При её отсутствии остановите обслуживание до исправления. Копия V2 может вернуть доступ удалённому пользователю и потерять задания `DELETE_PENDING`. Удаление в Keycloak необратимо при откате приложения.

[Изолированный прогон](../../deploy/auth-test/upgrade.mjs) использует два процесса прежнего Chat и временный PostgreSQL. Из корня подготовьте `build/auth02-v2`, распакуйте в него `git archive 4a1926d backend/chat`, выполните `sh build/auth02-v2/backend/chat/gradlew -p build/auth02-v2/backend/chat bootJar`, соберите текущий bootJar и выполните `node deploy/auth-test/upgrade.mjs`. Понадобятся JDK 21, Docker, Node.js 22.13+ и зависимости `deploy/auth-test`.

### Переход на V4 и откат

Перед V4 остановите Chat вместе с издателем и сохраните проверенную копию V3. Старые версии не поддерживают события `read` в outbox. После начала записи прочтений сохраняйте текущую БД и используйте сборку, совместимую с V4. Возврат копии V3 потеряет новые отметки и сообщения. Откат Helm не откатывает миграцию.

### Проверка контрактов

Из корня репозитория нужны Git, Make, curl, JDK 21, Docker, Node.js 22 и npm. При первом запуске потребуются Maven Central, npm и образы Testcontainers и PostgreSQL 17.9. Локальные `.env`, уже запущенная БД и свободный порт 8080 не требуются. [Тест экспорта](../../backend/chat/src/test/java/com/ssau/chat/OpenApiExportTest.java) запускает Spring без `dev`, обращается к Springdoc через MockMvc и использует отдельный контейнер БД.

| Когда | Команда из корня | Результат |
|---|---|---|
| Изменили контроллер или DTO | `make contracts-update` | Обновляет [снимок](../../backend/contracts/openapi.json) и целиком заменяет [сгенерированный клиент](../../frontend/web/src/app/api). Проверьте diff обоих каталогов. |
| Перед PR | `make contracts-check` | Повторяет экспорт и генерацию, сверяет файлы, валидирует схемы и примеры, собирает Angular со свежим клиентом во временной копии. Рабочие исходники не перезаписывает. |
| Отлаживаете примеры после установки зависимостей | `npm test --prefix backend/contracts` | Запускает [валидатор](../../backend/contracts/tools/validate.mjs) без Docker, повторного экспорта и сборки. |

Версия Generator указана в [openapitools.json](../../frontend/web/openapitools.json), SHA-256 JAR проверяет [скрипт генерации](../../backend/contracts/tools/generate.mjs). При обновлении версии сверяйте контрольную сумму нового артефакта. Временные файлы лежат в `backend/chat/build/contracts/` и `backend/contracts/build/`. На macOS скрипт распознаёт активный контекст Colima. При прямом запуске Gradle с Colima сначала выполните `export DOCKER_HOST="$(docker context inspect --format '{{.Endpoints.docker.Host}}')" TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Если Testcontainers не видит Docker, проверьте `docker context show`, `docker info` и значение `DOCKER_HOST`.

В [примерах](../../backend/contracts/examples) ключи HTTP-запросов соответствуют `operationId`. Поле `responses` содержит тело для каждого статуса, `null` в этой таблице означает отсутствие тела. Валидатор проверяет успешный JSON, [ошибки Chat](../repositories.md#контракт-http) и ответы без тела по операции и статусу. В `samples.json` тест экспорта сохраняет также фактические статусы, Content-Type и тела ошибок MockMvc. В примерах WSS ключ соответствует имени сообщения AsyncAPI. Добавляйте примеры вместе с операцией. Для проверки отказа в тестовой копии уберите `eventId` из `MessageChanged.required` в [AsyncAPI](../../backend/contracts/asyncapi.yaml) и выполните `make contracts-check`. Ожидается ошибка `messageChanged without eventId`.

### Проверки pull request

[Workflow](../../.github/workflows/ci.yml) запускается для PR в `main` на GitHub-hosted Ubuntu с правами `contents: read`. Кластер, секреты и публикация образов для проверок не нужны. В правилах защиты `main` после первого запуска выберите единственную обязательную проверку **CI required**. Она сверяет выбранные задачи с результатами. Ошибка выбора, отмена или пропуск нужной задачи блокируют успешный итог. Для PR только с документацией достаточно проверки выбора и итогового job.

[Выбор задач](../../ci/select_jobs.py) сравнивает базу события с проверяемым merge-коммитом. Для локального повтора с доступными ревизиями выполните `python3 ci/select_jobs.py "$BASE_SHA" "$MERGE_SHA"`. Тесты выбора, итогового статуса и очистки отчётов запускаются из корня через `python3 -B -m unittest discover -s ci`.

| Путь | Проверки и локальный повтор |
|---|---|
| `backend/chat/` | Сборка и тесты Java, образ из таблицы выше и `make contracts-check`. [ArchUnit](../../backend/chat/src/test/java/com/ssau/chat/ArchitectureTest.java) проверяет слои при каждом запуске JUnit. |
| `frontend/web/` | Node 22, Chrome, `npm ci`, `npm test -- --watch=false --browsers=ChromeHeadless` и `npm run build` из каталога приложения. Изменения `src/app/api/` или `openapitools.json` дополнительно включают проверку контрактов. |
| `backend/contracts/`, `Makefile`, `.github/workflows/`, `ci/` | Все присутствующие компоненты, контракты и Helm. |
| `deploy/` | `bash deploy/check-chart.sh` из корня проверяет Helm с local и test, с Keycloak и без него, маршруты, соответствие Service, пробы и настройки OIDC-клиента. Нужны Helm, jq и Ruby со стандартным YAML. |
| `backend/gateway/` | Сборка, тесты и образ Gateway по таблице выше. Для обновления зависимостей выполнить `sh gradlew clean build --write-locks`, проверить [gradle.lockfile](../../backend/gateway/gradle.lockfile) и повторить сборку без записи версий. |
| `backend/delivery/` | С Go 1.27.5 и тестовым Redis выполнить в каталоге модуля `TEST_REDIS_ADDR=127.0.0.1:6379 go test -race ./...`. Без переменной тест с Redis пропускается. CI запускает Redis и собирает образ командой `docker build -t delivery:local backend/delivery` из корня. |

Для изменения зависимостей Chat из `backend/chat/` выполните `sh gradlew clean test bootJar --write-locks`, проверьте diff [gradle.lockfile](../../backend/chat/gradle.lockfile) и добавьте его вместе с изменением сборки. Повторите команду без `--write-locks`. Зафиксированы compile/runtime classpath и обработчики аннотаций основных и тестовых исходников. При обычной сборке отсутствующая или неполная блокировка останавливает Gradle.

Для [сравнения схем](../../ci/compare.mjs) после `make contracts-check` установите oasdiff 1.44.0 и выполните `node ci/compare.mjs origin/main` из корня с актуальной ссылкой на main. Для точного повтора PR подставьте SHA базы события. В Linux x86-64 CI сверяет [контрольную сумму архива](../../ci/install-oasdiff.sh). Отчёт разделяет действующий HTTP, планируемый HTTP и WSS. Для AsyncAPI 3.1 любое изменение требует ручной проверки, включая список изменённых операций, сообщений и схем. Ошибка сравнения завершает задачу с ошибкой.

В GitHub Actions откройте Summary и артефакт `<job>-<merge SHA>`. В `result.json` указаны SHA базы, головы ветки и результата слияния, статусы этапов и, в зависимости от задачи, итоги Karma или список изменений контрактов. Для JUnit при наличии результатов прилагается `junit.xml`. [Обработчик](../../ci/report.py) исключает сырые логи, аргументы параметризованных тестов и тексты исключений. Для ArchUnit сохраняются имя правила и классы.

## План

### Совместимость API

Пока нет реальных пользователей, несовместимое изменение API можно согласовать в одном PR с обновлением клиента. [CI-01](../backlog/delivery/CI-01.md) показывает несовместимые изменения относительно `main` как предупреждение. Ошибки схем, примеров, генерации и сборки, устаревший снимок или клиент блокируют PR.

Начиная с первого выпуска в production проверяем на test обе комбинации версий. При обновлении сервера проверяем открытую вкладку с прежним клиентом. При откате проверяем новый клиент с предыдущим сервером. Если совместимость на время обновления и отката не подтверждена, выпуск приостанавливаем. [Сценарии обновления и отката](coverage.md#нагрузка-обрывы-отказ-и-восстановление)

## Путь релиза

**План.** GitHub Actions проверяет компоненты, один раз собирает OCI-образы и публикует в GHCR. Манифест релиза в `deploy/` монорепозитория фиксирует совместимые digest и версии контрактов OpenAPI и AsyncAPI. Набор, прошедший test, продвигается в prod после подтверждения. Откат приложения возвращает предыдущие digest. Изменения БД сначала расширяют схему, старые поля удаляют после окна отката. [Окружения](environments.md)

```mermaid
flowchart TB
    CI["GitHub Actions · workflow и runner"] -->|сборка и публикация| Registry["GHCR · образы по digest"]
    CI -->|выкатить кандидата| Test["k3s · test"]
    CI -->|тот же digest после приёмки| Prod["k3s · prod"]
    Test -->|узлы скачивают образ| Registry
    Prod -->|узлы скачивают образ| Registry
```

GitHub Actions и GHCR — внешние сервисы. Команды деплоя может исполнять self-hosted runner с доступом к API нужного кластера. Бэкапы PostgreSQL и WAL хранятся вне production-кластера. [Размещение](environments.md#отказоустойчивый-production)

## Целевое покрытие

В PR монорепозитория по затронутым путям проверяются Java, Kotlin, Go или Angular, нужные интеграции Testcontainers и изменившиеся HTTP/WSS-контракты. На кандидате выполняются Playwright, нагрузка, обрывы, потеря реплики, откат и восстановление из внешней копии. Для каждого уровня определены стенд, ожидаемый результат и артефакт ревью. [Матрица F1–F7 и N1–N5](coverage.md) · [Функциональные проверки](../backlog/quality/QA-01.md) · [Приёмка надёжности](../backlog/quality/QA-02.md)
