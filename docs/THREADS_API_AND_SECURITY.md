# Meta API и безопасность

## Конфигурация
Переменные окружения M2
- THREADS_ACCESS_TOKEN — обязательный пользовательский токен; передаётся процессу безопасным способом; не хранить в Git.
- THREADS_USER_ID — опциональный ожидаемый ID для сверки с фактическим /me; если задан и не совпадает, завершать операции ошибкой.
- THREADS_API_VERSION — только v1.0. [Meta допускает оба домена](https://developers.facebook.com/documentation/threads/reference), проект использует исключительно graph.threads.net.
- THREADS_WRITE_ENABLED — зарезервирована для M3. В M2 запись отсутствует при любом значении.
- THREADS_CONNECT_TIMEOUT — 5s (начальное значение).
- THREADS_READ_TIMEOUT — 30s.

M2 передаёт токен только в заголовке `Authorization: Bearer`. Поддержку всеми операциями предстоит проверить с тестовым аккаунтом. Редиректы запрещены. При заданном ожидаемом ID перед каждым запросом данных выполняется сверка через /me. Тайм-ауты от 1 мс до 5 минут применяются к каждому HTTP-запросу.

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
| threads_manage_replies | запрашивать только для операций, которым он действительно нужен |

Состав и необходимость scopes проверить по каждому endpoint, режиму приложения, аккаунту и правилам App Review. Не запрашивать лишние разрешения. Авто OAuth, обмен/обновление токена сервером не входят в v0.1.0.

## Публикация
1. Write-инструменты не регистрируются в default read-only режиме.
2. При опциональной записи сервер проверяет режим ещё раз в PublishingService.
3. Клиент обязан запросить у пользователя подтверждение точного текста перед вызовом.
4. Создать TEXT container: POST /me/threads, media_type=TEXT, text; reply_to_id для ответа.
5. Получить реальный container ID и отправить POST /me/threads_publish с creation_id; проверить статус/готовность при требованиях API.
6. Вернуть подтверждённый ID публикации.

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
| PUBLISH_OUTCOME_UNKNOWN | Не повторять автоматически, инструктаж по ручной проверке |

Graph API иногда возвращает коды ошибок внутри JSON: маппинг проверяется на fixture и не опирается исключительно на HTTP-статус. Для v0.1.0 — никакого автоматического повторения write; read можно повторить вручную после проверки причины.

## Источники
- Spring AI MCP: https://docs.spring.io/spring-ai/reference/mcp/server/index.html
- Аннотации: https://docs.spring.io/spring-ai/reference/mcp/annotations/server.html
- Meta официальная коллекция: https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api
- Публикация: https://www.postman.com/meta/threads/request/34203612-c940a17f-e719-4b5b-9d28-7390bc658fb7
- Документация Meta: https://developers.facebook.com/docs/threads/ ; прямое чтение сайта оказалось недоступно при подготовке, для endpoint и scopes использована официальная коллекция Meta в Postman. Сверить перед реальным релизом.
- Spring AI release: https://spring.io/blog/2026/12/18/spring-ai-2-1-1-and-2-0-4-available-now/
