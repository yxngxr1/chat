# AUTH-02 · Связать токен Keycloak с профилем и правами пользователя

**Оценка исполнения** — 8 ч. Окно исполнения и ревью — в [календаре Q4](../../roadmap/2026-Q4.md). Ревью и решение о приёмке — владелец проекта.

## Зачем

Права на чат опираются на внутренний user_id, а идентичность OIDC — на issuer и subject.

## Что делаем

В chat подключить Spring Resource Server, адаптировать principal для HTTP и временного STOMP, связывать (iss, sub) с локальным пользователем.

**Точки входа.** [текущий AuthService](../../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java) · [вход Angular](../../../frontend/web/src/app/services/auth.service.ts) · [целевая идентификация](../../architecture/identity-access.md) · [ChatService](../../../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) · [политика HTTP](../../../backend/chat/src/main/java/com/ssau/chat/security/SecurityConfig.java) · [сущности](../../../backend/chat/src/main/java/com/ssau/chat/entity) · [конфигурация JPA](../../../backend/chat/src/main/resources/application.yaml)

## Границы

Включает backend управления текущим аккаунтом, сопоставление ролей, обновление и удаление профиля. Переход UI — в AUTH-03.

## Зависимости

[AUTH-01 · Развернуть Keycloak и настроить вход через Ingress](../identity/AUTH-01.md) · [DB-01 · Создавать схему PostgreSQL из Flyway](../data/DB-01.md) · [SEC-01 · Защитить операции с чатами и убрать чувствительные данные из логов](../security/SEC-01.md) · [CI-01](../delivery/CI-01.md)

## Работы и артефакты

- [ ] Отделить [UserEntity](../../../backend/chat/src/main/java/com/ssau/chat/entity/UserEntity.java) от `UserDetails`. Извлекать токен и principal в адаптерах HTTP и STOMP. Прикладным сервисам передавать внутренний ID и необходимые права. Убрать servlet-зависимости из [AuthService](../../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java), включая переходный режим.
- [ ] Внести расширяющую миграцию профиля; параллельные первые входы дают один user_id. Изменяемые username/email не использовать как ключ. При схеме с локальным профилем предусмотреть создание пользователя без локального пароля и обработку обязательных полей из OIDC.
- [ ] Валидировать подпись, issuer, audience и exp. Развести админские и прикладные права; продумать источник ролей. Поддержать STOMP principal до перехода Angular.
- [ ] Согласовать удаление учётной записи в Keycloak и доменной записи с повтором при частичном сбое. Старый метод входа во время смены клиента разрешать только в явно выбранном переходном профиле.

## Приёмка

| № | Критерий приёмки | Как проверить | Подтверждение |
|---|---|---|---|
| 1 | Первый и повторный вход, включая смену имени, ведут к одному user_id. Чужой issuer или audience отклоняется. | JUnit и интеграционный тест с тестовым realm/JWKS. | — |
| 2 | Удаление себя или админское удаление заканчивает доступ и допускает безопасный повтор после частичного сбоя. | Проверить HTTP под обоими типами пользователя, refresh и чтение защищённого чата. | — |
| 3 | HTTP и STOMP определяют одного внутреннего пользователя. Сущности независимы от Spring Security, прикладные сервисы — от Servlet API. | Сравнить ID в двух сценариях. Добавить эти две проверки зависимостей в ArchUnit после разделения. | — |
