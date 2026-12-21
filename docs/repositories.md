# Где находится код

Основной репозиторий проекта — [yxngxr1/chat](https://github.com/yxngxr1/chat).

| Каталог | Ответственность и точки входа |
|---|---|
| `backend/chat/` | Spring. [Запуск](../backend/chat/src/main/java/com/ssau/chat/ChatApplication.java) · [Gradle](../backend/chat/build.gradle.kts) · [Конфигурация](../backend/chat/src/main/resources/application.yaml) |
| `backend/gateway/` | Kotlin и Spring Cloud Gateway Server WebFlux. [Маршруты](../backend/gateway/src/main/kotlin/com/ssau/gateway/GatewayApplication.kt) · [Конфигурация](../backend/gateway/src/main/resources/application.yaml) · [Тесты](../backend/gateway/src/test/kotlin/com/ssau/gateway/GatewayTests.kt) · [Gradle](../backend/gateway/build.gradle.kts) |
| `backend/delivery/` | Go. [Запуск](../backend/delivery/main.go) · [WebSocket и Redis](../backend/delivery/events.go) · [JWT и адресация](../backend/delivery/auth.go) · [Тесты](../backend/delivery/events_test.go) |
| `backend/contracts/` | [Снимок OpenAPI](../backend/contracts/openapi.json) · [Проект HTTP](../backend/contracts/planned/openapi.yaml) · [Протокол WebSocket](../backend/contracts/asyncapi.yaml) · [Примеры](../backend/contracts/examples) |
| `frontend/web/` | Angular. [Маршруты](../frontend/web/src/app/app.routes.ts) · [HTTP-перехватчики](../frontend/web/src/app/app.config.ts) · [Адрес API](../frontend/web/public/runtime-config.js) |
| Корень и `deploy/` | [Compose](../docker-compose.yaml) · [Makefile](../Makefile) · [Helm](../deploy/chart) · [k3d](../deploy/k3d.yaml) |

В [k3d](operations/local.md#gateway-в-k3d) Ingress направляет API в Gateway, а текущий SockJS — прямо в Chat. В test с Keycloak `/ws/events` ведёт через Gateway к [Go Delivery](../deploy/chart/templates/delivery.yaml).

## История переноса

BUILD-02 объединил истории Chat, [chat-web](https://github.com/yxngxr1/chat-web) и [vtelegramme](https://github.com/yxngxr1/vtelegramme). Ревизии исходных вершин и проверки находятся в карточке. [BUILD-02](backlog/build/BUILD-02.md) · [Локальный запуск](operations/local.md)

## Как найти реализацию

| Сценарий | Браузер | Сервер |
|---|---|---|
| Вход, регистрация, профиль | [Login](../frontend/web/src/app/components/login/login.component.ts), [профиль](../frontend/web/src/app/components/user-details-dialog/user-details-dialog.component.ts), [AuthService](../frontend/web/src/app/services/auth.service.ts) | [AuthController](../backend/chat/src/main/java/com/ssau/chat/controller/AuthController.java), [LegacyUserController](../backend/chat/src/main/java/com/ssau/chat/controller/LegacyUserController.java), [UserController](../backend/chat/src/main/java/com/ssau/chat/controller/UserController.java) |
| Список чатов, создание, участники | [Список](../frontend/web/src/app/components/chat-list/chat-list.component.ts), [создание](../frontend/web/src/app/components/create-chat-dialog/create-chat-dialog.component.ts), [добавление участников](../frontend/web/src/app/components/add-users-dialog/add-users-dialog.component.ts) | [ChatController](../backend/chat/src/main/java/com/ssau/chat/controller/ChatController.java), [ChatService](../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) |
| Отправка, история, изменение сообщения | [Диалог](../frontend/web/src/app/components/chat-dialog/chat-dialog.component.ts), [клиент WSS и STOMP](../frontend/web/src/app/services/WebSocket.service.ts) | [REST](../backend/chat/src/main/java/com/ssau/chat/controller/MessageController.java), [Delivery](../backend/delivery/events.go), [STOMP](../backend/chat/src/main/java/com/ssau/chat/controller/WsController.java) |
| DTO и ошибки | [Сгенерированные модели](../frontend/web/src/app/api/model), [обработка ошибок Angular](../frontend/web/src/app/services/global-error-handler.service.ts) | [DTO](../backend/chat/src/main/java/com/ssau/chat/dto), [мапперы](../backend/chat/src/main/java/com/ssau/chat/mapper), [REST и WS ошибки](../backend/chat/src/main/java/com/ssau/chat/exceptions) |
| Данные для разработки | Методы генератора доступны в Swagger UI с профилями `dev,legacy-auth` | [MockController](../backend/chat/src/main/java/com/ssau/chat/controller/MockController.java), [генератор данных](../backend/chat/src/main/java/com/ssau/chat/service/test/TestDataGeneratorService.java) |

## Контракт HTTP

**Сейчас.** Springdoc формирует `/v3/api-docs` из контроллеров и DTO. В снимок и Angular-клиент попадают 27 операций профиля `legacy-auth`. В режиме Keycloak остаётся 23 операции. Вход и refresh на `/api/auth/*`, регистрация и PUT `/api/users` доступны только для прежнего клиента. Два метода генерации требуют `dev,legacy-auth`. Команда `make contracts-update` из корня обновляет оба артефакта. [Экспорт из Spring](../backend/chat/src/test/java/com/ssau/chat/OpenApiExportTest.java) · [Генерация и проверка](operations/delivery.md#проверка-контрактов)

Ошибки Chat на 400, 401, 403, 404 и 500 используют [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) и `application/problem+json`. Поле `type` имеет вид `/problems/<code>`, `status` совпадает с HTTP, `title` содержит безопасный заголовок. Клиент проверяет тип и статус, затем выбирает действие по `code`. [Каталог Chat](../backend/chat/src/main/java/com/ssau/chat/exceptions/HttpProblem.java) · [Схемы Springdoc](../backend/chat/src/main/java/com/ssau/chat/exceptions/ProblemOpenApi.java) · [Разбор в Angular](../frontend/web/src/app/services/http-errors.ts)

| HTTP | Код | Значение |
|---|---|---|
| 400 | `invalid_request` | Ошибка запроса или проверки данных |
| 401 | `authentication_required` | Требуется действительный токен, заголовок `WWW-Authenticate: Bearer` |
| 403 | `invalid_credentials` или `access_denied` | Неверное имя или пароль при входе либо недостаточно прав |
| 404 | `not_found` | Нет ресурса или маршрута |
| 500 | `internal_error` | Ошибка сервера без технических подробностей |

Успешные удаления чата, сообщения, пользователя и собственного аккаунта возвращают 200 без тела. Отметка прочтения возвращает 204 без тела. Проектное подтверждение доставки также предусматривает 204. В проекте 409 `client_message_id_conflict` относится к отправке, 410 `resync_required` — к догрузке. Эти операции проверяются на примерах.

Angular использует клиент из `frontend/web/src/app/api/`. Для повторной генерации нужен общий снимок. [Команда](../frontend/web/README.md) · [Версия генератора](../frontend/web/openapitools.json) · [Подключение клиента](../frontend/web/src/app/services/api.service.ts)

**План.** [HTTP-команды и догрузка](../backend/contracts/planned/openapi.yaml) и [кадры WSS](../backend/contracts/asyncapi.yaml) описывают будущие операции. Они проверяются на примерах отдельно от генерации действующего клиента. [Проверки PR](operations/delivery.md#проверки-pull-request) сравнивают обе схемы и действующий HTTP с базой `main`.
