# Сборка, проверки и релизы

## Сейчас

| Что собрать или проверить | Точка входа |
|---|---|
| Spring | JDK 21. Maven Wrapper 3.9.9 использует Spring Boot 3.4.4. `sh mvnw test` запускает JUnit, `sh mvnw package` собирает JAR. Единственный тест загружает контекст Spring и нуждается в настроенной БД и JWT-параметрах. [POM](../../pom.xml) · [Тест](../../src/test/java/com/ssau/chat/ChatApplicationTests.java) |
| Альтернативная JVM-сборка | Gradle Wrapper 8.12.1, Spring Boot 3.4.3. `sh gradlew build`. Dockerfile собирает через Maven с `-DskipTests` и запускает JRE 21. [Gradle](../../build.gradle) · [Dockerfile](../../Dockerfile) |
| Angular | `npm ci` и `npm run build`. `npm test` запускает Karma/Jasmine. В исходниках 13 файлов `*.spec.ts`, большинство проверяют создание компонента. Dockerfile собирает интерфейс через Node и отдаёт статику из nginx. [Скрипты](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/package.json) · [Конфигурация](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/angular.json) · [Dockerfile](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/Dockerfile) |
| Состав версии | Пара git-ссылок на компоненты в сборочном репозитории. В просмотренных ревизиях трёх проектов нет workflow для сборки и выката. [Версии](../repositories.md) |

### Сборка с интерфейсом в одном JAR

В `maven-build-instruction` есть родительский POM и отдельные POM для фронта и бэка. Для этого варианта создают отдельный каталог сборки с клонами `chat-web/` и `chat/`. Три соответствующих POM устанавливают в корень и каталоги модулей этой копии. Родительский Maven-проект собирает Angular, а backend-модуль копирует `dist/chat-web/browser` в `classes/static`. Из корня такой сборки выполняют `mvn clean install`, затем `java -jar chat/target/chat-backend-0.0.1-SNAPSHOT.jar` с настроенными БД и окружением. [Родительский POM](../../maven-build-instruction/pom.xml) · [Фронтенд](../../maven-build-instruction/front/pom.xml) · [Бэкенд](../../maven-build-instruction/back/pom.xml)

## План

Свести JVM-сборку к Gradle Wrapper и Kotlin DSL с JDK 21. Сначала добиться паритета JAR, проверок и Docker-сборки, затем убрать Maven. Kotlin вводить постепенно. Для Spring Cloud Gateway достаточно отдельного приложения со starter и конфигурацией маршрутов.

## Путь релиза

**План.** GitHub Actions проверяет компоненты, один раз собирает OCI-образы и публикует в GHCR. Сборочный репозиторий фиксирует совместимые digest и версии контрактов OpenAPI и AsyncAPI. Набор, прошедший test, продвигается в prod после подтверждения. Откат приложения возвращает предыдущие digest. Изменения БД сначала расширяют схему, старые поля удаляют после окна отката. [Окружения](environments.md)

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

В каждом компонентном PR проверяются Java, Go или Angular, нужные интеграции Testcontainers и изменившиеся HTTP/WSS-контракты. На кандидате выполняются Playwright, нагрузка, обрывы, потеря реплики, откат и восстановление из внешней копии. Для каждого уровня определены стенд, ожидаемый результат и артефакт ревью. [Матрица F1–F7 и N1–N5](coverage.md) · [Функциональные проверки](../backlog/quality/QA-01.md) · [Приёмка надёжности](../backlog/quality/QA-02.md)
