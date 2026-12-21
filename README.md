# VTelegramme

Мессенджер для личных и групповых чатов. Chat на Spring Boot хранит переписку в PostgreSQL. Исходники Chat находятся в `backend/chat/`, API Gateway — в `backend/gateway/`, Angular — в `frontend/web/`. Команда `make local-up` из корня поднимает стенд k3d с прежним входом и STOMP.

В [профиле OIDC с Keycloak](docs/operations/local.md#изолированный-chat-с-keycloak) Angular отправляет сообщения через HTTPS и получает уведомления от [Go Delivery](backend/delivery) по WSS. Команда `bash deploy/auth-smoke.sh --web` проверяет отправку и восстановление диалога в двух браузерах.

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
