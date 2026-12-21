# Вход, сессии и права

## Сейчас

По умолчанию Chat работает как Resource Server Keycloak. В Compose, local и test явно включён `legacy-auth`. Для [стенда OIDC](../operations/local.md#изолированный-chat-с-keycloak) нужны отдельные базы Chat и Keycloak. Ошибка проверки JWKS не включает прежний вход.

В Chat обработчики HTTP и STOMP используют [TokenVerifier](../../backend/chat/src/main/java/com/ssau/chat/security/TokenVerifier.java). В [ChatPrincipal](../../backend/chat/src/main/java/com/ssau/chat/security/ChatPrincipal.java) входят внутренний ID, неизменяемые права и срок действия. Имя principal — десятичная запись ID. Прикладные сервисы получают ID и при необходимости право администратора. Пароль, сущность JPA и JWT в principal не сохраняются.

В [режиме Keycloak](../../backend/chat/src/main/java/com/ssau/chat/security/KeycloakSecurity.java) нужны RS256, точный issuer, аудитория `chat-api`, `azp=chat-web`, `typ=Bearer`, `sub`, `iat` и `exp`. Для времени выпуска допускается опережение на две секунды. Срок и `nbf` проверяются без допуска. В `realm_access.roles` обязательна `chat-user`, дополнительная `chat-admin` даёт ADMIN. Новые права видны по новому access token.

[Профиль](../../backend/chat/src/main/java/com/ssau/chat/repository/ProfileRepository.java) возникает при первом HTTP-запросе или CONNECT. Только пара `(iss, sub)` определяет пользователя. Имя и почта обязательны, обновляются по более новому `iat`. При равном времени остаётся первая версия. Изменять данные и пароль нужно в Keycloak. Получить внутренний ID можно через `GET /api/users/me`.

### Angular с Keycloak

В `PROFILE=oidc` [чарт](../../deploy/chart/templates/web-config.yaml) передаёт приложению публичный issuer и HTTPS origin. [При запуске](../../frontend/web/src/main.ts) браузер переходит на этот origin и до инициализации маршрутов обрабатывает возврат из Keycloak. Код авторизации приходит во фрагменте адреса. [Адаптер](../../frontend/web/src/app/services/oidc-session.ts) проверяет состояние входа, обменивает код с PKCE S256 и восстанавливает маршрут открытого чата. При перезагрузке `check-sso` проверяет сессию Keycloak. Вход и регистрацию обслуживает Keycloak, из профиля доступна Account Console.

[Защита маршрута](../../frontend/web/src/app/guard/auth.guard.ts) открывает чаты после получения внутреннего ID от `GET /api/users/me`. При временной ошибке доступны повтор и выход. Токены хранятся только в памяти. [Перехватчик](../../frontend/web/src/app/services/AuthInterceptor.ts) проверяет срок перед запросами к API Chat. Для Chat и Delivery используется один access token с двумя аудиториями. Таймер заранее обновляет токен. [Клиент WSS](../../frontend/web/src/app/services/WebSocket.service.ts) закрывает прежнее соединение и передаёт новый токен в первом кадре `auth` на `/ws/events`. При выходе или отказе refresh клиент отменяет переподключение.

При выходе Angular закрывает сокет и сбрасывает профиль. Адаптер завершает сессию Keycloak через POST, передавая `id_token_hint` в теле. При отказе refresh клиент завершает локальную сессию. Запоздалый ответ не восстанавливает доступ. Выданный access token может оставаться действительным до `exp`.

### Прежний клиент и общие права

| Операция | Как реализована |
|---|---|
| Регистрация и вход | `POST /api/users` создаёт пользователя с хешем BCrypt. `POST /api/auth/access_token` проверяет логин и пароль. Оба пути возвращают пару JWT. [UserService](../../backend/chat/src/main/java/com/ssau/chat/service/UserService.java) · [AuthService](../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java) · [PasswordEncoder](../../backend/chat/src/main/java/com/ssau/chat/security/EncoderConfig.java) |
| HTTP и сессия браузера | Angular хранит пару токенов в `localStorage`, перехватчик добавляет access token к запросам API Chat, кроме входа и регистрации. Выход очищает локальные токены. Серверный endpoint обновления — `POST /api/auth/refresh_token`. При входе неизвестное имя и неверный пароль дают одинаковый 403 с кодом `invalid_credentials`. [AuthService клиента](../../frontend/web/src/app/services/auth.service.ts) · [Перехватчик](../../frontend/web/src/app/services/AuthInterceptor.ts) · [Эндпоинты](../../backend/chat/src/main/java/com/ssau/chat/controller/AuthController.java) |
| WebSocket | HTTP-handshake `/ws/**` открыт в конфигурации Spring Security. STOMP CONNECT передаёт Bearer JWT, перехватчик устанавливает principal. Перехватчик разрешает отправку в `/app/chat` и подписку на очередь вошедшего пользователя. При записи сервер проверяет членство. [HTTP-политика](../../backend/chat/src/main/java/com/ssau/chat/security/SecurityConfig.java) · [STOMP CONNECT](../../backend/chat/src/main/java/com/ssau/chat/security/WsSecurityInterceptor.java) |
| Профиль и администрирование | Пользователь может обновить профиль и удалить свой аккаунт. Удаление чужой учётной записи, список всех чатов и генерация демоданных требуют ADMIN. Генератор требует одновременно `dev` и `legacy-auth`. [Пользователи](../../backend/chat/src/main/java/com/ssau/chat/controller/UserController.java) · [Чаты](../../backend/chat/src/main/java/com/ssau/chat/controller/ChatController.java) · [Генератор](../../backend/chat/src/main/java/com/ssau/chat/controller/MockController.java) |

**Ошибки HTTP.** [Перехватчик ошибок](../../frontend/web/src/app/services/global-error-handler.interceptor.ts) завершает сессию по HTTP 401 от Chat с [корректным телом](../repositories.md#контракт-http) и кодом `authentication_required`, только если запрос отправлен с текущим токеном. Сеть, 500, неизвестный код, пустые, строковые и HTML-ответы не сбрасывают сессию. При сбое загрузки профиля доступен ручной выход. При выходе запрос профиля отменяется, при повторном входе список чатов загружается заново. Формы входа, регистрации и редактирования чата используют локальную подсказку. В остальных случаях перехватчик показывает одно уведомление.

**Переход с прежнего формата.** Сначала обновить Angular, затем Chat. Старые вкладки перезагрузить, иначе текст ошибки может отобразиться как объект. При откате соблюдать [границу V3](../operations/delivery.md#переход-на-v3-и-откат). Если прежний сервер вернул пустой 403 при истёкшем токене, выйти через кнопку в шапке и войти заново.

**Что учитывать при изменении доступа.** Локальная пара формата `chat-local-v2` привязана к ID. Refresh принимается только на `POST /api/auth/refresh_token`, права каждый раз читаются из активной записи. Старые токены требуют повторного входа. Переименовать чат может любой вошедший пользователь. Описание и удаление доступны создателю с действующим членством. В группу приглашает участник, исключает создатель. Список на исключение с ID создателя отклоняется целиком. Изменять и удалять сообщение может его автор в указанном чате при действующем членстве. [JWT](../../backend/chat/src/main/java/com/ssau/chat/security/service/JwtService.java) · [ChatService](../../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) · [MessageService](../../backend/chat/src/main/java/com/ssau/chat/service/MessageService.java)

### Удаление аккаунта

Удаление начинают в Chat через `DELETE /api/users/me` или с правом ADMIN через `DELETE /api/users/{userId}`. [Транзакция](../../backend/chat/src/main/java/com/ssau/chat/repository/DeletionRepository.java) проверяет инициатора и цель под блокировкой, снимает членство, очищает личные данные профиля, сохраняет ID и связь OIDC. Локальная запись сразу получает `DELETED`. Удалённый создатель остаётся в истории. Операции только создателя в такой группе недоступны. Названия чатов и сообщения автоматически не очищаются.

Для OIDC состояние `DELETE_PENDING` сразу запрещает HTTP, подключение, отправку и получение STOMP на всех репликах. [Адаптер](../../backend/chat/src/main/java/com/ssau/chat/security/KeycloakDirectory.java) сверяет issuer записи, конфигурации и discovery перед каждой попыткой. Завершение требует 204 от Admin REST или подтверждения отсутствия пользователя в том же realm. Успех возвращает 200. При 500 `internal_error` сервер [повторяет удаление](../../backend/chat/src/main/java/com/ssau/chat/service/AccountDeletion.java) с задержкой от 30 секунд до 32 минут. До завершения Keycloak может выдавать токены, которые Chat уже отклоняет. Проверка состояния выполняется перед передачей каждого исходящего кадра данных. Удаление через Admin Console обходит эту блокировку и не синхронизируется с профилем Chat.

### Контракт локального Keycloak

На [стенде AUTH-01](../operations/local.md#keycloak-в-k3d) работает отдельный [realm vtelegramme](../../deploy/chart/vtelegramme-realm.json). Публичный клиент `chat-web` использует Authorization Code и обязательный PKCE S256. Для входа и выхода разрешены только `https://chat.localhost:8443/` для Angular и `http://localhost:8081/` для проверок. Разрешены соответствующие два origin без масок. В токене есть `sub`, идентификатор сессии `sid`, срок действия `exp` и аудитории `chat-api` и `delivery-api`. Роль `chat-user` выдаётся при регистрации. Роль `chat-admin` назначается отдельно и не даёт прав управления Keycloak. Обе читаются из `realm_access.roles`.

| Параметр для AUTH-02 и DEL-01 | Значение в local |
|---|---|
| Ожидаемый `iss` в браузере и обоих сервисах | `https://auth.localhost:8443/realms/vtelegramme` |
| Discovery внутри namespace | `http://chat-keycloak:8080/realms/vtelegramme/.well-known/openid-configuration` |
| Внутренний `jwks_uri` | `http://chat-keycloak:8080/realms/vtelegramme/protocol/openid-connect/certs` |

В pod задавайте адрес JWKS явно вместе с публичным issuer. Имя `auth.localhost` разрешается в loopback самого pod. Внутренний HTTP допустим только в локальном k3d. Выход из выбранной сессии запрещает её дальнейший refresh. Подписанный access token может оставаться пригодным до `exp`. В демо клиент закрывает WSS при выходе, сервер прекращает выдачу по истечении токена.

[Go Delivery](../../backend/delivery/auth.go) проверяет подпись RS256 по ключам настроенного realm, issuer, аудиторию delivery-api, клиента chat-web, тип Bearer, роль chat-user, sub, sid и срок действия. JWKS обновляется раз в минуту. Через пять минут без успешного обновления новые входы запрещены. При смене ключа может потребоваться повторное подключение.

## План

Управление устройствами и принудительный отзыв сессии по `sid` отложены до завершения демо.

### После демо

Стартуем с пустой БД. Keycloak отвечает за регистрацию, вход, смену логина, почты и пароля, выдачу токенов и управление сессиями. Angular использует OpenID Connect Authorization Code с PKCE. Браузер открывает `auth.example` через общий публичный балансировщик и Ingress. Ingress маршрутизирует OIDC-запросы в Keycloak, затем Keycloak возвращает браузер на зарегистрированный redirect URI приложения. Обмен кода на токены идёт через тот же auth-домен. [Схема входа](../operations/environments.md#отказоустойчивый-production) У пользователя есть Account Console, у администратора — Admin Console. MFA остаётся отдельной возможностью.

Chat Service и Delivery Service проверяют издателя, аудиторию, срок действия и подпись JWT локально по кешированному JWKS. Ключи обновляются с учётом ротации. Для открытого WebSocket отдельно учитываем истечение и отзыв сессии. Права на чат, автора сообщения и будущую организацию хранит и проверяет Chat. После перехода клиентов выводим собственную выдачу токенов.
