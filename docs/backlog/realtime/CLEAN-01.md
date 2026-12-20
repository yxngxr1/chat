# CLEAN-01 · Завершить переход с STOMP и SockJS

**Оценка исполнения** — 3 ч. После демо, без срока. [План](../../roadmap/2026-Q4.md#после-демо)

## Зачем

Два постоянных канала доставки увеличивают сложность и риск дублей.

## Что делаем

После перехода собственного Angular-клиента вывести legacy send/subscribe и простую очередь Spring. Обновить схему и перечень поддерживаемых версий.

**Точки входа.** [MessageService](../../../backend/chat/src/main/java/com/ssau/chat/service/MessageService.java) · [STOMP-обработчик](../../../backend/chat/src/main/java/com/ssau/chat/service/WsMessageService.java) · [путь сообщения](../../architecture/messaging.md) · [Angular ChatDialog](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/src/app/components/chat-dialog/chat-dialog.component.ts) · [WebSocketService](https://github.com/yxngxr1/chat-web/blob/e101b63bfa1522454c9218ee9cf975e7ab5df991/src/app/services/WebSocket.service.ts) · [Compose](https://github.com/yxngxr1/vtelegramme/blob/22f5064d54791badfe1c2208e11af0dfb1dbf619/docker-compose.yaml) · [окружения](../../operations/environments.md)

## Границы

Удаление только после проверки нового пути и подтверждения совместимости активных клиентов. При наличии старого клиента оставить маршрут с явным сроком вывода.

## Зависимости

[WEB-01 · Переключить отправку и восстановление клиента на HTTP и WSS](../web/WEB-01.md) · [CD-01 · Продвигать один набор образов через dev, test и prod](../delivery/CD-01.md)

## Работы и артефакты

- [ ] Проверить метрики использования старого маршрута на test и соответствие всех обслуживаемых версий UI. Удалить старые зависимости клиента, endpoints/beans и маршруты, которые больше не нужны.
- [ ] Зафиксировать предыдущую совместимую пару UI/API и digest для отката. На контролируемом стенде выполнить smoke со старым набором и повторный переход.

## Приёмка

| № | Критерий приёмки | Как проверить | Подтверждение |
|---|---|---|---|
| 1 | Актуальный UI работает при отключённом /ws; отправка проходит только по HTTPS, события только по /ws/events. | Проверить browser network и две реплики после чистой установки. | — |
| 2 | Есть подтверждение отсутствия обслуживаемых legacy-клиентов либо задокументирован совместимый маршрут с владельцем вывода. | Приложить данные трассировки/список клиентских версий и откатный манифест. | — |
