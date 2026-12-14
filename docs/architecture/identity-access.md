# Вход, сессии и права

## Сейчас

| Операция | Как реализована |
|---|---|
| Регистрация и вход | `POST /api/users` создаёт пользователя с хешем BCrypt. `POST /api/auth/access_token` проверяет логин и пароль. Оба пути возвращают пару JWT. [UserService](../../backend/chat/src/main/java/com/ssau/chat/service/UserService.java) · [AuthService](../../backend/chat/src/main/java/com/ssau/chat/service/AuthService.java) · [PasswordEncoder](../../backend/chat/src/main/java/com/ssau/chat/security/EncoderConfig.java) |
| HTTP и сессия браузера | Angular хранит пару токенов в `localStorage`, перехватчик добавляет access token к запросам API Chat, кроме входа и регистрации. Выход очищает локальные токены. Серверный endpoint обновления — `POST /api/auth/refresh_token`. При входе неизвестное имя и неверный пароль дают одинаковый 403 с кодом `invalid_credentials`. [AuthService клиента](../../frontend/web/src/app/services/auth.service.ts) · [Перехватчик](../../frontend/web/src/app/services/AuthInterceptor.ts) · [Эндпоинты](../../backend/chat/src/main/java/com/ssau/chat/controller/AuthController.java) |
| WebSocket | HTTP-handshake `/ws/**` открыт в конфигурации Spring Security. STOMP CONNECT передаёт Bearer JWT, перехватчик устанавливает principal. Перехватчик разрешает отправку в `/app/chat` и подписку на очередь вошедшего пользователя. При записи сервер проверяет членство. [HTTP-политика](../../backend/chat/src/main/java/com/ssau/chat/security/SecurityConfig.java) · [STOMP CONNECT](../../backend/chat/src/main/java/com/ssau/chat/security/WsSecurityInterceptor.java) |
| Профиль и администрирование | Пользователь может обновить профиль и удалить свой аккаунт. Удаление чужой учётной записи, список всех чатов и генерация демоданных требуют ADMIN. Генератор доступен в профиле `dev`. [Пользователи](../../backend/chat/src/main/java/com/ssau/chat/controller/UserController.java) · [Чаты](../../backend/chat/src/main/java/com/ssau/chat/controller/ChatController.java) · [Генератор](../../backend/chat/src/main/java/com/ssau/chat/controller/MockController.java) |

**Ошибки HTTP.** [Перехватчик ошибок](../../frontend/web/src/app/services/global-error-handler.interceptor.ts) завершает сессию по HTTP 401 от Chat с [корректным телом](../repositories.md#контракт-http) и кодом `authentication_required`, только если запрос отправлен с текущим токеном. Сеть, 500, неизвестный код, пустые, строковые и HTML-ответы не сбрасывают сессию. При сбое загрузки профиля доступен ручной выход. При выходе запрос профиля отменяется, при повторном входе список чатов загружается заново. Формы входа, регистрации и редактирования чата используют локальную подсказку. В остальных случаях перехватчик показывает одно уведомление.

**Переход с прежнего формата.** Сначала обновить Angular, затем Chat. Старые вкладки перезагрузить, иначе текст ошибки может отобразиться как объект. При откате первым вернуть сервер. Если прежний сервер вернул пустой 403 при истёкшем токене, выйти через кнопку в шапке и войти заново.

**Что учитывать при изменении доступа.** Текущий генератор выставляет обоим JWT одинаковый тип, сроки рассчитывает в секундах. Переименовать чат может любой вошедший пользователь. Описание и удаление доступны создателю с действующим членством. В группу приглашает участник, исключает создатель. Список на исключение с ID создателя отклоняется целиком. Изменять и удалять сообщение может его автор в указанном чате при действующем членстве. [JWT](../../backend/chat/src/main/java/com/ssau/chat/security/service/JwtService.java) · [ChatService](../../backend/chat/src/main/java/com/ssau/chat/service/ChatService.java) · [MessageService](../../backend/chat/src/main/java/com/ssau/chat/service/MessageService.java)

### Контракт локального Keycloak

На [стенде AUTH-01](../operations/local.md#keycloak-в-k3d) работает отдельный [realm vtelegramme](../../deploy/chart/vtelegramme-realm.json). Браузерный тест использует публичный клиент `chat-web` с Authorization Code и обязательным PKCE S256. Допустимы только origin `http://localhost:8081` и адрес возврата после входа и выхода `http://localhost:8081/`. В токене есть `sub`, идентификатор сессии `sid`, срок действия `exp` и аудитории `chat-api` и `delivery-api`. Роль `chat-user` выдаётся при регистрации. Роль `chat-admin` назначается отдельно и не даёт прав управления Keycloak. Обе читаются из `realm_access.roles`.

| Параметр для AUTH-02 и DEL-01 | Значение в local |
|---|---|
| Ожидаемый `iss` в браузере и обоих сервисах | `https://auth.localhost:8443/realms/vtelegramme` |
| Discovery внутри namespace | `http://chat-keycloak:8080/realms/vtelegramme/.well-known/openid-configuration` |
| Внутренний `jwks_uri` | `http://chat-keycloak:8080/realms/vtelegramme/protocol/openid-connect/certs` |

В pod задавайте адрес JWKS явно вместе с публичным issuer. Имя `auth.localhost` разрешается в loopback самого pod. Внутренний HTTP допустим только в локальном k3d. Выход из выбранной сессии запрещает её дальнейший refresh. Подписанный access token может оставаться пригодным до `exp`. Отзыв активного WSS относится к AUTH-03.

## План

[AUTH-02](../backlog/identity/AUTH-02.md) отделяет профиль от principal Spring Security. Транспорт передаёт прикладному коду внутренний ID и необходимые права. В сервисах исключаем работу с HTTP-заголовками и servlet-объектами.

Стартуем с пустой БД. Keycloak отвечает за регистрацию, вход, смену логина, почты и пароля, выдачу токенов и управление сессиями. Angular использует OpenID Connect Authorization Code с PKCE. Браузер открывает `auth.example` через общий публичный балансировщик и Ingress. Ingress маршрутизирует OIDC-запросы в Keycloak, затем Keycloak возвращает браузер на зарегистрированный redirect URI приложения. Обмен кода на токены идёт через тот же auth-домен. [Схема входа](../operations/environments.md#отказоустойчивый-production) У пользователя есть Account Console, у администратора — Admin Console. MFA остаётся отдельной возможностью.

При первом входе Chat создаёт внутренний `user_id` и связывает его с уникальной парой `(iss, sub)`. Смена логина сохраняет связь с чатами. При удалении аккаунта согласуем состояние в Keycloak и Chat. Chat Service и Delivery Service проверяют издателя, аудиторию, срок действия и подпись JWT локально по кешированному JWKS. Ключи обновляются с учётом ротации. Для открытого WebSocket отдельно учитываем истечение и отзыв сессии. Права на чат, автора сообщения и будущую организацию хранит и проверяет Chat. После перехода клиентов выводим собственную выдачу токенов.
