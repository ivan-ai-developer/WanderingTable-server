# Письма для сброса пароля

Запускайте команды PowerShell из каталога WanderingTable-server. Пароли храните только в локальном .env или секретах окружения. Не заменяйте существующий .env целиком.

## Локальная проверка через Mailpit

Mailpit принимает письма локально. Внешняя доставка отключена. Используйте тестовый аккаунт.

1. Запустите Docker Desktop и выполните `docker compose up -d mailpit`.
2. В зависимости от запуска сервера выберите один вариант.
   - При запуске всего приложения через Compose оставьте переменные SMTP в .env незаданными. Compose использует mailpit и порт 1025. Если копировали .env.example, замените SPRING_MAIL_HOST=localhost на SPRING_MAIL_HOST=mailpit. Выполните `docker compose up -d --build wandering_table_app`.
   - Для запуска из IDE или bootRun задайте в переменных окружения процесса SPRING_MAIL_HOST=localhost и SPRING_MAIL_PORT=1025. Перезапустите сервер. Если хост не задан, сервер пишет код в лог.
3. Откройте http://localhost:8025 и в Android нажмите «Забыли пароль?» для зарегистрированного email. Для неизвестного адреса сервер также вернёт 204, но письмо не создаст.
4. Введите шестизначный код из последнего письма в течение 15 минут. При неверном коде запросите новое письмо. После успешной проверки есть 10 минут на установку пароля. Проверьте вход с новым паролем.

## Реальная доставка

В панели провайдера включите SMTP, подтвердите адрес отправителя и получите SMTP-логин и пароль приложения или SMTP-ключ. Если провайдер требует подтверждение домена, добавьте выданные им DNS-записи. Подставьте свои значения в .env. Пример для STARTTLS на порту 587

```dotenv
SPRING_MAIL_HOST=smtp.example.org
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=sender@example.org
SPRING_MAIL_PASSWORD='replace-with-smtp-secret'
MAIL_FROM=sender@example.org
SMTP_AUTH=true
SMTP_STARTTLS=true
SMTP_SSL=false
```

Если провайдер требует TLS с начала соединения на порту 465, укажите SPRING_MAIL_PORT=465, SMTP_STARTTLS=false и SMTP_SSL=true. Не включайте оба режима одновременно. Не отправляйте учётные данные по незашифрованному соединению.

Пересоберите сервер командой `docker compose up -d --build wandering_table_app`. При запуске из IDE передайте те же переменные в конфигурацию запуска и перезапустите сервер. Проверьте письмо в реальном ящике зарегистрированного тестового пользователя, включая папку спама.

При ошибке подключения проверьте хост, порт и доступность исходящих соединений. При 535 проверьте SMTP-логин и пароль приложения. При ошибке TLS проверьте режим и имя сервера. Не отключайте проверку сертификата. При 429 дождитесь окончания окна лимита запросов.

Справка — [Spring Boot Mail](https://docs.spring.io/spring-boot/reference/io/email.html) и [свойства SMTP](https://jakarta.ee/specifications/mail/1.6/apidocs/com/sun/mail/smtp/package-summary).

## Gmail

1. В аккаунте отправителя включите [двухэтапную аутентификацию](https://myaccount.google.com/signinoptions/two-step-verification).
2. Откройте [Пароли приложений](https://myaccount.google.com/apppasswords), создайте пароль для Wandering Table и скопируйте 16 символов без пробелов. Если раздел недоступен, проверьте [ограничения Google](https://support.google.com/accounts/answer/185833?hl=ru).
3. В серверном .env замените существующие почтовые параметры или добавьте их один раз. Подставьте полный адрес Gmail в обе строки и пароль приложения. Не сохраняйте секрет в .env.example или Android.

```dotenv
SPRING_MAIL_HOST=smtp.gmail.com
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=yourname@gmail.com
SPRING_MAIL_PASSWORD=REPLACE_WITH_APP_PASSWORD
MAIL_FROM=yourname@gmail.com
SMTP_AUTH=true
SMTP_STARTTLS=true
SMTP_SSL=false
```

4. Для Docker Compose выполните `docker compose up -d --build wandering_table_app`. Для IDE замените переменные Mailpit в конфигурации запуска теми же значениями и перезапустите сервер.
5. Запросите сброс для зарегистрированного тестового адреса, к которому у вас есть доступ. Проверьте входящие и спам. После смены основного пароля Google создайте новый пароль приложения и обновите сервер.
