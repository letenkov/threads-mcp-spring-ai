# Стратегия тестирования

Все автоматические тесты запускаются без реального токена и не вызывают публичный Threads API. Для HTTP-клиента — Spring MockRestServiceServer или локальный test server; для MCP — настоящий STDIO процесс с подставным upstream в тестовом runner. Production host фиксированный, тестовые подмены разрешены только на уровне тестовой конфигурации.

| ID | Проверка | Ожидаемый результат |
|---|---|---|
| TC-01 | MCP initialize + tools/list | 6 read tools без write tools по умолчанию |
| TC-02 | tools/call profile | Реальные поля fixture, нет секретов |
| TC-03 | get_threads, 2 страницы | Корректный after, nextCursor, последняя страница без URL |
| TC-04 | get_thread id | Запрос к ожидаемому endpoint, DTO |
| TC-05 | insights ACCOUNT / POST | Корректный endpoint, metric allowlist, даты, отсутствующее значение не стало нулём |
| TC-06 | replies + conversation | Пагинация, структура top-level vs flattened |
| TC-07 | Невалидный ID, размер страницы, metrics, text | Ошибка до запроса |
| TC-08 | 400/401/403/429/5xx, Graph error JSON, timeout | Типизированная ошибка, отсутствие секретов |
| TC-09 | WRITE_DISABLED | Write tools отсутствуют, прямой вызов сервиса запрещён |
| TC-10 | Write-enabled, create | Container POST, GET статуса FINISHED, затем publish POST ровно один раз, ID из fixture |
| TC-11 | Reply | reply_to_id в запросе создания |
| TC-12 | Container create failed / publish timeout | Не публикует при неудаче создания; не повторяет POST при тайм-ауте |
| TC-13 | Token accidental log / response | Не выводится в logs/result; raw paging.next не виден |
| TC-14 | STDIO | stdout только JSON MCP, логи stderr; клиент корректно завершает процесс |
| TC-15 | Missing config / wrong expected account | Понятная ошибка, действие не выполняется |

При включении записи проверяются восемь инструментов, их параметры и подсказки
readOnlyHint и idempotentHint. Тесты имитируют тайм-аут на каждом этапе, ошибку
контейнера, HTTP 5xx и неподтверждённый ID. Повторный POST проваливает тест.

## Ручная приёмка
- Запустить JAR в локальном доверенном MCP-клиенте с собственным валидным токеном (чтение).
- Попросить получить профиль, последние 5 постов, аналитические показатели одного поста и его ответы.
- Сверить ID и данные с разрешённым аккаунтом. Отсутствие аналитики/ответов не трактовать как доказательство нулей.
- Только по отдельному согласию включить write-mode и опубликовать заранее согласованный тестовый текст; подтвердить возвращённый ID через чтение и интерфейс.
- Если тестовый аккаунт не готов или доступы отсутствуют — задокументировать ограничение, оставить статус live verification pending.

## CI
GitHub Actions на Java 21: mvn -B clean verify; тесты и построение JAR. Secret scanning; не передавать real access token в CI. Не запускать release/publish на непроверенном коммите. Покрытие — качественная цель, а не неподтверждённое заявление; критические сценарии обязательны независимо от процента покрытия.
