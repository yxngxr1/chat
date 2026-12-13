# FIX-01 · Создавать чат целиком и проверять текст при каждой записи

**Оценка исполнения** — 3 ч. [Календарь Q4](../../roadmap/2026-Q4.md)

## Зачем

[Аудит](../../architecture/data-rules.md#что-удалось-воспроизвести) воспроизвёл два дефекта. После отказа при создании группы оставался чат без участников. Правка позволяла заменить сообщение пробелами.

## Что делаем

Сохранять чат и начальный состав одной операцией. Для создания и правки применять одно правило допустимого текста во всех действующих каналах.

## Границы

Сохранить текущие пакеты, права и формат успешного ответа. Журнал и outbox входят в [EVT-01](EVT-01.md), единый формат ошибок — в [API-02](../contracts/API-02.md).

## Зависимости

[SEC-01](../security/SEC-01.md) · [API-01](../contracts/API-01.md)

## Работы и артефакты

### Основание

До FIX-01 в `createChatWithUsers` не было общей транзакции. [Контроллер сообщений](../../../backend/chat/src/main/java/com/ssau/chat/controller/MessageController.java) валидировал POST, а PUT передавал текст напрямую. [STOMP](../../../backend/chat/src/main/java/com/ssau/chat/service/WsMessageService.java) уже вызывал тот же метод отправки, что и REST.

### Техплан v1

1. **Создание чата (№ 1).** Воспроизвести оба отказа на PostgreSQL без внешней транзакции теста. Добавить `@Transactional` на публичный метод [ChatService.createChatWithUsers](../../../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java). После запроса сверить обе таблицы при отказе и успехе.
2. **Текст (№ 2).** В [MessageService](../../../backend/chat/src/main/java/com/ssau/chat/service/MessageService.java) создавать `MessageContent` перед записью и правкой. Согласовать ограничения входных DTO и включить `@Valid` для PUT. Проверить POST, PUT и STOMP на одинаковом наборе значений, включая `null` и отсутствие поля.
3. **Контракт (№ 2).** Сделать `content` обязательным в запросе правки. Обновить примеры и [форму Angular](../../../frontend/web/src/app/components/edit-message-dialog/edit-message-dialog.component.ts). Из корня выполнить `make contracts-update` и `make contracts-check`, из `backend/chat/` — `sh gradlew test`.

### Решение владельца

13.12.2026 владелец утвердил техплан v1. Отклоняем пустой и пробельный текст, сохраняем допустимый текст без обрезки и оставляем лимит 10 000 единиц UTF-16, как в текущем `@Size` для POST. Переход на подсчёт видимых символов изменил бы лимит для эмодзи. Невалидная правка даст 400, формат успешного ответа прежний.

### Независимое ревью v1

13.12.2026. Ревью выявило риск ошибки сериализации `MessageDTO.sentAt` после успешной записи STOMP SEND. Изолированный конвертер [WsConfig](../../../backend/chat/src/main/java/com/ssau/chat/controller/WsConfig.java) действительно выдаёт `MessageConversionException`. В приложении Spring Boot 3.4.4 через `WebSocketMessagingAutoConfiguration` добавляет JSON-конвертер с настроенным `ObjectMapper`.

В [ChatWriteTests](../../../backend/chat/src/test/java/com/ssau/chat/ChatWriteTests.java) с полным контекстом Spring на канал брокера вышли оба сообщения с текстовой датой, в том числе при длине 10 000 единиц UTF-16. При отказе вышла только ошибка отправителю. В приложении сбой не воспроизвёлся, конфигурацию оставили прежней. Проверка охватывает путь от STOMP SEND в обработчике Spring до канала брокера. Сетевую доставку в браузер проверяет [QA-01](../quality/QA-01.md).

### Результат v1

13.12.2026. Согласованный план Q4 сохранён отдельно в `75cd0e7`. Реализация и тесты — `f90d31d`. Посмотреть изменения с учётом правки отображения можно командой `git diff 75cd0e7 6efedfd`.

- [Создание чата](../../../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) выполняется в одной транзакции. [MessageContent](../../../backend/chat/src/main/java/com/ssau/chat/entity/MessageContent.java) проверяет текст при создании и правке. [Проверки на PostgreSQL](../../../backend/chat/src/test/java/com/ssau/chat/ChatWriteTests.java) входят в `sh gradlew test` из `backend/chat/`. Прошли все 45 тестов, включая 15 новых.
- [OpenAPI](../../../backend/contracts/openapi.json), [примеры](../../../backend/contracts/examples) и [Angular-клиент](../../../frontend/web/src/app/api/model/messageUpdateRequest.ts) требуют `content` при правке. Выполнены `make contracts-update` и `make contracts-check`. Прошли 117 положительных и 230 отрицательных проверок, сценарий восстановления и сборка Angular. Сохранились предупреждения о размере начальной загрузки 995,27 кБ при бюджете 500 кБ и о CommonJS в `sockjs-client`.
- [Тесты формы](../../../frontend/web/src/app/components/edit-message-dialog/edit-message-dialog.component.spec.ts) в Chrome Headless проверяют запрет сохранения и точный текст на границе лимита. Из `frontend/web/` прошли оба теста по команде `npm test -- --watch=false --browsers=ChromeHeadless --include=src/app/components/edit-message-dialog/edit-message-dialog.component.spec.ts`.
- [Отображение сообщений](../../../frontend/web/src/app/components/chat-dialog/chat-dialog.component.scss) в `6efedfd` сохраняет отступы и переносы строк. Временный тест в Chrome Headless на ширине 360 px подтвердил, что строка из 120 символов без пробелов переносится в пределах сообщения.

## Приёмка

13.12.2026 владелец принял FIX-01 по обоим критериям, включая правку отображения сообщений в Angular.

| № | Критерий приёмки | Как проверить | Подтверждение |
|---|---|---|---|
| 1 | При неизвестном участнике получаем 400. После отказа и после искусственного сбоя записи состава нет новых строк в обеих таблицах. | Проверить `chat` и `chat_user` после запроса без внешней транзакции теста. Проверить успешное создание с полным составом. | До исправления оба отказа оставляли по одному чату. В `ChatWriteTests` на PostgreSQL 17.9 после HTTP 400 и после ошибки вставки `chat_user` (тестовый CHECK, HTTP 500) обе таблицы пусты. При успехе сохранены один чат и оба участника. |
| 2 | Один и тот же недопустимый текст отвергают POST, PUT и STOMP SEND. Исходное сообщение и дата правки сохраняются. | Проверить пустое значение, пробелы, 10 000 и 10 001 символ. Для отказов проверить HTTP 400 или ошибку STOMP, отсутствие записи и рассылки сообщения. | `ChatWriteTests` проверяет пропуск поля, `null`, пустую строку, пробельные символы, границы 10 000 и 10 001 с эмодзи и без них. При отказе получены HTTP 400 и единственная ошибка STOMP отправителю. В БД остались прежние текст и дата. При успехе пробелы по краям сохранились. |
