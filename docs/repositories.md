# Где находится код

Основной репозиторий проекта — [yxngxr1/chat](https://github.com/yxngxr1/chat).

| Каталог | Ответственность и точки входа |
|---|---|
| `backend/chat/` | Spring. [Запуск](../backend/chat/src/main/java/com/ssau/chat/ChatApplication.java) · [Gradle](../backend/chat/build.gradle.kts) · [Конфигурация](../backend/chat/src/main/resources/application.yaml) |
| `backend/contracts/` | Общие контракты API. [Снимок OpenAPI](../backend/contracts/openapi.json) |
| `frontend/web/` | Angular. [Маршруты](../frontend/web/src/app/app.routes.ts) · [HTTP-перехватчики](../frontend/web/src/app/app.config.ts) · [Адрес API](../frontend/web/public/runtime-config.js) |
| Корень и `deploy/` | [Compose](../docker-compose.yaml) · [Makefile](../Makefile) · [Helm](../deploy/chart) · [k3d](../deploy/k3d.yaml) |

**Целевой стек.** Chat Service работает на JVM, API Gateway планируется на Spring Cloud Gateway, язык реализации Delivery Service — Go. На схемах имена компонентов обозначают их роль. [Целевая архитектура](architecture.md#целевая-схема)

## История переноса

BUILD-02 объединил истории Chat, [chat-web](https://github.com/yxngxr1/chat-web) и [vtelegramme](https://github.com/yxngxr1/vtelegramme). Ревизии исходных вершин и проверки находятся в карточке. [BUILD-02](backlog/build/BUILD-02.md) · [Локальный запуск](operations/local.md)

## Как найти реализацию

| Сценарий | Браузер | Сервер |
|---|---|---|
| Вход, регистрация, профиль | [Login](../frontend/web/src/app/components/login/login.component.ts), [профиль](../frontend/web/src/app/components/user-details-dialog/user-details-dialog.component.ts), [AuthService](../frontend/web/src/app/services/auth.service.ts) | [AuthController](../backend/chat/src/main/java/com/ssau/chat/controller/AuthController.java), [UserController](../backend/chat/src/main/java/com/ssau/chat/controller/UserController.java) |
| Список чатов, создание, участники | [Список](../frontend/web/src/app/components/chat-list/chat-list.component.ts), [создание](../frontend/web/src/app/components/create-chat-dialog/create-chat-dialog.component.ts), [добавление участников](../frontend/web/src/app/components/add-users-dialog/add-users-dialog.component.ts) | [ChatController](../backend/chat/src/main/java/com/ssau/chat/controller/ChatController.java), [ChatService](../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) |
| Отправка, история, изменение сообщения | [Диалог](../frontend/web/src/app/components/chat-dialog/chat-dialog.component.ts), [клиент STOMP](../frontend/web/src/app/services/WebSocket.service.ts) | [REST](../backend/chat/src/main/java/com/ssau/chat/controller/MessageController.java), [STOMP](../backend/chat/src/main/java/com/ssau/chat/controller/WsController.java) |
| DTO и ошибки | [Сгенерированные модели](../frontend/web/src/app/api/model), [обработка ошибок Angular](../frontend/web/src/app/services/global-error-handler.service.ts) | [DTO](../backend/chat/src/main/java/com/ssau/chat/dto), [мапперы](../backend/chat/src/main/java/com/ssau/chat/mapper), [REST и WS ошибки](../backend/chat/src/main/java/com/ssau/chat/exceptions) |
| Данные для разработки | Административные методы в HTTP-клиенте | [MockController](../backend/chat/src/main/java/com/ssau/chat/controller/MockController.java), [генератор данных](../backend/chat/src/main/java/com/ssau/chat/service/test/TestDataGeneratorService.java) |

## Контракт HTTP

**Сейчас.** Springdoc формирует `/v3/api-docs` из контроллеров и DTO. Снимок `backend/contracts/openapi.json` обновляется вручную. Он содержит 27 операций, включая две для создания демонстрационных данных в профиле `dev`. В обычном профиле сервер публикует 25 операций.

Angular использует клиент из `frontend/web/src/app/api/`. Для повторной генерации нужен общий снимок. [Команда](../frontend/web/README.md) · [Версия генератора](../frontend/web/openapitools.json) · [Подключение клиента](../frontend/web/src/app/services/api.service.ts)

**План.** В [API-01](backlog/contracts/API-01.md) предусмотрены экспорт OpenAPI из Springdoc и описание событий WebSocket в `backend/contracts/asyncapi.yaml`. В [CI-01](backlog/delivery/CI-01.md) проверяем актуальность и совместимость контрактов.
