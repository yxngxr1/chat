# PUB-01 · Один издатель outbox в Redis для участников чата

**Оценка исполнения** — 4 ч. [План демо](../../roadmap/2026-Q4.md#порядок-работ)

## Что делаем

Связать [outbox](../../architecture/data-search.md#позиции-и-события) Chat с Redis Pub/Sub. Один издатель последовательно выбирает неопубликованные события.

## Границы

Без координации нескольких издателей, метрик и поискового потребителя. Повтор возможен. Текст сообщения доступен только из Chat с проверкой прав.

## Зависимости

[EVT-01](../data/EVT-01.md) · [AUTH-02](../identity/AUTH-02.md) · [DEL-01](../realtime/DEL-01.md)

## Работы и артефакты

### Техплан v1

21.12.2026 владелец согласовал v1 и поручил выполнение после ревью.

До PUB-01 Chat уже писал [уведомление без текста](../../../backend/chat/src/main/java/com/ssau/chat/entity/MessageEvent.java) в `message_outbox` вместе с сообщением. В OIDC работал планировщик. [Проверка Delivery](../../../deploy/gateway-test/delivery.mjs) публиковала события сама.

1. В отдельном кластере k3d с чистой БД применить [OIDC](../../../deploy/values-oidc.yaml) поверх test. Оставить одну реплику Chat, включить издатель только для OIDC с Delivery, взять пароль Redis из существующего Secret. Сохранить прежние профили и БД (№ 1).
2. По расписанию последовательно читать строки с `published_at IS NULL`. Перед каждой попыткой заново выбрать через `chat_user` активные профили текущего issuer. Отправить только поля `MessageEvent.Notification` в [канал DEL-01](../../../backend/contracts/examples/redis.json). Ставить `published_at` после успеха всех команд PUBLISH, включая ответ 0. Если адресатов больше нет, завершить строку без отправки. При ошибке оставить её для повтора с исходным `eventId` (№ 1–2).
3. Переиспользовать две сессии Keycloak и WSS. Через REST отправить сообщение в SELF первого пользователя, затем в PRIVATE обоих. Сверить кадры с outbox, включая `eventId` и отсутствие текста. Второй получает только PRIVATE (№ 1). В тесте Chat с PostgreSQL вызвать ошибку Redis при публикации и проверить `published_at`, тот же UUID и актуальный состав при повторе (№ 2).

### Независимое ревью

21.12.2026. Контракт совместим с Delivery. Учтены два препятствия для запуска. В отдельном кластере применим OIDC последним, зададим одну реплику Chat и подготовим Secret `chat-deletion` до запуска. Сохраним проверку legacy и запустим сценарий OIDC через `auth-smoke.sh`. Перед созданием PRIVATE получим локальный ID второго пользователя через `/api/users/me`.

### Результат 21.12.2026

- `b720f43` — [издатель](../../../backend/chat/src/main/java/com/ssau/chat/service/OutboxPublisher.java), [выборка адресатов](../../../backend/chat/src/main/java/com/ssau/chat/repository/OutboxRepository.java) и [тест частичного сбоя](../../../backend/chat/src/test/java/com/ssau/chat/ChatWriteTests.java).
- `8810a88` — [отдельный профиль OIDC](../../../deploy/local-up.sh), один Chat и общий с Delivery Secret Redis. `7329f1b` — [проверка REST и WSS](../../../deploy/gateway-test/delivery.mjs) и [порядок запуска](../../operations/local.md#изолированный-chat-с-keycloak).
- В Colima `auth01` на `LOCAL_CLUSTER=publisher-demo` прошли `make local-up PROFILE=oidc` и `make local-delivery-smoke PROFILE=oidc` при установке и обновлении. Helm `chat` rev. 2, образы `7329f1b`. Готовы одна реплика Chat и две Delivery. Все шесть событий трёх прогонов опубликованы, `indexed_at` пуст. Старые БД не меняли.
- Прошли 102 теста Chat на JDK 21, сборка Docker, `make contracts-check`, `bash deploy/check-chart.sh`, семь тестов выбора CI и проверка документации. Удалённый CI и сквозной сценарий legacy не запускали. Вход и WSS в Angular остаются в AUTH-03 и WEB-01.

## Приёмка

21.12.2026 владелец принял PUB-01 по обоим критериям. Реализация — `b720f43`, `8810a88` и `7329f1b`. Подтверждения локальных проверок — `6f20906`.

| № | Критерий приёмки | Как проверить | Подтверждение |
|---|---|---|---|
| 1 | Событие REST-записи приходит участникам через Delivery без текста. | Проверить eventId и отсутствие события у постороннего. | После входа двух пользователей через Keycloak событие SELF получил только автор. Кадр PRIVATE обоих участников совпал с шестью полями уведомления без текста. В rev. 2 UUID в WSS и outbox совпал с `07a0744a-1fd6-46c8-b771-2ddf62efccbb`. |
| 2 | При ошибке Redis запись остаётся доступной издателю. | Проверить published_at до и после повтора. | В rev. 1 временно запретили PUBLISH. После `JedisAccessControlException` у `bfcc802c-61dd-4e3b-8e99-b070879ac979` оставался NULL. После возврата права тот же UUID пришёл по WSS, `published_at` заполнился. Тест Chat с PostgreSQL и имитацией ошибки второго PUBLISH проверил исключение неактивного адресата при повторе. |
