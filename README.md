# VTelegramme

Мессенджер для личных и групповых чатов. Chat на Spring Boot хранит переписку в PostgreSQL и доставляет сообщения по WebSocket. Исходники Chat находятся в `backend/chat/`, API Gateway — в `backend/gateway/`, Angular — в `frontend/web/`. Чтобы поднять стенд k3d, выполните `make local-up` из корня.

[Go Delivery](backend/delivery) работает в [профиле test с Keycloak](docs/operations/local.md#gateway-в-k3d). Команда `make local-delivery-smoke` проверяет уведомления из Redis через Gateway по WSS. До подключения издателя Chat и Angular основной клиент использует STOMP.

**[Запустить мессенджер локально →](docs/operations/local.md)** · [Карта кода](docs/repositories.md)

## Архитектура

**[Схемы системы](docs/architecture.md)** — текущая реализация и план перехода к отдельному сервису доставки.

[Путь сообщения](docs/architecture/messaging.md) · [Вход и права](docs/architecture/identity-access.md) · [Хранение и поиск](docs/architecture/data-search.md)

## План и задачи

- **[Планы по кварталам](PROJECT-PLAN.md)** — цели, сроки и текущий квартал.
- **[Бэклог](docs/backlog)** — очереди по направлениям. В каждом тикете указаны результат, зависимости и критерии приёмки.

## Эксплуатация

[Окружения и реплики](docs/operations/environments.md) · [Сборка и релизы](docs/operations/delivery.md) · [Мониторинг](docs/operations/observability.md) · [Проверки релиза](docs/operations/coverage.md)

---

[Навигатор для агента](AGENTS.md)
