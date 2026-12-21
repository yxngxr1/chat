# Архитектура VTelegramme

## Сейчас

Браузер загружает Angular из nginx. Сам браузер обращается к Java на порту 8080. Один процесс Spring обслуживает HTTP, соединения SockJS/STOMP и запись через JPA и JDBC в одной транзакции. Схема отражает конфигурацию из корневого Compose. [Compose](../docker-compose.yaml) · [Адрес API в Angular](../frontend/web/src/environment.ts) · [Spring](../backend/chat/src/main/java/com/ssau/chat/ChatApplication.java)

```mermaid
flowchart LR
    User["Пользователь"] --> Client["Браузер · Angular"]
    Nginx["nginx · статика, порт 4200"] -->|HTML и JS| Client
    Client -->|HTTP · API и история| Java["Spring Boot · порт 8080"]
    Client <-->|SockJS и STOMP| Java
    Java -->|JPA и JDBC| PG[("PostgreSQL")]
```

В [локальном k3d](operations/local.md#gateway-в-k3d) Traefik отдаёт статику из Web UI, отправляет HTTP API через Gateway в Chat и оставляет SockJS в Chat. В test с Keycloak путь WSS для уведомлений ведёт к Go Delivery, подключённому к Redis. В [профиле OIDC](operations/local.md#изолированный-chat-с-keycloak) Angular [входит через Keycloak](architecture/identity-access.md#angular-с-keycloak) на отдельном TLS-хосте, а Chat публикует уведомления из PostgreSQL outbox.

## Целевая схема

**План.** В [локальном демо](roadmap/2026-Q4.md) используем схему ниже без индексатора, OpenSearch и внешнего балансировщика. У браузера один публичный вход для приложения и идентификации. Ingress направляет `auth.example` в Keycloak, фронтенд — в Web UI, а прикладные запросы — в API Gateway. Имена доменов на схемах условные.

```mermaid
flowchart TB
    Browser["Браузер"] --> LB["Публичный балансировщик"] --> Ingress["Ingress · TLS"]
    Ingress -->|chat.example /| UI["Web UI"]
    Ingress -->|auth.example · OIDC| KC["Keycloak"]
    Ingress -->|chat.example · API и WS| GW["API Gateway"]
    GW -->|HTTP /api| Chat["Chat Service"]
    GW <-->|WebSocket /ws/events| Delivery["Delivery Service"]
    Chat -->|сообщение и outbox| PG[("PostgreSQL")]
    KC -->|своя БД| PG
    PG -->|события| Pub["Издатель"] --> Redis["Redis Pub/Sub"] --> Delivery
    PG -->|изменения| Indexer["Индексатор"] --> Search[("OpenSearch")]
    Chat -->|поиск с проверкой прав| Search
```

Chat Service владеет сообщениями и правами, Delivery Service держит подключения устройств. Издатель для доставки и индексатор поиска обрабатывают outbox независимо. При обработке запросов сервисы проверяют токены по кешированным ключам. [Вход и сессии](architecture/identity-access.md#план) · [Решение о доставке](architecture/decisions/001-message-delivery.md)

| Если нужен конкретный ответ | Открыть |
|---|---|
| Кто отправляет сообщение, что вернётся при повторе и как восстановить пропущенное? | [Доставка и прочтение](architecture/messaging.md) |
| Кто подтверждает личность и кто разрешает доступ в чат? | [Вход и права](architecture/identity-access.md) |
| Как связаны таблицы и что попадает в поисковую выдачу? | [Данные и поиск](architecture/data-search.md) |
| Кто проверяет данные и какие изменения должны сохраняться вместе? | [Ответственность слоёв в Chat](architecture/data-rules.md) |
| Где находятся код и конфигурация каждого компонента? | [Карта кода](repositories.md) |
| Где живут реплики и что переживает падение узла? | [Окружения и схема production](operations/environments.md#отказоустойчивый-production) |
| Где работают мониторинг, алерты и CI/CD? | [Схема телеметрии](operations/observability.md#схема-мониторинга) · [Схема релиза](operations/delivery.md#путь-релиза) |

## Порядок внедрения

1. **Транспорт.** Chat публикует события outbox в Redis. Go Delivery передаёт уведомления через Gateway по WSS.
2. **Пользователи.** В Angular с OIDC отправка проходит по HTTPS. При подключении и получении [уведомлений](architecture/messaging.md#диалог-с-oidc) клиент обновляет историю через REST.
3. **Прочтение.** Сохранить позицию просмотра в Chat, уведомить отправителя и показать отметку в диалоге.

[После демо](roadmap/2026-Q4.md#после-демо) остаются повторы команд и восстановление по курсору, поиск, удалённое размещение, наблюдаемость и полная приёмка релиза.
