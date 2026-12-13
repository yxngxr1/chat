# Данные, история и поиск

## Сейчас

```mermaid
erDiagram
    APP_USER ||--o{ CHAT : creates
    APP_USER ||--o{ CHAT_USER : joins
    CHAT ||--o{ CHAT_USER : includes
    CHAT ||--o{ MESSAGE : contains
    APP_USER ||--o{ MESSAGE : writes
```

`app_user` содержит профиль, хеш пароля и роль. `chat` хранит создателя и тип `PRIVATE`, `GROUP` или `SELF`. В `chat_user` составной ключ из ID чата и пользователя. `message` содержит автора, чат, текст, даты создания и изменения. На пустой БД [Flyway создаёт таблицы и индекс истории](../../backend/chat/src/main/resources/db/migration/V1__init.sql) `(chat_id, sent_at)`. Hibernate проверяет схему через `ddl-auto=validate`. [Сущности](../../backend/chat/src/main/java/com/ssau/chat/entity) · [Индекс](../../backend/chat/src/main/java/com/ssau/chat/entity/MessageEntity.java) · [JPA](../../backend/chat/src/main/resources/application.yaml)

Сервисы получают `Instant` от [общих часов](../../backend/chat/src/main/java/com/ssau/chat/service/ChatTime.java) и отбрасывают доли микросекунды перед записью в `timestamptz(6)`. HTTP и STOMP передают UTC с `Z`. [Диалог](../../frontend/web/src/app/components/chat-dialog/chat-dialog.component.ts) отображает время в зоне браузера. Для догрузки он передаёт исходный `sentAt` последней записи HTTP-страницы, сохраняя точность независимо от входящих сообщений STOMP.

| Сценарий | Поведение |
|---|---|
| Страница истории | `GET /api/messages/chat/{chatId}` принимает `localDateTime` и `size`, по умолчанию 100. Первая страница без курсора возвращает последние записи. Для следующих страниц нужен `localDateTime` в UTC, например `2026-12-13T10:03:00.123456Z`. Дробь необязательна, максимум шесть цифр. Ошибочная дата даёт 400 `invalid_request`. Запрос выбирает `sent_at < курсор` по убыванию времени. При одинаковом времени на границе страницы часть записей может быть пропущена. Есть также выдача всей истории через `/all`. [Контроллер](../../backend/chat/src/main/java/com/ssau/chat/controller/MessageController.java) · [SQL](../../backend/chat/src/main/java/com/ssau/chat/repository/MessageRepository.java) |
| Поиск для выбора собеседника | `GET /api/users/search` ищет по имени через `ILIKE` с лимитом 10. Диалог создания чата использует этот endpoint. Полнотекстовый поиск по содержимому сообщений запланирован. [Запрос](../../backend/chat/src/main/java/com/ssau/chat/repository/UserRepository.java) · [Форма Angular](../../frontend/web/src/app/components/create-chat-dialog/create-chat-dialog.component.ts) |

## План

- **Порядок записи.** [EVT-01](../backlog/data/EVT-01.md) выдаёт позицию изменения через счётчик в строке чата в той же транзакции, что и запись сообщения. Следующий писатель в этом чате ждёт commit или rollback. В разных чатах счётчики независимы. В эксперименте на PostgreSQL 17.9 с V1 сообщение 102 стало видимым раньше 101. Курсор по ID пропустил бы 101.
- **История.** [SYNC-01](../backlog/messages/SYNC-01.md) выдаёт страницы по убыванию `created_position` с индексом `(chat_id, created_position)`. Позиция создания равна позиции первого события сообщения в журнале. Правки и удаления занимают следующие позиции журнала, поэтому между позициями создания возможны промежутки. Время отправки служит для отображения.
- **Полнотекстовый поиск.** Chat принимает запрос по доступным чатам. Отдельно запускаемый индексатор читает изменения из outbox и пишет в OpenSearch текст, автора, чат, дату и версию. Поддерживаем русские словоформы, фразы, фильтры и переход к сообщению.
- **Права и актуальность.** До поиска ограничиваем область доступными чатами. Перед выдачей сниппета Chat сверяет доступ, версию и факт удаления. У индексатора собственный прогресс и повторы. Позднее событие не должно вернуть старую версию. Очистка outbox учитывает всех надёжных потребителей. При восстановлении индекс пересобирается из PostgreSQL с догонкой изменений.

[Выбор хранилищ](decisions/002-storage-search.md) · [Состояние прочтения](messaging.md#план) · [Предыдущие эксперименты с индексами](../archive/project-notes.md#что-то-как-то-отпимиzация-sql)
