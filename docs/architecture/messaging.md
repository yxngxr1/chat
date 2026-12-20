# От отправки сообщения до прочтения

## Сейчас

```mermaid
sequenceDiagram
    participant A as Angular отправителя
    participant S as Spring STOMP
    participant P as PostgreSQL
    participant B as Браузер участника
    A->>S: CONNECT через /ws с Bearer JWT
    B->>S: Подписка на личную очередь
    A->>S: SEND /app/chat
    S->>S: Проверить DTO и членство отправителя
    S->>P: Записать сообщение, позицию, журнал и outbox
    P-->>S: Commit транзакции
    S->>P: Получить участников чата
    loop Каждый участник, включая отправителя
        S-->>B: Попытка доставки MessageDTO в очередь пользователя
    end
```

- **Браузер.** Страница чатов открывает одно соединение через SockJS. Angular подписывается на `/user/{userId}/queue/messages`. Диалог публикует `chatId`, `senderId` и `content` в `/app/chat` и очищает поле ввода после передачи кадра библиотеке. При разрыве связи или синхронном отказе сохраняет текст. Автоматического повтора SEND нет. DTO требует `senderId`, а сервер берёт фактического автора из аутентифицированного principal. [Клиент STOMP](../../frontend/web/src/app/services/WebSocket.service.ts) · [Диалог](../../frontend/web/src/app/components/chat-dialog/chat-dialog.component.ts) · [Обработчик Spring](../../backend/chat/src/main/java/com/ssau/chat/service/WsMessageService.java)
- **Запись и доставка.** HTTP и STOMP вызывают `MessageService.sendMessage`. Запись включает [изменение и событие outbox](data-search.md#позиции-и-события). После commit обработчик STOMP получает состав и рассылает DTO. При сбое брокера рассылка может прерваться. Сообщение сохранено даже при ошибке уведомления, ручной повтор может создать дубль. HTTP возвращает DTO вызывающему клиенту. Старая очередь не получает события от REST или outbox. Изменение и удаление проходят через HTTP. [REST-контроллер](../../backend/chat/src/main/java/com/ssau/chat/controller/MessageController.java) · [Запись](../../backend/chat/src/main/java/com/ssau/chat/service/MessageService.java)
- **Текст.** POST, PUT и STOMP SEND требуют непустой `content` до 10 000 единиц UTF-16. При отказе HTTP возвращает 400, STOMP направляет ошибку в очередь отправителя. Сообщение и дата правки остаются прежними. [Правила записи](data-rules.md#сейчас) · [Снимок HTTP](../../backend/contracts/openapi.json)
- **Границы доставки.** Брокер Spring находится в памяти одного процесса. Клиент подписывается на `/user/{свой ID}/queue/messages`. После проверки Spring получает `/user/queue/messages`, префикс simple broker — `/queue`. На SEND, SUBSCRIBE и перед доставкой проверяются срок JWT и активность профиля. При смене токена после PUT клиент создаёт новый SockJS и одну подписку с прежним ID. Запоздалый ответ из прежней сессии отбрасывается. [Конфигурация](../../backend/chat/src/main/java/com/ssau/chat/controller/WsConfig.java) · [Аутентификация соединения](../../backend/chat/src/main/java/com/ssau/chat/security/WsSecurityInterceptor.java) · [WS-ошибки](../../backend/chat/src/main/java/com/ssau/chat/exceptions/WsExceptionHandler.java)
- **Прочтение.** В списке чатов Angular ведёт `unreadCount` в памяти, начинает с нуля и сбрасывает при выборе чата. Это состояние одной вкладки. [Сервис чатов](../../frontend/web/src/app/services/chat.service.ts) · [Список чатов](../../frontend/web/src/app/components/chat-list/chat-list.component.ts)

### Go Delivery в k3d

[Delivery](../../backend/delivery/events.go) обслуживает `/ws/events` отдельно от старого Angular. В [демо](../operations/local.md#gateway-в-k3d) через Gateway подключается тестовый клиент. Первая команда — auth с access token Keycloak. Для каждого сокета сервер подписывается на один канал Redis и после подтверждения возвращает ready. При истечении токена или разрыве Redis соединение закрывается. Текст сообщения в канале запрещён.

[Ключ](../../backend/delivery/auth.go) для издателя и подписчика — `chat:<env>:v1:user:<digest>`. Для test значение env равно `test`. Digest — SHA-256 в нижнем hex от UTF-8 issuer, одного нулевого байта и UTF-8 subject без нормализации. [Пример для PUB-01](../../backend/contracts/examples/redis.json)

В [профиле OIDC](../operations/local.md#изолированный-chat-с-keycloak) один [издатель Chat](../../backend/chat/src/main/java/com/ssau/chat/service/OutboxPublisher.java) читает до 50 событий за проход с паузой 500 мс. Перед каждой попыткой он [выбирает](../../backend/chat/src/main/java/com/ssau/chat/repository/OutboxRepository.java) текущих участников с активным профилем своего issuer, включая отправителя. В Redis попадают только тип, UUID события, ID чата и сообщения, позиция и версия.

`published_at` означает, что Redis принял все команды PUBLISH. Ноль подписчиков допустим. Если адресатов больше нет, Chat завершает обработку без отправки. При ошибке проход прерывается. Уже полученное уведомление может повториться с тем же `eventId`. Подтверждения от браузера нет, пропущенные изменения доступны через HTTP.

## План

**Демо.** Angular отправляет один POST через Gateway. Один издатель в Chat публикует уведомление из outbox участникам через Redis. Go Delivery пересылает его по WSS. Получатель запрашивает последнюю страницу истории по REST при подключении и после уведомления. Когда входящее сообщение видно в активном диалоге, Chat сохраняет максимальную позицию чтения. Отправитель получает событие read и запрашивает состояние. [Критерии демо](../roadmap/2026-Q4.md#приёмка-квартала)

### Расширение после демо

Далее описана полная версия с повторами, курсорами, общей подпиской на пользователя и подтверждением доставки.

[Проект HTTP](../../backend/contracts/planned/openapi.yaml) и [контракт WSS](../../backend/contracts/asyncapi.yaml) связаны [общим сценарием восстановления](../../backend/contracts/tools/recovery.mjs). Пока операция не реализована, она остаётся в проекте. При реализации сверяем примеры с ответом Springdoc, переносим их в проверки действующего API и удаляем реализованную часть проекта.

| Событие | Поведение и смысл |
|---|---|
| Пользователь нажал «Отправить» | Angular создаёт `clientMessageId`, отправляет команду по HTTPS и хранит черновик до ответа. Chat проверяет членство и атомарно пишет сообщение с outbox. Commit означает «отправлено». Повтор возвращает прежний ID. [MSG-01](../backlog/messages/MSG-01.md) |
| Получатель онлайн | Издатель из Chat публикует ID и версию события в Redis. Delivery Service подписывается на канал пользователя при первом локальном соединении и отписывается при последнем. Сокеты и Redis-подписки принадлежат конкретной реплике Delivery Service. Текст первого релиза выдаёт Chat с актуальной проверкой прав. |
| Получатель вернулся или пропустил событие | После переподключения браузера или восстановления соединения Delivery Service с Redis клиент догружает упорядоченные изменения по серверному курсору. Одинаковый `eventId` применяется один раз. Устаревший курсор требует свежего снимка. У страниц истории отдельный курсор. |
| Устройство подтвердило получение или пользователь открыл сообщение | «Доставлено» требует подтверждения устройства. Для «прочитано» Chat хранит максимальную просмотренную позицию для пары «пользователь, чат». Чтение на втором устройстве может только продвинуть позицию. |
| Появился мобильный клиент | Модуль push в Delivery получает задания через надёжную очередь, учитывает настройки устройства, устраняет дубли и повторяет временные ошибки APNs/FCM. |

**Объединение истории и событий.** Уведомление WSS запускает догрузку. Курсор продвигается только после применения HTTP-страницы. По каждому ID клиент сохраняет максимальную версию, в том числе при удалении. Запоздалые ответы отправки и правки подтверждают команду и не заменяют более свежие данные. Прочтение привязано к позиции создания видимого сообщения, поэтому правка старого текста не меняет отметки для более новых сообщений. [Диалог Angular](../../frontend/web/src/app/components/chat-dialog/chat-dialog.component.ts)

**Переход клиентов.** Включить HTTP-команду и версионированный `/ws/events`, переключить Angular и вывести старый маршрут после перехода клиентов. [Выбор транспорта](decisions/001-message-delivery.md)

Механизмы восстановления после пропуска событий можно сопоставить с курсорами Telegram и возобновлением сессии Discord. Отдельные устройства получателя рассмотрены в описании WhatsApp multi-device. [Telegram Updates](https://core.telegram.org/api/updates) · [Telegram readHistory](https://core.telegram.org/method/messages.readHistory) · [Discord Gateway](https://docs.discord.com/developers/events/gateway) · [WhatsApp multi-device](https://engineering.fb.com/2021/07/14/security/whatsapp-multi-device/)
