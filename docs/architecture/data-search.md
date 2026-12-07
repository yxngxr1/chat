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

`app_user` содержит профиль, хеш пароля и роль. `chat` хранит создателя и тип `PRIVATE`, `GROUP` или `SELF`. В `chat_user` составной ключ из ID чата и пользователя. `message` содержит автора, чат, текст, даты создания и изменения. Индекс `(chat_id, sent_at)` объявлен в сущности. Hibernate обновляет схему при запуске через `ddl-auto=update`. [Сущности](../../src/main/java/com/ssau/chat/entity) · [Индекс](../../src/main/java/com/ssau/chat/entity/MessageEntity.java) · [JPA](../../src/main/resources/application.yaml)

| Сценарий | Поведение |
|---|---|
| Страница истории | `GET /api/messages/chat/{chatId}` принимает `localDateTime` и `size`, по умолчанию 100. Запрос выбирает `sent_at < курсор`, сортирует по времени убывания. При одинаковом времени на границе страницы часть записей может быть пропущена. Есть также выдача всей истории через `/all`. [Контроллер](../../src/main/java/com/ssau/chat/controller/MessageController.java) · [SQL](../../src/main/java/com/ssau/chat/repository/MessageRepository.java) |
| Поиск для выбора собеседника | `GET /api/users/search` ищет по имени через `ILIKE` с лимитом 10. Диалог создания чата использует этот endpoint. Полнотекстовый поиск по содержимому сообщений запланирован. [Запрос](../../src/main/java/com/ssau/chat/repository/UserRepository.java) · [Форма Angular](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/src/app/components/create-chat-dialog/create-chat-dialog.component.ts) |

## План

- **История.** Flyway создаёт начальную схему на пустой БД, Hibernate проверяет её через `validate`. Стабильная пагинация использует пару `(sent_at, id)` и индекс `(chat_id, sent_at, id)`. Лимит страницы ограничен.
- **Полнотекстовый поиск.** Chat принимает запрос по доступным чатам. Отдельно запускаемый индексатор читает изменения из outbox и пишет в OpenSearch текст, автора, чат, дату и версию. Поддерживаем русские словоформы, фразы, фильтры и переход к сообщению.
- **Права и актуальность.** До поиска ограничиваем область доступными чатами. Перед выдачей сниппета Chat сверяет доступ, версию и факт удаления. У индексатора собственный прогресс и повторы. Позднее событие не должно вернуть старую версию. Очистка outbox учитывает всех надёжных потребителей. При восстановлении индекс пересобирается из PostgreSQL с догонкой изменений.

[Выбор хранилищ](decisions/002-storage-search.md) · [Состояние прочтения](messaging.md#план) · [Предыдущие эксперименты с индексами](../archive/project-notes.md#что-то-как-то-отпимиzация-sql)
