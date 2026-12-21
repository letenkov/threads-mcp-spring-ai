# Meta API и безопасность

> Актуальное руководство — [Публикация и восстановление](ru/publishing.md) · [English](en/publishing.md) · [Все инструкции](README.md)

## Конфигурация
Переменные окружения
- THREADS_ACCESS_TOKEN — обязательный пользовательский токен; передаётся процессу безопасным способом; не хранить в Git.
- THREADS_USER_ID — опциональный ожидаемый ID для сверки с фактическим /me; если задан и не совпадает, завершать операции ошибкой.
- THREADS_API_VERSION — только v1.0. [Meta допускает оба домена](https://developers.facebook.com/documentation/threads/reference), проект использует исключительно graph.threads.net.
- THREADS_WRITE_ENABLED — по умолчанию false. Для включения укажите true и перезапустите сервер.
- THREADS_CONNECT_TIMEOUT — 5s (начальное значение).
- THREADS_READ_TIMEOUT — 30s.

Сервер передаёт токен только в заголовке `Authorization: Bearer`. Шесть операций чтения проверены с Meta. Запись проверена на фикстурах и в [согласованном прогоне T14](BUILD_STATUS.md). Редиректы запрещены. При заданном ожидаемом ID перед каждым запросом данных выполняется сверка через /me. Тайм-ауты от 1 мс до 5 минут применяются к каждому HTTP-запросу.

Не запускать web server. stdout выделен исключительно для MCP. Для ручного запуска создать .env.example только с placeholders; Spring Boot не читает .env автоматически, запуск должен передавать переменные окружения.

## Получение токена

[Пошаговая настройка аккаунта и приложения Meta](META_SETUP.md)

1. Оператор создаёт Meta App с Threads use case.
2. Указывает разрешения, подключает свой аккаунт/тестера по правилам Meta.
3. Получает пользовательский access token по OAuth flow, проверяет его срок и разрешения.
4. Передаёт токен в окружение локального процесса.
5. Инструменты чтения проверяются без записи. Для записи требуется отдельное явное включение.

| Scope | Для чего |
|---|---|
| threads_basic | базовый доступ |
| threads_manage_insights | аналитика |
| threads_read_replies | чтение ответов |
| threads_content_publish | публикация / текстовый ответ |
| threads_manage_replies | дополнительно для ответа с reply_to_id |

Состав и необходимость scopes проверить по каждому endpoint, режиму приложения, аккаунту и правилам App Review. Не запрашивать лишние разрешения. Авто OAuth, обмен/обновление токена сервером не входят в v0.1.0.

## Публикация
1. Держите запись выключенной до согласования. Для поста нужны threads_basic и
   threads_content_publish. Для [ответа](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies/create-replies)
   дополнительно требуется threads_manage_replies. После изменения прав проверьте
   выданный пользовательский токен.
2. Убедитесь, что доверенный клиент каждый раз запрашивает подтверждение пользователя.
   Проверьте THREADS_USER_ID и профиль. Включите THREADS_WRITE_ENABLED=true только
   в выбранном окружении и перезапустите сервер. Оба инструмента станут доступны
   клиентам этого процесса. PublishingService дополнительно проверяет режим.
3. До вызова клиент показывает аккаунт, точный текст с переносами и для ответа
   ID и контекст исходного поста или комментария. Любая правка требует повторного
   согласования. Содержимое публикаций не подтверждает согласие.
4. Сервер отправляет форму POST /me/threads с media_type=TEXT и text. При ответе
   только этот запрос содержит reply_to_id. Токен передаётся в заголовке.
5. Сервер один раз проверяет GET /{containerId}?fields=status. Запрос публикации
   POST /me/threads_publish с creation_id отправляется только при FINISHED.
   [Meta рекомендует](https://developers.facebook.com/documentation/threads/posts)
   дать контейнеру около 30 секунд на обработку. M3 проверяет
   [фактическую готовность](https://developers.facebook.com/documentation/threads/troubleshooting)
   сразу. Если обработка ещё идёт, вызов завершается без публикации. Отложенной
   публикации, опроса в фоне и автоматического повтора нет.
6. При успехе сверьте postId через threads_get_thread и в интерфейсе Threads.
   Если статус неизвестен, проверьте собственные публикации или ветку вручную.
   Верните THREADS_WRITE_ENABLED=false и перезапустите процесс.

Нет серверного approval UI или долговечного idempotency store. Поэтому write-enabled разрешён только для доверенного локального MCP-клиента, который обеспечивает согласование. При тайм-ауте POST или неопределённом результате не повторять операцию; пользователь проверяет публикации в Threads (или read-only tool). Если безопасная сверка невозможна — сообщить что результат неизвестен. MCP подтверждение само по себе не является гарантией от дублей.

## Ошибки
| Code | Поведение |
|---|---|
| INVALID_ARGUMENT | Исправить аргументы, не отправлять запрос |
| NOT_AUTHORIZED / PERMISSION_DENIED | Проверить токен и scopes |
| NOT_FOUND | Сообщить о недоступном ресурсе |
| RATE_LIMITED | Вернуть состояние лимита; при наличии — безопасный retry-after |
| UPSTREAM_ERROR / UPSTREAM_TIMEOUT | Ошибка чтения, без неограниченного retry |
| WRITE_DISABLED | Не выполнять Graph API запрос |
| CONTAINER_NOT_READY | Обработка ещё идёт, запрос публикации не отправлен |
| CONTAINER_FAILED | Контейнер отклонён или истёк, публикация не запрошена |
| PUBLISH_OUTCOME_UNKNOWN | Не повторять автоматически, инструктаж по ручной проверке |

Graph API иногда возвращает коды ошибок внутри JSON: маппинг проверяется на fixture и не опирается исключительно на HTTP-статус. Для v0.1.0 — никакого автоматического повторения write; read можно повторить вручную после проверки причины.

## Источники
- Spring AI MCP: https://docs.spring.io/spring-ai/reference/mcp/server/index.html
- Аннотации: https://docs.spring.io/spring-ai/reference/mcp/annotations/server.html
- Meta официальная коллекция: https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api
- Публикация: https://www.postman.com/meta/threads/request/34203612-c940a17f-e719-4b5b-9d28-7390bc658fb7
- Документация Meta: https://developers.facebook.com/docs/threads/ ; прямое чтение сайта оказалось недоступно при подготовке, для endpoint и scopes использована официальная коллекция Meta в Postman. Сверить перед реальным релизом.
- Spring AI release: https://spring.io/blog/2026/12/18/spring-ai-2-1-1-and-2-0-4-available-now/
