# Wandering Table — API для Android-клиента (Kotlin)

Документация по взаимодействию мобильного приложения с backend-сервером Wandering Table.
Актуальна по исходному коду сервера в `src/main/kotlin/ru/gohasoft/wanderingtable`.

## Базовые сведения

- **Base URL (dev):** `http://<host>:8050`
  - Порт задан в `application.properties` (`server.port=8050`), context-path отсутствует.
  - Для эмулятора Android — `http://10.0.2.2:8050`, для физического устройства — IP машины с сервером.
- **Формат данных:** JSON (`Content-Type: application/json`).
- **Аутентификация:** JWT, заголовок `Authorization: Bearer <accessToken>`.
- **CSRF:** отключён.
- **Публичные маршруты (без токена):** `GET /`, всё под `/auth/**`, `GET /notes`, `GET /notes/{id}/image`.
  Остальные требуют валидный access-токен.
- **Формат ошибок единый** для всех эндпоинтов — см. раздел 8.

### Роли

Пользователь имеет **набор** ролей (не одну).

| Роль | Что даёт |
|---|---|
| `PLAYER` | Базовая, выдаётся при регистрации. Создание заявок на партию, вступление в события. Снять её нельзя. |
| `NEWS_CREATOR` | Публикация новостей. |
| `GAME_CREATOR` | Добавление настолок в справочник. |
| `TOURNAMENT_CREATOR` | Создание турниров, чемпионатов и лиг. |
| `CLUB_MANAGER` | Заведующий клуба. Выдаёт роли, управляет событиями, может удалять новости, создавать и публиковать свои документы Remote UI. |

Роли выдаёт только `CLUB_MANAGER` через `PATCH /users/{id}/roles`. Попытка выдать роль себе
обычным игроком возвращает **403**. Снятие роли действует немедленно — сервер читает роли
из БД на каждый запрос, ждать истечения access-токена не нужно.

### Постраничные ответы

Все списочные эндпоинты принимают `?page=0&size=20&sort=field,DESC` и возвращают:

```json
{
  "content": [ /* элементы */ ],
  "page": 0,
  "size": 20,
  "totalElements": 42,
  "totalPages": 3
}
```

---

## 1. Аутентификация

### 1.1 Регистрация — `POST /auth/register`

```json
{ "name": "Иван", "email": "user@example.com", "password": "Password1" }
```

Валидация:
- `name` — не пустое, до 64 символов.
- `email` — валидный адрес. **Пробелы по краям не обрезаются, а считаются ошибкой** (400).
  Регистр приводится к нижнему, поэтому `Ivan@Example.COM` и `ivan@example.com` — один и тот же пользователь.
- `password` — минимум 8 символов, хотя бы одна строчная, одна заглавная и одна цифра.

Ответ **200 OK** (токены не выдаются, нужен отдельный `/auth/login`):

```json
{ "id": "9f1c…", "name": "Иван", "email": "user@example.com", "roles": ["PLAYER"] }
```

Ошибки: **409** — email занят; **400** — валидация; **429** — превышен лимит регистраций с одного IP
(по умолчанию 5 в минуту).

### 1.2 Логин — `POST /auth/login`

```json
{ "email": "user@example.com", "password": "Password1" }
```

Ответ **200 OK**:

```json
{ "accessToken": "eyJhbGciOiJIUzI1NiIs…", "refreshToken": "eyJhbGciOiJIUzI1NiIs…" }
```

Ошибка: **401** при неверном email или пароле (единое сообщение, без подсказки, что именно неверно).

### 1.3 Обновление токенов — `POST /auth/refresh`

```json
{ "refreshToken": "…" }
```

Ответ — та же структура, что у логина.

**Refresh-токен одноразовый.** При обмене старый удаляется на сервере; клиент обязан сохранить
новый. Повторное использование израсходованного токена — **401**. При одновременных попытках
обменять один токен успех получит ровно один запрос, остальные — 401.

Вход с нескольких устройств поддерживается: у каждого своя независимая сессия, вход на планшете
не завершает сессию на телефоне.

### 1.4 Выход — `POST /auth/logout`

```json
{ "refreshToken": "…" }
```

Ответ **204 No Content**. Идемпотентен: повторный вызов также 204.

### 1.5 Запрос кода сброса пароля — `POST /auth/forgot-password`

```json
{ "email": "user@example.com" }
```

Ответ **204 No Content** — **всегда**, в том числе для незарегистрированного адреса. По коду ответа
нельзя выяснить, есть ли такой аккаунт, поэтому экран должен показывать одно и то же сообщение
в обоих случаях.

Сервер отправляет на почту **шестизначный код**, действующий 15 минут. Новый запрос отменяет
предыдущий код: живым остаётся ровно один.

Ошибки: **400** — некорректный email; **429** — превышен лимит (по умолчанию 10 запросов
за 15 минут, отдельное окно на IP и на email).

### 1.6 Обмен кода на resetToken — `POST /auth/verify-reset-code`

```json
{ "email": "user@example.com", "code": "123456" }
```

Ответ **200 OK**:

```json
{ "resetToken": "sT9_kQ…" }
```

`resetToken` — непрозрачная строка, действует 10 минут и расходуется один раз.

Код расходуется при первой же проверке, независимо от результата: после неудачной попытки нужен
новый код через `/auth/forgot-password`.

Ошибки: **400** — код не из шести цифр; **401** — код неверный, просроченный или уже использован
(единое сообщение, без подсказки, что именно не так); **429** — превышен лимит.

### 1.7 Установка нового пароля — `POST /auth/reset-password`

```json
{ "resetToken": "sT9_kQ…", "newPassword": "Password1" }
```

Ответ **204 No Content**.

Требования к `newPassword` те же, что при регистрации: минимум 8 символов, хотя бы одна строчная,
одна заглавная и одна цифра.

**После успешной смены пароля все refresh-токены пользователя отзываются** — все устройства
разлогиниваются. Клиент должен вернуть пользователя на экран входа, а не пытаться обновить сессию.

Ошибки: **400** — пароль не проходит правила; **401** — `resetToken` неверный, просроченный
или уже использован.

### Время жизни токенов

| Токен | TTL |
|---|---|
| Access | 15 минут |
| Refresh | 30 дней |

Стратегия клиента: при 401 на защищённом эндпоинте один раз попробовать `/auth/refresh`
и повторить запрос; если refresh тоже вернул 401 — считать сессию истёкшей и разлогинить.

---

## 2. Профиль и статистика

### 2.1 Свой профиль — `GET /users/me`

Профиль и статистика одним запросом:

```json
{
  "user": { "id": "9f1c…", "name": "Иван", "email": "user@example.com", "roles": ["PLAYER", "NEWS_CREATOR"] },
  "avatarBase64": null,
  "stats": {
    "userId": "9f1c…",
    "gamesPlayed": 12,
    "wins": 7,
    "draws": 1,
    "losses": 4,
    "favoriteGames": [
      { "gameId": "a1…", "name": "Каркассон", "playedCount": 5 }
    ]
  }
}
```

`favoriteGames` — топ-5 игр по числу сыгранных партий, в порядке убывания. Считается запросом
на момент чтения, включает и клубные, и турнирные партии.

### 2.2 Смена имени — `PATCH /users/me`

```json
{ "name": "Новое имя" }
```

Ответ — объект пользователя (как `user` выше). Пустое имя — **400**.

### 2.3 Статистика любого игрока — `GET /users/{id}/stats`

Тот же объект, что `stats` в профиле.

### 2.4 История партий — `GET /users/{id}/games`

Постраничный список партий (`GameEvent`), в которых игрок участвовал: и `REGULAR_GAME`,
и `TOURNAMENT_GAME`. Сортировка по умолчанию — `startsAt,DESC`, затем `id,DESC`.
Необязательный параметр `status` фильтрует партии до пагинации и подсчёта
`totalElements` и `totalPages`. Без него возвращаются партии во всех статусах.
Для истории завершённых игр используйте `GET /users/{id}/games?status=FINISHED&page=0&size=20`.
Элементы — объекты события (раздел 5.1).

### 2.5 Поиск участника по email — `GET /users?email=user@example.com`

Только `CLUB_MANAGER`. Превращает адрес в идентификатор — без него нечем вызвать 2.6,
который принимает id.

Ответ — объект пользователя (как `user` в 2.1), **вместе с ролями**:

```json
{ "id": "9f1c…", "name": "Иван", "email": "user@example.com", "roles": ["PLAYER", "NEWS_CREATOR"] }
```

Роли отдаются намеренно: 2.6 заменяет набор целиком, поэтому чтобы *добавить* роль, клиент
обязан сначала прочитать текущие и отправить объединение — иначе остальные роли будут стёрты.

Email нормализуется так же, как при регистрации и логине (`trim` + нижний регистр), так что
регистр и пробелы в запросе значения не имеют.

Ошибки: **403** — вызывающий не заведующий; **404** — такого адреса в клубе нет.

### 2.6 Изменение ролей — `PATCH /users/{id}/roles`

Только `CLUB_MANAGER`.

```json
{ "roles": ["NEWS_CREATOR", "TOURNAMENT_CREATOR"] }
```

**Это замена, а не добавление:** переданный набор становится новым целиком. Чтобы выдать роль,
не сняв остальные, прочитайте текущие через 2.5 (или 2.1 для себя) и пришлите объединение.

Ответ — объект пользователя. `PLAYER` добавляется автоматически, даже если не передан.

Заведующий может менять роли и себе — это штатный способ выдать себе `GAME_CREATOR` или
`NEWS_CREATOR`. Иерархии ролей нет: `CLUB_MANAGER` сам по себе не даёт прав на создание игр
или новостей.

Ошибки: **403** — вызывающий не заведующий; **400** — неизвестное имя роли;
**409** — попытка снять `CLUB_MANAGER` с себя или с последнего заведующего клуба.

### 2.7 Загрузка или замена аватара — `PATCH /users/me/avatar`

```json
{ "imageBase64": "<JPEG в Base64 без префикса data:>" }
```

Ответ **200** — профиль как в 2.1. Поле `avatarBase64` содержит JPEG в Base64 или
`null`, если фото ещё нет. Изображение получает только владелец профиля.
Ошибки: **400** — некорректный JPEG или сторона больше 512 пикселей,
**413** — больше 256 КиБ после декодирования Base64.

### 2.8 Смена пароля — `PATCH /users/me/password`

```json
{ "currentPassword": "Password1", "newPassword": "NewPassword2" }
```

Ответ **204**. Требуется повторный вход. Сервер удаляет refresh-токены, коды и токены
сброса пароля и привязки устройств. Уже выданные access-токены действуют до конца своего срока.
Ошибки: **403** — неверный текущий пароль, **400** — новый совпадает со старым,
не соответствует правилам регистрации или длиннее 72 байт UTF-8.

### 2.9 Удаление своего аккаунта — `DELETE /users/me`

Без тела. Клиент запрашивает подтверждение перед отправкой. Ответ **204**.
Удаляются аккаунт, фото, привязки устройств и токены. Открытые заявки игрока на
обычные партии отменяются, его места в чужих запланированных обычных партиях освобождаются.
История игр и новости клуба сохраняются. **409** — последнему заведующему
нужно сначала назначить другого заведующего. После успеха клиент очищает сессию
и локальный кэш и возвращает пользователя на экран входа.

---

## 3. Устройства для push-уведомлений (Firebase)

### 3.1 Привязка — `PUT /users/me/devices`

```json
{ "fcmToken": "fcm-registration-token", "platform": "ANDROID" }
```

`platform`: `ANDROID` | `IOS` | `WEB`.

Ответ **200 OK**:

```json
{ "id": "d1…", "platform": "ANDROID", "updatedAt": "2026-07-30T10:15:30Z" }
```

Сам токен в ответе не возвращается — это учётные данные устройства.

Операция идемпотентна: повторная привязка того же токена обновляет запись. Если токен ранее
принадлежал другому пользователю (переустановка приложения, смена владельца устройства),
привязка переходит к текущему — старый пользователь перестаёт получать уведомления на это устройство.

Клиенту следует вызывать этот эндпоинт после логина и при каждом обновлении FCM-токена.

### 3.2 Отвязка — `DELETE /users/me/devices`

Тело: `{ "fcmToken": "…" }`. Ответ **204**. Вызывать при логауте.

### 3.3 Свои устройства — `GET /users/me/devices`

Массив объектов из 3.1.

### 3.4 Push о новом событии

После создания открытой заявки на игру (`REGULAR_GAME`) или события турнира
(`SINGLE_TOURNAMENT`, `CHAMPIONSHIP`, `LEAGUE`) сервер отправляет data-only FCM всем
зарегистрированным устройствам клуба, кроме устройств создателя. В `data` передаются:

| Ключ | Значение |
|---|---|
| `type` | `GENERAL` — категория уведомления для текущего Android-клиента |
| `eventType` | Тип созданного события (`REGULAR_GAME`, `SINGLE_TOURNAMENT`, `CHAMPIONSHIP` или `LEAGUE`) |
| `eventId` | Идентификатор события |
| `gameId`, `gameName` | Идентификатор и название игры для `REGULAR_GAME` |
| `title_en`, `body_en` | Английский заголовок и текст |
| `title_ru`, `body_ru` | Русский заголовок и текст |

Клиент выбирает заголовок и текст по локали устройства. Серверная отправка включается
переменной `APP_FIREBASE_PUSH_ENABLED=true`; Firebase Admin использует Application Default
Credentials. В Docker Compose каталог хоста `FIREBASE_SECRETS_DIR` монтируется read-only в
`/run/secrets`, а `GOOGLE_APPLICATION_CREDENTIALS` указывает на
`/run/secrets/firebase-service-account.json`. Для `bootRun` укажите в `GOOGLE_APPLICATION_CREDENTIALS`
путь к service account файлу на хосте.


### 3.5 Новости и найденные оппоненты

После первой публикации новости сервер отправляет `type=NEWS` всем устройствам,
кроме устройств автора. Payload содержит `noteId`, `title_en`, `body_en`,
`title_ru`, `body_ru`. Текст пуша — заголовок записи. Редактирование новости
повторный пуш не создаёт.

Успешное присоединение игрока к обычной партии создаёт `type=OPPONENT_FOUND`
для её организатора и остальных участников, кроме присоединившегося игрока.
Payload содержит `eventId`, `eventType=REGULAR_GAME`, `gameId` и локализованные
заголовок и текст. Повторный отклонённый join пуш не создаёт.

Оба вида уведомлений отправляются после успешного коммита транзакции. Создание
заявки по-прежнему использует `GENERAL`, `gameId` и `gameName` из раздела 3.4,
чтобы Android выбрал динамический канал соответствующей игры.

### 3.6 Напоминания о партии

Напоминание `type=SESSION_REMINDER` отправляется участникам обычной партии
накануне её начала в **12:00 по часовому поясу клуба**. По умолчанию используется
`Europe/Moscow`, свойство `app.push.reminders.zone`. Планировщик проверяет
наступившие сроки раз в минуту (`app.push.reminders.interval-ms=60000`) и работает
при включённой отправке Firebase.

Payload содержит `eventId`, `eventType=REGULAR_GAME`, `gameId`, `startsAt`
(ISO 8601 UTC) и локализованные `title_en`, `body_en`, `title_ru`, `body_ru`.
Напоминание отправляется только пока партия имеет статус `PLANNED` и ещё не началась.

Таблица `game_reminder_deliveries` хранит отправку по сочетанию партии, участника
и времени начала. Повторная проверка, перезапуск и несколько экземпляров сервера
не повторяют успешно завершённую отправку. После временного сбоя FCM отправка
повторяется на следующей проверке. Если сервер был выключен в 12:00, участник
присоединился позже или позднее привязал устройство, напоминание догоняется до
начала партии. FCM TTL напоминания ограничен временем начала партии.

---

## 4. Справочник игр

`Game` — это настольная игра как таковая («Каркассон»), а не партия.

### 4.1 Создание — `POST /games`

Требует роль `GAME_CREATOR`.

```json
{
  "name": "Каркассон",
  "description": "Про черепицу и рыцарей",
  "minPlayers": 2,
  "maxPlayers": 5,
  "resultType": "POINTS"
}
```

`resultType` определяет, какие результаты принимаются у партий по этой игре:

| Значение | Что присылать при завершении партии |
|---|---|
| `WIN_LOSS` | `outcome`: `WIN` \| `LOSS` \| `DRAW` |
| `POINTS` | `score` (целое, может быть отрицательным) |
| `PLACEMENT` | `place` (целое ≥ 1) |

Ответ **200 OK**:

```json
{
  "id": "a1…", "name": "Каркассон", "description": "…",
  "minPlayers": 2, "maxPlayers": 5, "resultType": "POINTS",
  "creatorId": "9f1c…", "createdAt": "2026-07-30T10:15:30Z"
}
```

Ошибки: **403** без роли; **409** — игра с таким названием уже есть; **400** — `maxPlayers < minPlayers`
или неизвестный `resultType`.

### 4.2 Список и поиск — `GET /games?name=карк&page=0&size=20`

Постраничный список. `name` — необязательный фильтр по подстроке без учёта регистра.

### 4.3 Одна игра — `GET /games/{id}` → объект из 4.1, либо **404**.

---

## 5. События клуба

Все события — наследники одной сущности, поэтому у них общий формат ответа с полем `type`
и общие операции вступления, старта и отмены.

| `type` | Что это |
|---|---|
| `REGULAR_GAME` | Обычная клубная партия (заявка «собираю игру») |
| `TOURNAMENT_GAME` | Партия внутри турнира, чемпионата или лиги |
| `SINGLE_TOURNAMENT` | Турнир на один-два дня |
| `CHAMPIONSHIP` | Длительный турнир с выбыванием |
| `LEAGUE` | Длительное мероприятие на набор очков |

### 5.1 Объект события

```json
{
  "id": "e1…",
  "type": "REGULAR_GAME",
  "title": "Партия в субботу",
  "description": "Собираемся в клубе",
  "gameId": "a1…",
  "creatorId": "9f1c…",
  "status": "PLANNED",
  "minParticipants": 2,
  "maxParticipants": 4,
  "participantsCount": 2,
  "createdAt": "2026-07-30T10:15:30Z",
  "startsAt": "2026-08-01T18:00:00Z",
  "durationMinutes": 90,
  "participants": ["9f1c…", "7b2d…"]
}
```

- `status`: `PLANNED` → `IN_PROGRESS` → `FINISHED`, либо `CANCELLED`.
- `startsAt` / `durationMinutes` заполнены только у партий (`REGULAR_GAME`, `TOURNAMENT_GAME`).
- `participants` присутствует только при запросе одного события (`GET /events/{id}`),
  в списках — `null`.

### 5.2 Создание заявки на партию — `POST /events/regular-games`

Необязательное поле `tableIds` — список уникальных ID столов (по умолчанию пустой).
Доступно также при создании турнира и партии лиги. Бронирование всех столов атомарно
с публикацией на [startsAt, startsAt + durationMinutes), по умолчанию 90 минут.
Турнир занимает интервал до endsAt или конца сезона, без окончания — бессрочно.
Соседние интервалы разрешены. При конфликте — 409,
обновить выбор. Создание и деталка возвращают текущие `tables` внутри события.
`tableNumber` доступен только для чтения старых записей.

**Столы клуба** (нужен токен). `GET /tables?freeOnly=true` — свободные, `GET /tables` — все.
Параметры startsAt и endsAt — ISO 8601 (UTC), по умолчанию от текущего момента без ограничения.
Поля: id, name, description, canDelete и reservations. Каждая бронь содержит id, eventId,
eventTitle, maintenance, startsAt и endsAt (null для бессрочной). Окончание не включается.
Досрочное завершение или отмена освобождает оставшееся время.
Операции ниже требуют CLUB_MANAGER:

- `POST /tables` — name (1–100 символов), description (до 1000).
- `POST /tables/{id}/maintenance` — занять свободный стол служебным событием «На техобслуживании».
  Тело — startsAt (по умолчанию сейчас), endsAt (по умолчанию бессрочно).
- `POST /tables/{id}/release` — reservationId, expectedEventId текущей брони и confirmed (true только после
  подтверждения для реального события). Несовпадение или отсутствие подтверждения — 409.
- `DELETE /tables/{id}` — удалить свободный стол (204), занятый — 409.

В `GET /events/{id}` помимо ID участников возвращается `members` (организатор и участники).
Поля элемента — `id`, `name`, общее число побед `wins`, победы и завершённые партии
по данной игре `gameWins` и `gamePlays`. При нуле партий процент побед не определён.

Требует базовую роль `PLAYER` (есть у всех). Это и есть «запрос оппонента».

```json
{
  "gameId": "a1…",
  "title": "Партия в субботу",
  "description": "Собираемся в клубе",
  "startsAt": "2026-08-01T18:00:00Z",
  "durationMinutes": 90,
  "minParticipants": 2,
  "maxParticipants": 4
}
```

Создатель автоматически становится первым участником (`participantsCount: 1`).

Ошибки: **404** — игры с таким `gameId` нет; **400** — границы участников не укладываются
в лимиты игры из справочника (например, 12 человек в игру на 2–5).

### 5.3 Расписание клуба — `GET /events`

Постраничный список **всех** типов событий. Фильтры: `status`, `gameId`.

### 5.4 Одно событие — `GET /events/{id}`

Объект из 5.1 вместе со списком `participants`. **404**, если события нет.

У каждого элемента `members` есть флаг `hasAvatar`. Если он равен `true`, фото загружается
отдельным запросом `GET /events/{id}/members/{userId}/avatar` с токеном авторизации.
Ответ **200** содержит `image/jpeg`. Сервер возвращает **401** без авторизации и **404**,
если события или фото нет либо пользователь не входит в число организатора и участников.
При отсутствии флага или ошибке загрузки клиент показывает инициалы.

### 5.5 Вступление — `POST /events/{id}/join`

Тело не требуется. Ответ — обновлённый объект события.

Ошибки: **409** — мест нет, событие уже началось (кроме самой лиги до конца сезона), или вы уже участник; **404** — события нет.

Сервер гарантирует, что число участников никогда не превысит `maxParticipants`, даже при
одновременных запросах, и что двойное нажатие кнопки не создаст двух участий.

### 5.6 Выход — `DELETE /events/{id}/leave`

Ответ **204**. Освобождает место.

Ошибки: **409** — событие уже началось, либо вы его создатель (создателю нужно отменить событие);
**404** — вы не участник.

### 5.7 Старт — `POST /events/{id}/start`

Только создатель или `CLUB_MANAGER`. Переводит `PLANNED` → `IN_PROGRESS`.

Ошибки: **403** — не ваше событие; **409** — участников меньше `minParticipants`, либо
событие уже не в `PLANNED`.

### 5.8 Завершение партии — `POST /events/{id}/finish`

Только создатель или `CLUB_MANAGER`. Событие должно быть в `IN_PROGRESS`.

```json
{
  "results": [
    { "userId": "9f1c…", "score": 42 },
    { "userId": "7b2d…", "score": 17 }
  ]
}
```

Состав `results` обязан **точно совпадать** со составом участников: ни пропусков, ни лишних людей,
ни дубликатов. Набор полей определяется `resultType` игры (таблица в 4.1); лишние поля отклоняются.

**Исход не присылается клиентом для `POINTS` и `PLACEMENT` — его вычисляет сервер:**
по очкам победителем становится набравший максимум (при равенстве максимума — `DRAW` у всех),
по местам победа у первого места (при разделённом первом месте — `DRAW`).

Ответ **200 OK**:

```json
{
  "event": { /* объект события, status: FINISHED */ },
  "results": [
    { "userId": "9f1c…", "resultType": "POINTS", "outcome": "WIN",  "score": 42, "place": null },
    { "userId": "7b2d…", "resultType": "POINTS", "outcome": "LOSS", "score": 17, "place": null }
  ]
}
```

Ошибки: **403** — не ваше событие; **409** — событие не в `IN_PROGRESS` или уже завершено
(повторное завершение статистику не удваивает); **400** — состав или набор полей результатов неверен.

### 5.9 Результаты партии — `GET /events/{id}/results`

Массив объектов результата из 5.8.

### 5.10 Отмена — `DELETE /events/{id}`

Только создатель или `CLUB_MANAGER`. Возвращает объект события со `status: CANCELLED`;
запись остаётся в истории и продолжает отдаваться по `GET /events/{id}`.

Ошибка **409**, если событие уже завершено или отменено.

---

## 6. Турниры, чемпионаты и лиги

### 6.1 Создание — `POST /events/tournaments`

Требует роль `TOURNAMENT_CREATOR`.

```json
{
  "kind": "SINGLE",
  "gameId": "a1…",
  "title": "Турнир клуба",
  "description": "Описание",
  "startsAt": "2026-08-10T10:00:00Z",
  "endsAt": "2026-08-11T20:00:00Z",
  "entryFee": "500.00",
  "expectedSkillLevel": "INTERMEDIATE",
  "minParticipants": 2,
  "maxParticipants": 8,
  "bracketStrategy": "ROUND_ROBIN",
  "eliminationStrategy": "LOSER_ELIMINATION",
  "scoringStrategy": "PROGRESSIVE",
  "seasonStart": null,
  "seasonEnd": null
}
```

- `kind`: `SINGLE` | `CHAMPIONSHIP` | `LEAGUE`.
- `expectedSkillLevel`: `BEGINNER` | `INTERMEDIATE` | `ADVANCED` | `PRO`.
- Поля стратегий необязательны, значения по умолчанию показаны выше.
- `bracketStrategy` применяется к `SINGLE` и `CHAMPIONSHIP`, `eliminationStrategy` — только
  к `CHAMPIONSHIP`, `scoringStrategy` / `seasonStart` / `seasonEnd` — только к `LEAGUE`.

Ответ **200 OK**:

```json
{
  "event": { /* объект события, type: SINGLE_TOURNAMENT */ },
  "startsAt": "2026-08-10T10:00:00Z",
  "endsAt": "2026-08-11T20:00:00Z",
  "entryFee": 500.00,
  "expectedSkillLevel": "INTERMEDIATE",
  "bracketStrategy": "ROUND_ROBIN",
  "eliminationStrategy": null,
  "currentRound": null,
  "scoringStrategy": null,
  "seasonStart": null,
  "seasonEnd": null
}
```

Ошибки: **403** без роли; **404** — нет игры; **400** — `maxParticipants < minParticipants`
или `endsAt` раньше `startsAt`.

### 6.2 Список — `GET /events/tournaments?status=PLANNED&gameId=a1…`

Постраничный список объектов из 6.1. Сортировка по умолчанию — `startsAt,ASC`.

Для списка лиг используйте `GET /events/tournaments/leagues`. Параметры `status`, `gameId`,
`mine` и `active` применяются до пагинации. Для поля «Лига» в форме «Найти оппонента»
запрашивайте `?mine=true&active=true` со всеми страницами. Активная лига уже запущена,
находится в границах сезона и может быть заполнена. При выборе используйте `event.id`,
`event.title` и `event.gameId`. Если список пуст, скрывайте поле.

### 6.3 Одно турнирное событие — `GET /events/tournaments/{id}`

Объект из 6.1; внутри `event` заполнен `participants`.

### 6.4 Вступление в турнир

Отдельного эндпоинта нет — используйте общий `POST /events/{id}/join` (5.5), передав id турнира.
Так же работают `DELETE /events/{id}/leave`, `POST /events/{id}/start` и `DELETE /events/{id}`.

### 6.5 Генерация сетки — `POST /events/tournaments/{id}/bracket`

Только создатель или `CLUB_MANAGER`. Применимо к `SINGLE` и `CHAMPIONSHIP`.

Создаёт партии (`TOURNAMENT_GAME`) по стратегии турнира и сразу расставляет в них участников.
Круговая система (`ROUND_ROBIN`) даёт `n·(n−1)/2` партий; внутри одного раунда пары не пересекаются.

Ответ **200 OK** — массив объектов событий (созданные партии).

Дальше каждая партия живёт обычным циклом: `POST /events/{gameId}/start`,
затем `POST /events/{gameId}/finish` с результатами (5.8).

Ошибки: **403** — не ваше событие; **409** — сетка уже сгенерирована, участников меньше
`minParticipants`, или это лига (у лиги сетки нет); **400** — игра не рассчитана на двух игроков,
а круговая сетка ставит пары.

### 6.6 Партии турнира — `GET /events/tournaments/{id}/games`

Массив объектов событий, отсортированный по раунду.

### 6.7 Лига и открытая заявка

Настройки для `POST /events/tournaments` с `kind=LEAGUE` возвращаются и при чтении лиги.

| Поле | Правило |
|---|---|
| `startsAt`, `endsAt` | Начало включительно, конец исключительно. Если переданы `seasonStart`, `seasonEnd`, они должны совпадать с датами события. Конец обязателен, допустимо передать только `seasonEnd` вместо `endsAt` |
| `organizerPlays` | По умолчанию true. При false организатор не занимает место |
| `scoringStrategy` | PROGRESSIVE по умолчанию, либо CLASSIC |
| `weeklyGameLimit` | Положительное число зачётных партий на игрока за неделю или null |
| `opponentGameLimit` | Положительное число встреч каждой пары за сезон или null |
| `minGamesForPrize` | Положительный минимум зачётных партий для призов или null |
| `resultConfirmation` | Единственный режим NONE, сразу после finish |
| `tableIds` | Для самой лиги только пустой список |

Создатель или менеджер запускает сезон вручную после начала при наборе минимума.
Участники вступают до конца сезона даже после запуска. Новые старты и запись прекращаются
сразу при наступлении срока. Проверка завершения идёт раз в минуту. Заявки без старта
отменяются. Для начатых партий даётся ещё 24 часа на `finish`. В этот период статус
может оставаться IN_PROGRESS, но `active=true` уже исключает лигу. Затем несыгранные
партии отменяются, лига переходит в FINISHED. Отмена лиги немедленно отменяет все её
незавершённые партии и освобождает брони.

**Завершить Лигу досрочно** — `POST /events/tournaments/{id}/finish` без тела.
Создатель или менеджер клуба может подтвердить немедленное подведение итогов
для IN_PROGRESS, в том числе в течение дополнительных 24 часов. Сервер возвращает
200 и `TournamentResponse` со статусом FINISHED. Срок сезона сокращается до времени
завершения, если он ещё не истёк. Все незавершённые партии отменяются, столы освобождаются.
После этого внести результаты нельзя. Покажите подтверждение до отправки.
Итоговые места берите из `GET /events/tournaments/{id}/standings`. Поле `rank`
задаёт общее место, `prizeRank` — место среди допущенных к призам с учётом
минимума зачётных партий. При равенстве очков место общее. Ответы об ошибке —
403 при отсутствии прав, 404 для неизвестной лиги или ID другого типа, 409 для
незапущенной, завершённой или отменённой лиги. Для отмены без призов остаётся
`DELETE /events/{id}`.

Участник активной лиги публикует заявку через `POST /events/tournaments/{id}/games`.

```json
{
  "maxParticipants": 4,
  "description": "Ищем игроков",
  "startsAt": "2027-01-12T19:00:00Z",
  "durationMinutes": 90,
  "tableIds": []
}
```

Ответ 200 — TOURNAMENT_GAME с одним участником, автором. Игру задаёт лига, минимум
равен большему из 2 и минимума игры. Вместимость включает автора и не превышает
максимум игры и лиги. Старое поле `participantIds` запрещено. Столы бронируются
для этой партии. Остальные участники записываются через `POST /events/{gameId}/join`
по ID события партии. Выход, старт, отмена и завершение работают как у обычной партии.

- 400 — неверные даты, формат, границы или настройки.
- 403 `LEAGUE_MEMBERSHIP_REQUIRED` — сначала нужно вступить в лигу.
- 409 `LEAGUE_NOT_STARTED`, `LEAGUE_CLOSED`, `LEAGUE_OPPONENT_LIMIT` — причины
  в массиве ошибок. Повторные встречи проверяются при записи и ещё раз при старте
  для всех пар. Не каждый конфликт означает занятую бронь.

### 6.8 Таблица и детализация

`GET /events/tournaments/{id}/standings` возвращает всех участников, в том числе без партий.
Для имён используйте `members` из `GET /events/{id}`.

```json
[
  { "userId": "9f1c…", "points": 12, "level": 2, "rank": 1, "prizeRank": 1,
    "gamesPlayed": 2, "countedGames": 2, "weeklyGamesUsed": 2,
    "pointsToNextLevel": 8, "winPoints": 5, "eligibleForPrize": true }
]
```

Равные очки дают одно место. Без партий место null. Призовое место считается отдельно
среди выполнивших минимум (хотя бы одна зачётная партия), до FINISHED оно предварительное.
За ничью +1, за поражение 0. Победа в PROGRESSIVE приносит 6/5/4/3/2 при порогах
0/10/20/30/40. В CLASSIC победа всегда даёт 3, уровень и порог null. Старые лиги
LEVEL_WEIGHTED сохраняют прежнюю шкалу от 5 до 1. Формат исхода задаёт настолка.

Неделя начинается в понедельник в 00:00 по времени клуба (`app.league.zone`, по умолчанию
часовой пояс напоминаний). Фактический старт резервирует недельный лимит и встречи всех
пар. При отмене резервы снимаются. Зачётное поражение расходует лимит. При исчерпании
лимита только для этого игрока партия проходит вне зачёта, но учитывается как встреча.

Расписание, история профиля, список и детали партий содержат `leagueId`, `leagueTitle`
и `leagueResults` для партий лиги. В деталях запланированной партии `weeklyLimitReached`
предупреждает текущего пользователя. После старта `leagueResults` содержит резерв по
каждому игроку, после завершения — неизменяемые начисления. Для своей строки ищите
`userId`. При `counted=false` причина `WEEKLY_LIMIT`. Счёт или место в настолке
доступны через `GET /events/{gameId}/results`.

### 6.9 Выбывание в чемпионате — `GET /events/tournaments/{id}/elimination`

```json
[
  { "userId": "9f1c…", "eliminatedAtRound": null, "stillIn": true },
  { "userId": "7b2d…", "eliminatedAtRound": 1,    "stillIn": false }
]
```

Заполняется автоматически при завершении партий чемпионата: по правилу `LOSER_ELIMINATION`
выбывает проигравший, ничья не выбивает никого.

Ошибка **400**, если событие не чемпионат.

---

## 7. Новости клуба

### 7.1 Лента — `GET /notes?page=0&size=20`

**Публичный** эндпоинт, токен не нужен. Постраничный список всех новостей,
по умолчанию сортировка `createdAt,DESC`.

```json
{
  "content": [
    {
      "id": "n1…",
      "title": "Турнир в субботу",
      "content": "Ждём всех",
      "createdAt": "2026-07-30T10:15:30Z",
      "ownerId": "9f1c…",
      "imageUrl": "notes/n1…/image?v=b6b0…",
      "cardDocumentId": "club-card",
      "detailDocumentId": "club-card-detail"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1
}
```

Необязательные поля `cardDocumentId` и `detailDocumentId` указывают на разные опубликованные компоненты Remote UI (§13) для ленты и полного экрана соответственно. Если документа нет или плеер не смог его открыть, покажите нативную вёрстку соответствующей части.
В `POST /notes` передайте `detailDocumentId` для привязки деталки или `removeDetail: true` для отвязки. Пропущенные поля привязки сохраняют прежние значения.
Сам документ доступен только с токеном. Его запрашивают по `GET /remote-ui/{id}` с языком и темой.
Это готовая карточка без подстановки полей новости. Нажатие открывает обычную новость.
При отсутствии ссылки, ошибке загрузки или несовместимом документе используйте заголовок,
текст и обложку из ленты. Клиенты без Remote UI могут игнорировать поле.

### 7.2 Свои новости — `GET /notes/my` — требует токен, тот же формат.

### 7.3 Создание и обновление — `POST /notes`

Поле `content` поддерживает текст длиннее 255 символов при создании и редактировании новости.

При создании нужен `NEWS_CREATOR`. Поле `id` опускают или передают `null`.
С `id` редактируется существующая новость. Это может сделать автор или `CLUB_MANAGER`,
даже без `NEWS_CREATOR`. Сервер сохраняет `ownerId` и `createdAt` и не рассылает повторный push.

```json
{ "id": null, "title": "Заголовок", "content": "Текст новости", "imageBase64": null, "removeImage": false }
```

- Чтобы привязать или заменить карточку, передайте `"cardDocumentId": "club-card"`.
  Допустим только ID опубликованного документа типа `COMPONENT`. URL, экран, черновик
  и отсутствующий документ дают **400**. Ссылка ведёт на текущую публикацию.
- Для удаления связи передайте `"removeCard": true` без ID. Одновременная замена и удаление
  дают **400**. Отсутствующий или равный `null` ID без удаления сохраняет существующую связь.
- Чтобы добавить или заменить обложку, передайте в `imageBase64` JPEG в стандартном Base64
  без переносов строк и префикса `data:`. Размер файла до 2 МиБ, каждая сторона до 4096 пикселей.
- Чтобы убрать обложку, передайте `removeImage: true` без изображения.
- Если оба поля опущены или имеют значения по умолчанию, обложка сохраняется.

Ответ — объект новости из 7.1. Ошибки **403** при недостатке прав, **404** при неизвестном `id`,
**400** при пустом заголовке, длине заголовка более 200 символов, неверном изображении
или одновременной замене и удалении, **413** при превышении лимита 2 МиБ.

Для публикации из Kotlin-файла вместе с карточкой используйте `POST /remote-ui/{id}/publish-news` (§13).

### 7.4 Удаление — `DELETE /notes/{id}`

Ответ **204**. Удалять может автор или `CLUB_MANAGER`.

Ошибки: **404** — новости нет; **403** — чужая новость (ранее сервер возвращал 200, ничего не удаляя).

### 7.5 Изображение новости — `GET /notes/{id}/image?v={revision}`

Публичный маршрут возвращает JPEG. Поле `imageUrl` в ответах 7.1–7.3 содержит относительный
путь от базового URL API или `null`, если обложки нет. Используйте путь целиком с параметром
версии для кеширования. После замены изображения путь меняется. При обращении без `v`
возвращается текущая версия. При отсутствии изображения или устаревшей версии ответ **404**.

---

## 8. Формат ошибок

Единый для всех эндпоинтов:

```json
{ "status": 400, "errors": ["Title can't be blank."] }
```

`errors` — массив: при ошибке валидации там может быть несколько сообщений, в остальных случаях одно.

| Код | Когда |
|---|---|
| 400 | Ошибка валидации, нечитаемый JSON, неизвестное значение enum, нарушение доменного правила |
| 401 | Нет токена, токен невалиден или истёк; неверные логин/пароль; израсходованный refresh-токен |
| 403 | Не хватает роли, либо операция над чужим объектом |
| 404 | Объект не найден |
| 409 | Конфликт: дубликат email или названия игры, нет мест, событие в неподходящем статусе, повторное завершение |
| 429 | Превышен лимит попыток регистрации или сброса пароля |
| 500 | Внутренняя ошибка. Тело не содержит ни сообщения, ни стектрейса |

Ориентируйтесь в первую очередь на HTTP-статус; текст сообщений может меняться.

---

## 9. Пример интеграции на Kotlin (Retrofit + OkHttp)

### 9.1 Retrofit-интерфейс

```kotlin
interface WanderingTableApi {

    // --- Аутентификация ---
    @POST("auth/register")
    suspend fun register(@Body body: RegisterRequest): UserDto

    @POST("auth/login")
    suspend fun login(@Body body: LoginRequest): TokenPairDto

    @POST("auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): TokenPairDto

    @POST("auth/logout")
    suspend fun logout(@Body body: RefreshRequest)

    // --- Профиль ---
    @GET("users/me")
    suspend fun me(): UserProfileDto

    @PATCH("users/me")
    suspend fun updateName(@Body body: UpdateNameRequest): UserDto

    @PATCH("users/{id}/roles")
    suspend fun updateRoles(@Path("id") id: String, @Body body: UpdateRolesRequest): UserDto

    @GET("users/{id}/stats")
    suspend fun stats(@Path("id") id: String): UserStatsDto

    @GET("users/{id}/games")
    suspend fun gameHistory(
        @Path("id") id: String,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20
    ): PageDto<EventDto>

    // --- Устройства ---
    @PUT("users/me/devices")
    suspend fun registerDevice(@Body body: RegisterDeviceRequest): UserDeviceDto

    @HTTP(method = "DELETE", path = "users/me/devices", hasBody = true)
    suspend fun unregisterDevice(@Body body: UnregisterDeviceRequest)

    // --- Справочник игр ---
    @POST("games")
    suspend fun createGame(@Body body: CreateGameRequest): GameDto

    @GET("games")
    suspend fun games(
        @Query("name") name: String? = null,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20
    ): PageDto<GameDto>

    // --- События ---
    @POST("events/regular-games")
    suspend fun createRegularGame(@Body body: CreateRegularGameRequest): EventDto

    @GET("events")
    suspend fun events(
        @Query("status") status: String? = null,
        @Query("gameId") gameId: String? = null,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20
    ): PageDto<EventDto>

    @GET("events/{id}")
    suspend fun event(@Path("id") id: String): EventDto

    @POST("events/{id}/join")
    suspend fun join(@Path("id") id: String): EventDto

    @DELETE("events/{id}/leave")
    suspend fun leave(@Path("id") id: String)

    @POST("events/{id}/start")
    suspend fun start(@Path("id") id: String): EventDto

    @POST("events/{id}/finish")
    suspend fun finish(@Path("id") id: String, @Body body: FinishRequest): FinishedEventDto

    @DELETE("events/{id}")
    suspend fun cancel(@Path("id") id: String): EventDto

    // --- Турниры ---
    @POST("events/tournaments")
    suspend fun createTournament(@Body body: CreateTournamentRequest): TournamentDto

    @GET("events/tournaments")
    suspend fun tournaments(
        @Query("status") status: String? = null,
        @Query("gameId") gameId: String? = null,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20
    ): PageDto<TournamentDto>

    @POST("events/tournaments/{id}/bracket")
    suspend fun generateBracket(@Path("id") id: String): List<EventDto>

    @GET("events/tournaments/leagues")
    suspend fun leagues(
        @Query("mine") mine: Boolean = false,
        @Query("active") active: Boolean = false,
        @Query("page") page: Int = 0
    ): PageDto<TournamentDto>

    @POST("events/tournaments/{id}/games")
    suspend fun createLeagueGame(
        @Path("id") id: String,
        @Body body: CreateLeagueGameRequest
    ): EventDto

    @GET("events/tournaments/{id}/standings")
    suspend fun leagueStandings(@Path("id") id: String): List<LeagueStandingDto>

    @GET("events/tournaments/{id}/elimination")
    suspend fun elimination(@Path("id") id: String): List<ChampionshipStandingDto>

    // --- Новости ---
    @GET("notes")
    suspend fun news(
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20
    ): PageDto<NewsNoteDto>

    @POST("notes")
    suspend fun saveNote(@Body body: NewsNoteRequest): NewsNoteDto

    @DELETE("notes/{id}")
    suspend fun deleteNote(@Path("id") id: String)
}
```

### 9.2 Модели

```kotlin
data class RegisterRequest(val name: String, val email: String, val password: String)
data class LoginRequest(val email: String, val password: String)
data class RefreshRequest(val refreshToken: String)
data class TokenPairDto(val accessToken: String, val refreshToken: String)

data class UserDto(
    val id: String,
    val name: String,
    val email: String,
    val roles: Set<String>
)

data class UserProfileDto(val user: UserDto, val stats: UserStatsDto)

data class UserStatsDto(
    val userId: String,
    val gamesPlayed: Long,
    val wins: Long,
    val draws: Long,
    val losses: Long,
    val favoriteGames: List<FavoriteGameDto>
)

data class FavoriteGameDto(val gameId: String, val name: String, val playedCount: Long)

data class UpdateNameRequest(val name: String)
data class UpdateRolesRequest(val roles: Set<String>)

data class RegisterDeviceRequest(val fcmToken: String, val platform: String = "ANDROID")
data class UnregisterDeviceRequest(val fcmToken: String)
data class UserDeviceDto(val id: String, val platform: String, val updatedAt: String)

data class CreateGameRequest(
    val name: String,
    val description: String = "",
    val minPlayers: Int,
    val maxPlayers: Int,
    val resultType: String
)

data class GameDto(
    val id: String,
    val name: String,
    val description: String,
    val minPlayers: Int,
    val maxPlayers: Int,
    val resultType: String,
    val creatorId: String,
    val createdAt: String
)

data class PageDto<T>(
    val content: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int
)

data class EventDto(
    val id: String,
    val type: String,
    val title: String,
    val description: String,
    val gameId: String,
    val creatorId: String,
    val status: String,
    val minParticipants: Int,
    val maxParticipants: Int,
    val participantsCount: Int,
    val createdAt: String,
    val startsAt: String? = null,
    val durationMinutes: Int? = null,
    val participants: List<String>? = null,
    val leagueId: String? = null,
    val leagueTitle: String? = null,
    val leagueResults: List<LeagueResultDto>? = null,
    val weeklyLimitReached: Boolean? = null
)

data class CreateRegularGameRequest(
    val gameId: String,
    val title: String,
    val description: String = "",
    val startsAt: String,
    val durationMinutes: Int? = null,
    val minParticipants: Int,
    val maxParticipants: Int
)

data class SubmitResultDto(
    val userId: String,
    val outcome: String? = null,
    val score: Int? = null,
    val place: Int? = null
)

data class FinishRequest(val results: List<SubmitResultDto>)

data class GameResultDto(
    val userId: String,
    val resultType: String,
    val outcome: String,
    val score: Int? = null,
    val place: Int? = null
)

data class FinishedEventDto(val event: EventDto, val results: List<GameResultDto>)

data class CreateTournamentRequest(
    val kind: String,
    val gameId: String,
    val title: String,
    val description: String = "",
    val startsAt: String,
    val endsAt: String? = null,
    val entryFee: String = "0.00",
    val expectedSkillLevel: String = "BEGINNER",
    val minParticipants: Int,
    val maxParticipants: Int,
    val scoringStrategy: String = "PROGRESSIVE",
    val weeklyGameLimit: Int? = null,
    val opponentGameLimit: Int? = null,
    val minGamesForPrize: Int? = null,
    val organizerPlays: Boolean = true,
    val resultConfirmation: String = "NONE"
)

data class TournamentDto(
    val event: EventDto,
    val startsAt: String,
    val endsAt: String?,
    val entryFee: Double,
    val expectedSkillLevel: String,
    val bracketStrategy: String? = null,
    val eliminationStrategy: String? = null,
    val currentRound: Int? = null,
    val scoringStrategy: String? = null,
    val weeklyGameLimit: Int? = null,
    val opponentGameLimit: Int? = null,
    val minGamesForPrize: Int? = null,
    val organizerPlays: Boolean? = null,
    val resultConfirmation: String? = null,
    val seasonStart: String? = null,
    val seasonEnd: String? = null
)

data class CreateLeagueGameRequest(
    val maxParticipants: Int,
    val startsAt: String,
    val description: String = "",
    val durationMinutes: Int? = null,
    val tableIds: List<String> = emptyList()
)

data class LeagueStandingDto(
    val userId: String, val points: Int, val level: Int?,
    val rank: Int?, val prizeRank: Int?, val gamesPlayed: Int, val countedGames: Int,
    val weeklyGamesUsed: Int, val pointsToNextLevel: Int?, val winPoints: Int,
    val eligibleForPrize: Boolean
)

data class LeagueResultDto(
    val userId: String, val startedAt: String, val scoringStrategy: String,
    val counted: Boolean, val exclusionReason: String?, val outcome: String?,
    val pointsBefore: Int?, val pointsAfter: Int?, val pointsAwarded: Int?,
    val levelBefore: Int?, val levelAfter: Int?, val pointsToNextLevel: Int?
)

data class ChampionshipStandingDto(
    val userId: String,
    val eliminatedAtRound: Int?,
    val stillIn: Boolean
)

data class NewsNoteRequest(
    val id: String? = null,
    val title: String,
    val content: String,
    val imageBase64: String? = null,
    val removeImage: Boolean = false
)
data class NewsNoteDto(
    val id: String,
    val title: String,
    val content: String,
    val createdAt: String,
    val ownerId: String,
    val imageUrl: String? = null
)

data class ErrorDto(val status: Int, val errors: List<String>)
```

Даты — ISO-8601 Instant в UTC, парсить через `java.time.Instant.parse`.

### 9.3 Хранение токенов

Хранить `accessToken` / `refreshToken` **только** в `EncryptedSharedPreferences`
(Jetpack Security) — они дают доступ ко всем данным пользователя.

```kotlin
class TokenStore(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "auth_tokens",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    var accessToken: String?
        get() = prefs.getString("access_token", null)
        set(value) = prefs.edit { putString("access_token", value) }

    var refreshToken: String?
        get() = prefs.getString("refresh_token", null)
        set(value) = prefs.edit { putString("refresh_token", value) }

    fun clear() = prefs.edit { clear() }
}
```

### 9.4 OkHttp Authenticator для автообновления токена

Refresh-токен одноразовый, поэтому обновление обязано быть атомарным — иначе при нескольких
параллельных 401 старый токен уйдёт дважды и второй запрос получит 401.

```kotlin
class TokenAuthenticator(
    private val tokenStore: TokenStore,
    private val authApiProvider: () -> WanderingTableApi // клиент без AuthInterceptor
) : Authenticator {

    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null

        synchronized(lock) {
            val currentAccessToken = tokenStore.accessToken
            // Токен мог обновиться в другом потоке — просто повторяем с новым.
            val headerToken = response.request.header("Authorization")?.removePrefix("Bearer ")
            if (currentAccessToken != null && headerToken != currentAccessToken) {
                return response.request.newBuilder()
                    .header("Authorization", "Bearer $currentAccessToken")
                    .build()
            }

            val refreshToken = tokenStore.refreshToken ?: return null

            return try {
                val newTokens = runBlocking {
                    authApiProvider().refresh(RefreshRequest(refreshToken))
                }
                tokenStore.accessToken = newTokens.accessToken
                tokenStore.refreshToken = newTokens.refreshToken

                response.request.newBuilder()
                    .header("Authorization", "Bearer ${newTokens.accessToken}")
                    .build()
            } catch (e: Exception) {
                tokenStore.clear() // сессия истекла
                null
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var result = 1
        var prior = response.priorResponse
        while (prior != null) {
            result++
            prior = prior.priorResponse
        }
        return result
    }
}
```

### 9.5 Interceptor для проставления access-токена

```kotlin
class AuthInterceptor(private val tokenStore: TokenStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val token = tokenStore.accessToken ?: return chain.proceed(original)
        return chain.proceed(
            original.newBuilder().header("Authorization", "Bearer $token").build()
        )
    }
}

val okHttpClient = OkHttpClient.Builder()
    .addInterceptor(AuthInterceptor(tokenStore))
    .authenticator(TokenAuthenticator(tokenStore) { plainAuthApi })
    .build()
```

---

## 10. Проверка доступности сервера — `GET /`

Публичный, без авторизации. Ответ **200 OK**, тело — обычная строка (не JSON):

```
Everything cool!
```

Удобно для health-check перед показом экрана логина.

---

## 11. Особенности реализации, важные для клиента

- **Идентификаторы** — строковые UUID.
- **Роли** приходят массивом; проверять их надо через `contains`, а не сравнением с одним значением.
- **Снятие роли действует сразу**, без ожидания истечения access-токена: сервер читает роли из БД
  на каждый запрос. Если UI кеширует роли, обновляйте их при получении 403.
- **`POST /notes`** без `id` создаёт новость, с `id` изменяет существующую.
  При обновлении сохраняются `ownerId` и `createdAt`.
- **Исход партии для `POINTS` и `PLACEMENT` считает сервер.** Не присылайте `outcome` для этих
  типов — запрос будет отклонён.
- **Состав результатов при завершении партии обязан совпадать со составом участников** —
  иначе 400. Собирайте результаты по списку `participants` из `GET /events/{id}`.
- **Повторное завершение партии возвращает 409** и не удваивает статистику; обрабатывайте
  этот код как «уже сделано».
- **Вступление ограничено `maxParticipants` строго**: при одновременных запросах лишние
  получат 409. Показывайте пользователю актуальный `participantsCount` из ответа.
- **Статистика и таблица лиги считаются на момент чтения**; кешировать их надолго не стоит.
- Текущий уровень Лиги выводится из очков. Для истории используйте сохранённые значения до и после конкретной партии.
- **Лимит регистраций** локален для инстанса сервера: при нескольких репликах фактический лимит
  выше номинального.

## 12. Помощь и поддержка — `GET /remote-ui/support`

Доступно любому авторизованному пользователю. Клиент передаёт `language` (например, `ru`, `ru-RU` или `en`)
и `dark` (`true` или `false`). По умолчанию используются английский язык и светлая тема.
Сервер выбирает полную локаль, затем базовый язык, затем английский. В поставку входят четыре документа для `ru` и `en` в светлой и тёмной темах.

Ответ **200 OK** с типом `application/octet-stream` содержит бинарный документ AndroidX Remote Compose
(`1.0.0-alpha26`, профиль AndroidX, размеры в dp) с уже встроенным PNG. Клиент принимает до 1 МиБ.
Кнопка передаёт действие `1` и номер в международном формате (`+` и 7–15 цифр) в metadata.
Приложение проверяет номер и открывает системный набор через `ACTION_DIAL`. Остальные действия игнорируются.
Номер опубликованного экрана задаётся в `Support.kt` через `SUPPORT_PHONE`. Настройка `app.support.phone-number` относится к встроенному комплекту.
Без токена сервер возвращает **401**, при некорректном значении `dark` — **400**.

При запуске JAR вручную на JDK 17 используйте `java -Dfile.encoding=UTF-8 -jar …`.
В текущей версии Remote Compose кодировка текста зависит от настроек JVM.
Для `bootRun` и тестов кодировка уже настроена в Gradle.

## 13. Remote UI

Все операции требуют `Authorization: Bearer <accessToken>`. Сервер получает идентификатор пользователя
из JWT и проверяет актуальные роли. Создание доступно `CLUB_MANAGER`. Доступ к черновику,
истории и всем изменениям требует одновременно этой роли и совпадения с `ownerId`.
Владелец назначается при создании из текущей учётной записи. Другой заведующий прав на этот документ
не получает. Передача владельца в этой версии отсутствует.

### Получение документа

`GET /remote-ui/{id}?language=ru-RU&dark=false` доступен любому авторизованному пользователю.
Параметры, значения по умолчанию, ограничения плеера и формат тела совпадают с §12.
Только опубликованные документы доступны для чтения. До первой публикации ответ **404**.
Для зарезервированного `support` существует встроенная версия по тому же маршруту (§12).

Ключ клиентского кеша включает аккаунт, ID, язык и тему. Для проверки передайте полученный
`ETag` без изменений в `If-None-Match`. Сервер отвечает **304** без тела при совпадении
или **200** с новым документом и тегом. Ответы содержат `Cache-Control: private, no-cache`.
При публикации меняются теги только пересобранных вариантов. Откат возвращает прежние теги.

### Управление документом

Базовый путь ниже — `/remote-ui/{id}`. ID соответствует `[a-z][a-z0-9-]{0,63}`.
Тип задаётся один раз. При создании `SCREEN` зарезервирован для `support`, остальным ID соответствует `COMPONENT`.

| Метод и суффикс | Действие |
|---|---|
| `POST ?kind=SCREEN` | Создать `support` и сохранить встроенные документы Compose как черновик и первую активную ревизию. Для карточки передать `?kind=COMPONENT`. |
| `GET /draft` | Получить метаданные черновика и активной версии. |
| `PUT /variants` | Заменить черновик компонента или экрана `support` готовыми вариантами RU/EN для обеих тем. |
| `POST /publish-news` | Атомарно опубликовать бинарную карточку и связанную новость (§7). |
| `POST /publish` | Проверить черновик и сделать новый неизменяемый снимок активным в одной транзакции. |
| `GET /revisions?page=0` | Массив UUID опубликованных снимков этого документа от новых к старым, по 20. |
| `POST /rollback?revision={uuid}` | Активировать существующий снимок этого же документа. Черновик сохраняется. |

Создание, отдельная публикация и откат не требуют тела запроса. Создание, `GET /draft` и все изменения возвращают **200**,
`ETag: "draft-1"` (число равно `editVersion`) и JSON. Пример для нового компонента

```json
{
  "id": "club-card",
  "kind": "COMPONENT",
  "ownerId": "c1ff5b2c-77ee-4e31-bd6d-23a592ea1cd4",
  "editVersion": 1,
  "activeRevision": null,
  "draft": {
    "schemaVersion": null, "layout": null,
    "palette": null, "binary": null,
    "locales": {}, "resources": {}
  },
  "active": null
}
```

Для сохранённых ревизий v1 `draft` и `active` могут содержать версию схемы и SHA-256 исходных байтов каждого файла.
Ключи `locales` — теги языков, `resources` — имена PNG. `activeRevision` — UUID публикации.
Для PUT, публикации и отката обязателен заголовок `If-Match: "draft-1"` с текущим
тегом черновика. Каждая успешная операция увеличивает версию. При конфликте повторно
прочитайте черновик, сверьте изменения и явно выберите новую версию для записи.

### Совместная публикация новости и карточки

Для новости с отдельной деталкой подготовьте также четыре варианта компонента `{id}-detail`. В тело публикации карточки добавьте поле `detail` с полями `id`, `tag` (ETag черновика деталки, включая кавычки) и `binary` (та же структура, что у карточки, с хешами деталки). `If-Match` относится к карточке. Без поля `detail` сохраняется прежняя привязка. Для её удаления передайте `removeDetail: true` без `detail`. Сервер активирует оба документа и сохраняет новость в одной транзакции. Откат публикации карточки восстанавливает привязку и ревизию деталки. Самостоятельная публикация и откат привязанного документа деталки запрещены.

После подготовки вариантов вызовите `POST /remote-ui/{id}/publish-news` с
`Content-Type: application/json` и последним `If-Match: "draft-N"`. Размер JSON до 3 МиБ.
При первой публикации владелец компонента должен иметь и `CLUB_MANAGER`, и `NEWS_CREATOR`.
Для обновления сохраняются требования к владельцу документа и права на правку из §7.3.

```json
{
  "binary": {
    "formatVersion": "1.1.0",
    "variants": { "en-light": "…", "en-dark": "…", "ru-light": "…", "ru-dark": "…" }
  },
  "title": "Летний турнир",
  "content": "Запишитесь в клубе до начала первого тура.",
  "imageBase64": "…"
}
```

- В `binary` передайте индекс с четырьмя SHA-256 по правилам `PUT /variants`. Если
  он совпадает с активным, сервер использует опубликованные варианты и сохраняет
  любые правки черновика. Иначе он требует точного совпадения с готовым бинарным
  черновиком и повторно проверяет его при активации.
- Передаются все нативные поля одной локали. Ограничения заголовка и JPEG такие же,
  как у `POST /notes`. Здесь пропуск `imageBase64` или `null` означает **отсутствие
  обложки** и удаляет прежнюю. Неизменившийся JPEG сохраняет прежний URL.
- Сервер хранит ID созданной новости в снимке публикации документа. Другие новости
  с тем же `cardDocumentId` сохраняют свои поля и видят ту же активную вёрстку.
  Существующая карточка без такой связи при первом вызове получит новую новость.
  Передать произвольный ID новости нельзя.
- Ответ **200** содержит `newsId`, `changed` и `document` в формате ответа `GET /draft`.
  Активная ревизия находится в `document.activeRevision`, версия черновика в заголовке
  `ETag`. При `changed=false` версия, история, обложка и новость не изменились.
  После потери ответа заново получите `GET /draft` и повторите сверку. Повторный
  запуск не создаёт дубликат. Событие push отправляется только после фиксации создания.
- Активация и сохранение новости выполняются в одной транзакции. Предварительные
  создание документа и `PUT /variants` меняют только черновик. Правка только нативных
  полей создаёт ревизию с прежними ID бинарных документов и ETag. При `POST /rollback`
  на совместную ревизию восстанавливаются также текст и обложка той же новости.
  Снимки без новости (v1 и отдельный `POST /publish`) меняют только карточку.
- **409** означает несовпадение набора или самостоятельную правку связанной новости
  через §7.3. После удаления новости возвращается **404**. В обоих случаях сервер
  сохраняет активную версию без автоматической перезаписи или создания другой новости.
  При **412** получите актуальные данные и проверьте конфликт до новой попытки.
  Отсутствие `If-Match` даёт **428**, недостаток прав даёт **403**.

### Готовые варианты COMPONENT

Набор для одной карточки передаётся через
`PUT /variants` с `Content-Type: application/json` и текущим `If-Match`. Сервер принимает
до 6 МиБ JSON, включая Base64. Ниже показан пример обновления только `ru-light`.
Многоточия обозначают реальные значения хешей и содержимого.

```json
{
  "id": "summer-tournament",
  "kind": "COMPONENT",
  "formatVersion": "1.1.0",
  "variants": {
    "en-light": { "sha256": "…" },
    "en-dark":  { "sha256": "…" },
    "ru-light": { "sha256": "…", "data": "…" },
    "ru-dark":  { "sha256": "…" }
  }
}
```

- Обязательны совпадение ID с путём, тип `COMPONENT`, версия формата Remote Compose
  `1.1.0` (API 7, AndroidX 1.0.0-alpha26) и ровно четыре указанных ключа.
  Исключение для `support` с типом `SCREEN` описано ниже.
- `sha256` содержит 64 строчные шестнадцатеричные цифры SHA-256 исходных байтов.
  `data` содержит документ в стандартной Base64 без переводов строк. При первой загрузке
  и при переходе с v1 нужны байты всех вариантов. Впоследствии их можно опустить только
  при совпадении хеша с тем же ключом в активной бинарной публикации этого ID.
  Черновик и прежние публикации источниками байтов не служат.
- В ответах управления для такого набора `draft.binary` или `active.binary` содержит
  `formatVersion` и `variants` (объект с четырьмя строками хешей по тем же ключам).
  У него `schemaVersion`, `layout` и `palette` равны `null`, словари и ресурсы пусты.
  В v1 поле `binary` отсутствует или равно `null`. Для сравнения используйте `active.binary`.
- Сервер проверяет набор при загрузке и повторно при `POST /publish`. Каждый документ
  занимает до 1 МиБ. Допускаются пассивные карточки с ограниченными операциями компоновки,
  текста, цвета, размеров и масштабирования шрифта, встроенными PNG и семантикой.
  Ограничения на документ составляют 512 операций, 128 узлов, 24 уровня, 16 384 символа
  (до 2048 на строку), до четырёх PNG по 512 КиБ и 1024 px на сторону. Внешние ресурсы,
  сжатые документы и неизвестные операции отклоняются.
- Карточки ленты остаются пассивными. В деталке новости допустимы кнопки с одним
  `hostAction` на нажатие. ID 1 (`Dial`) принимает номер в международном формате без
  пробелов и открывает системную звонилку. ID 2 (`OpenUrl`) открывает HTTPS-ссылку
  через `ACTION_VIEW`. Передавайте абсолютный ASCII URL с префиксом `https://` и хостом,
  без учётных данных, с портом 443 или без явного порта. Путь и параметры вне ASCII
  кодируйте через percent-encoding. Допускается до 2048 символов.
  ID 3 (`Navigate`) открывает новость или встречу внутри приложения через `DeepLinkManager`.
  Допустимы только `wanderingtable://news/<id>` и `wanderingtable://events/<id>`.
  Идентификатор должен соответствовать `[A-Za-z0-9_-]{1,128}`. Параметры запроса,
  фрагменты и кодирование пути не допускаются.
  Сервер разрешает интерактивный черновик с суффиксом `-detail`, но активирует
  действия только как часть `publish-news`. Привязывать такой документ к карточке нельзя.
  Поддержка разрешает только один звонок на номер из публикации.
- Успешный PUT заменяет черновик целиком и возвращает новый тег. До публикации активная версия сохраняется.
  Сервер переиспользует неизменившиеся варианты вместе с их ETag. Для отката доступны и старые снимки.

### Экран поддержки из AndroidX Remote Compose

Для зарезервированного `support` владелец с ролью `CLUB_MANAGER` может публиковать
готовые документы через тот же `PUT /variants`, что и карточки. В теле укажите
`"id": "support"`, `"kind": "SCREEN"` и четыре варианта формата `1.1.0`.
Для `support` недоступен `POST /publish-news`,
а `cardDocumentId` и `detailDocumentId` в §7 нельзя направить на экран.

1. Получите `GET /remote-ui/support/draft`. При **404** создайте документ через
   `POST /remote-ui/support?kind=SCREEN`. Встроенный комплект Compose станет первой
   ревизией, к которой можно откатиться. До создания остаётся доступен встроенный экран.
2. Задайте `SUPPORT_PHONE` в `Support.kt` и запустите **Publish Support**. В теле
   `PUT /remote-ui/support/variants` на одном уровне с `variants` передайте `supportPhone`
   с тем же номером (до 32 символов, после удаления пробелов плюс и 7–15 цифр).
   Все четыре документа должны содержать этот текст и номер без пробелов в действии 1.
   Для компонентов поле запрещено. Ответ управления возвращает номер активной ревизии.
   Если старый издатель не передал поле, используется активный номер, а для старых
   ревизий без метаданных — номер встроенного комплекта.
3. Если все четыре хеша уже совпадают с `active.binary.variants`, ничего записывать не нужно.
   Иначе передайте изменения через `PUT /remote-ui/support/variants`, затем вызовите
   `POST /remote-ui/support/publish`. Используйте актуальный `If-Match` для каждой записи.
   Только для этого экрана дополнительно разрешены ссылки на ширину и высоту компонентов
   при скруглении и одно нажатие с единственным действием `hostAction(1, metadata)`.
   Сервер сверяет строку действия с номером черновика и проверяет наличие номера в
   отображаемом тексте при загрузке и повторно при публикации. Подмена номера, лишние
   действия и произвольные типы действий дают **400**.
4. История и `POST /rollback?revision=…` общие для v1 и готовых документов. Откат
   восстанавливает ETag и байты, включая номер на момент публикации. Черновик сохраняется.
   Перед откатом убедитесь, что прежний номер всё ещё подходит.

### Переход со старых публикаций

Вёрстка, строки, PNG и темы находятся в Android-проекте. Задача `publishSupport` выполняет
шаги 1–3 с авторизацией владельца. Для обновления встроенного комплекта при подготовке
новой поставки выполните `exportSupport` с номером `EXPORT_PHONE` из `SupportDocumentService` (параметр `-PsupportPhone`) и поместите четыре
`support-*.rc` в `src/main/resources/remote-ui/support/`, убрав префикс `support-`.
Сервер при старте подставляет настроенный номер в две текстовые записи встроенного
документа через AndroidX и проверяет результат. Публикации в БД остаются неизменными.

Сервер читает прежние манифесты, сохранённые байты, локали и теги. Переход на новую
сборку не перезаписывает существующий черновик и не переключает активную ревизию.
Перед заменой сохраните резервную копию БД, проверьте дополнительные языки и изменения
черновика. Для старого управляемого `support` запустите `publishSupport` от имени владельца.
При первом переходе загрузите все четыре документа. Если ранее использовался только
встроенный экран, новая версия доступна сразу. Когда создаётся первая управляемая
ревизия, тег переходит от хеша встроенных байтов к UUID сохранённого варианта.

Генератор, шаблоны, палитры и HTTP-методы редактирования частей v1 удалены. Попытка
опубликовать старый черновик без `PUT /variants` возвращает **409**. Для отката
используйте существующую ревизию. Никакого повторного рендера не требуется.

| Статус | Причина |
|---|---|
| 400 | Неверный параметр, повреждённый файл, ошибка валидации или неполный комплект при публикации. |
| 401 / 403 | Нет действующего токена / недостаточно прав. |
| 404 | Нет документа, активной версии или запрошенного снимка этого документа. |
| 409 | ID занят, нет готовых вариантов, конфликт публикации или содержимое уже опубликовано. |
| 412 / 428 | Устаревший или неверный `If-Match` / отсутствующий `If-Match`. |
| 413 | Превышен размер файла. |
