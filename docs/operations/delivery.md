# Сборка, проверки и релизы

## Сейчас

| Что собрать или проверить | Точка входа |
|---|---|
| Бэкенд | JDK 21, Gradle Wrapper 8.12.1, Spring Boot 3.4.4. С отдельной тестовой PostgreSQL и параметрами из [.env.example](../../.env.example) выполнить `sh gradlew clean test bootJar`. Результат — `build/libs/chat.jar`. Для запуска с настроенной БД выполнить `java -jar build/libs/chat.jar`. [Сборка](../../build.gradle.kts) · [Тест](../../src/test/java/com/ssau/chat/ChatApplicationTests.java) |
| Образ бэкенда | `docker build -t chat-service:local .` собирает `bootJar` на JDK 21 и копирует его в образ с JRE 21. Тесты запускаются отдельной командой из строки выше. Интерфейс поставляется отдельным контейнером. [Dockerfile](../../Dockerfile) |
| Angular | `npm ci` и `npm run build`. `npm test` запускает Karma/Jasmine. В исходниках 13 файлов `*.spec.ts`, большинство проверяют создание компонента. Dockerfile собирает интерфейс через Node и отдаёт статику из nginx. [Скрипты](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/package.json) · [Конфигурация](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/angular.json) · [Dockerfile](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/Dockerfile) |
| Состав версии | Пара git-ссылок на компоненты в сборочном репозитории. В просмотренных ревизиях трёх проектов нет workflow для сборки и выката. [Версии](../repositories.md) |

## План

После [BUILD-02](../backlog/build/BUILD-02.md) один PR в `chat` может менять сервис, клиент и конфигурацию стенда. Каждый компонент собирается в свой образ.

Kotlin вводить постепенно. Для Spring Cloud Gateway достаточно отдельного приложения со starter и конфигурацией маршрутов.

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

В PR монорепозитория по затронутым путям проверяются Java, Go или Angular, нужные интеграции Testcontainers и изменившиеся HTTP/WSS-контракты. На кандидате выполняются Playwright, нагрузка, обрывы, потеря реплики, откат и восстановление из внешней копии. Для каждого уровня определены стенд, ожидаемый результат и артефакт ревью. [Матрица F1–F7 и N1–N5](coverage.md) · [Функциональные проверки](../backlog/quality/QA-01.md) · [Приёмка надёжности](../backlog/quality/QA-02.md)
