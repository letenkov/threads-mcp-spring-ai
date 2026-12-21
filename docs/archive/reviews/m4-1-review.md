# M4.1 · Ревью Threads MCP перед релизом 0.1.0

> Архив v0.1.0 · [Контекст и актуальная документация](../README.md)

21 декабря 2026 года · `main` · `b3d49c3d87c6b5d05c4a2ebafb926dcc54802935`

> Ниже зафиксировано состояние исходного коммита. Исправления и повторные проверки описаны в [отчёте M4.2](m4-2-verification.md).

**Рекомендация — отложить релиз до исправления M41-01.** При включённой
записи ошибочный вызов с адресатом ответа может создать самостоятельный пост.
До исправления используйте режим чтения. Автоматические тесты прошли, но этот
случай в них отсутствует.

Проверены код и тесты M0–M3, запуск из JAR, обработка ответов на фикстурах,
сборка, состав JAR и настройки GitHub. Все дополнительные вызовы выполнялись
локально без реальных учётных данных. В рамках ревью сервер, конфигурация
аккаунта и тесты проекта не изменялись. Результаты реального прогона M3
см. в [журнале](../v0.1.0/build-status.md).

## Замечания по приоритету

### M41-01 · Высокий · Инструмент создания игнорирует адресата

**Подтверждено через STDIO на фикстурах.** В режиме записи клиент передал
`threads_create_thread` аргументы `{"text":"test","threadId":"123"}`.
Сервер вернул `isError=false`, `postId=8001`, `containerId=7001`.
Фикстура проверила создание с телом `media_type=TEXT&text=test` без
`reply_to_id`. В таком вызове ожидаемый ответ окажется отдельным постом.
При выключенной записи инструмент отсутствует.

В [WriteTools.java:13–18](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/mcp/WriteTools.java#L13-L18)
объявлен только text. Схема из tools/list разрешает дополнительные поля
по [правилам JSON Schema](https://json-schema.org/understanding-json-schema/reference/object#additionalproperties).
К моменту [вызова create](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/service/PublishingService.java#L27-L35)
адресат уже потерян. Это расходится с [политикой валидации](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/docs/MCP_TOOLS.md#L47)
и влияет на FR-07/08. Подтверждение текста в клиенте не выявляет потерю параметра.

**M4.2.** Закрыть входные схемы инструментов для дополнительных ключей
(`additionalProperties: false`) и проверить применение правила в рантайме
до связывания аргументов. Не переключать create на reply автоматически.
Сначала проверить оба write-инструмента, затем остальные шесть.

**Приёмка.** Неверная комбинация выше и дополнительный ключ в reply дают
ошибку без HTTP. Следом корректные create и reply проходят на тех же
ожиданиях MockRestServiceServer. Для reply в первом POST есть ровно один
`reply_to_id`. Сверить объявленные схемы и фактические вызовы STDIO.

### M41-02 · Средний · Нет сверки ID отдельного поста

**Подтверждено на смоделированном несовпадении.** Запрос
`threads_get_thread {"threadId":"999"}` получил от фикстуры объект с ID
`123`. Сервер сообщил об успехе. Если клиент сверяет публикацию перед
ответом, он может показать пользователю текст другого поста. Случай со
стороны реального Meta API не наблюдался.

[ThreadsApiClient.java:60–71](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java#L60-L71)
проверяет формат входного ID и непустой ID ответа независимо. В отличие от
сверки профиля, сравнения значений нет. FR-04 требует конкретный пост.

**M4.2.** Сверять полученный ID с запрошенным. При расхождении вернуть
`UPSTREAM_ERROR` без содержимого поста. В тесте задать конкретный URI запроса,
вернуть другой ID, проверить отсутствие текста и в content, и в structuredContent.
Сохранить положительный случай для совпадающих ID.

### M41-03 · Средний · Для неверных аргументов есть два формата ошибок

**Подтверждено на JAR без токена.** Все строки ниже вернули `isError=true`.

| Вызов | Результат |
|---|---|
| `threads_get_threads {"limit":0}` | `structuredContent.code=INVALID_ARGUMENT` и JSON в content |
| `threads_get_threads {"limit":1.5}` | Только текст ошибки схемы |
| `threads_get_thread {}` | Только текст ошибки схемы |
| `threads_create_thread {"text":12}` | Только текст ошибки схемы |

[ToolResults.java:9–21](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/mcp/ToolResults.java#L9-L21)
обрабатывает Failure из операции. Проверка типа и обязательности выполняется
раньше. Клиент, написанный по [контракту](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/docs/MCP_TOOLS.md#L6-L8), не всегда
может прочитать код ошибки. Тестовый помощник
[StdioTest.java:44–50](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/test/java/ru/letenkov/threadsmcp/mcp/StdioTest.java#L44-L50)
всегда ожидает structuredContent. Ложного успеха в этих четырёх случаях нет.

**M4.2.** По возможности унифицировать ошибки на границе MCP без отключения
валидации SDK. Если SDK управляет форматом, отдельно описать его ошибки и
обработку отсутствующего structuredContent. Включить четыре случая в STDIO-тесты.
Проверить, что клиент распознаёт отказ, а в ответе и stderr нет секретов
или сырого тела Meta. См. FR-10 и NFR-06.

### M41-04 · Средний · Ответ аналитики может содержать незапрошенные метрики

**Подтверждено на фикстурах.** Для ACCOUNT с `metrics=["views"]` вернулись
views и likes. Для POST с `metrics=["likes"]` вернулись likes и views.
[ThreadsApiClient.java:99–125](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java#L99-L125)
ограничивает метрики запроса, затем переносит каждую строку ответа в items.
Для вызывающего клиента состав отчёта может отличаться от запрошенного.
Это проверка устойчивости к расхождению с upstream, а не наблюдение за живыми данными.

**M4.2.** Возвращать только запрошенные метрики. Зафиксировать поведение при
неизвестных и дублирующихся именах. Сохранить различие между отсутствующим
значением, пропущенной строкой и реальным нулём. Проверить обе цели
на фикстурах с лишней и отсутствующей строками. См. FR-05 и NFR-05/07.

### M41-05 · Низкий · Результат smoke-теста не учитывает завершение JAR

**Статическое наблюдение.** [smoke_stdio.py:108–122](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/scripts/smoke_stdio.py#L108-L122)
выводит PASS до закрытия stdin и ожидания завершения. Принудительная остановка
и ненулевой код выхода не меняют результат. В текущем прогоне сбой завершения
не наблюдался. JUnit отдельно проверяет выход тестового сервера.

**M4.2 или M4.4.** Считать запуск успешным только после EOF, проверки хвоста
stdout и нулевого кода выхода. Проверить обычное завершение, ненулевой код и
зависание после последнего ответа на локальном тестовом процессе. См. TC-14.

## Архитектура и границы доверия

| Переход | Кто принимает решение и что передаётся | Свидетельство |
|---|---|---|
| Оператор → процесс | Локальный пользователь выбирает аккаунт, токен и режим. Загрузчик проверяет владельца, файл и допустимые ключи. Прямой запуск JAR использует окружение. | [run_local.py:20–58](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/scripts/run_local.py#L20-L58), [application.yml:24–33](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/resources/application.yml#L24-L33) |
| Пользователь → MCP-клиент | Клиент проверяет действие, точный текст и цель. Сервер не получает отдельного доказательства согласия. Содержимое постов и ответов недоверенное. | [Архитектура](../v0.1.0/architecture-proposal.md), [WriteTools](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/mcp/WriteTools.java#L10-L28) |
| MCP → сервис | Регистрация зависит от режима. Сервис повторно проверяет режим и текст. В ответе на комментарий требуется ID. | [PublishingService.java:22–46](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/service/PublishingService.java#L22-L46) |
| Сервис → Meta | Фиксированный HTTPS-хост, Bearer, редиректы выключены. При заданном ожидаемом ID перед созданием контейнера сверяется профиль. | [HTTP-клиент](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java#L41-L57), [формирование запроса](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java#L178-L214) |
| Meta → сервис → клиент | Публикация только при FINISHED. Сервис помечает ошибки записи retryable=false. При неизвестном результате оператор вручную сверяет аккаунт. | [PublishingService.java:42–59](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/service/PublishingService.java#L42-L59), [ApiErrorMapper](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/java/ru/letenkov/threadsmcp/client/ApiErrorMapper.java#L28-L49) |

Проверка статуса однократная. При IN_PROGRESS сервер останавливается без
публикации. Это документированное ограничение. Отдельный повторный вызов
клиента является новой операцией. Защита от дубликатов между вызовами и
подтверждение в интерфейсе клиента остаются ответственностью оператора.

В составе JAR присутствуют библиотеки Spring AI MCP и общие типы Spring AI.
В проекте нет провайдера модели, БД, удалённого MCP-транспорта, генерации текста
или фоновой публикации. В [конфигурации](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/main/resources/application.yml#L4-L22)
отключён веб-режим. Входные данные не выполняются сервером как инструкции.

## Проверки и доказательства

- macOS arm64, JDK 21.0.13.1, Wrapper с Maven 3.9.9. Команда
  `./mvnw -B --no-transfer-progress clean verify` завершилась BUILD SUCCESS.
  В четырёх XML Surefire 45 тестов, 0 ошибок, 0 пропусков. Из них 26 проверок
  публикации, 16 HTTP-клиента, 2 STDIO и 1 диагностического инструмента.
- `python3 -m unittest discover -s scripts -p 'test_*.py'` — 4 из 4.
  `python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar` — 3 запуска,
  протокол 2025-11-25, каталоги 6, 7 и 8 соответственно.
- Для M41-01/02/04 использован [FixtureServer](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/test/java/fixture/FixtureServer.java#L23-L45)
  в отдельном процессе с синтетическим токеном. Для повторения используйте порядок
  вызовов [StdioTest](https://github.com/letenkov/threads-mcp-spring-ai/blob/b3d49c3d87c6b5d05c4a2ebafb926dcc54802935/src/test/java/ru/letenkov/threadsmcp/mcp/StdioTest.java#L91-L106)
  с соответствующей заменой аргументов. Фикстуры чтения идут по порядку независимо
  от URI. Поэтому вывод касается проверки возвращаемых данных. Порядок и тела POST
  контролирует мок. Дополнительные наблюдения не входят в число 45 штатных тестов.
- Проверены список файлов JAR и индекс Git. В JAR не обнаружены .env и тестовые
  фикстуры. Из файлов .env в Git отслеживается только .env.example. На момент
  проверки GitHub сообщает enabled для secret scanning и push protection.
  Это настройки репозитория, отдельного шага сканирования в [CI](../../../.github/workflows/ci.yml) нет.
- Ранее проведённая проверка API описана в [BUILD_STATUS.md](../v0.1.0/build-status.md).
  Ревью не проверяло интерфейс подтверждения Codex, Windows, поведение сети
  с реальным токеном, все транзитивные зависимости на известные дефекты и
  идентичность повторных сборок. Проверка не является разрешением на релиз.

## Решение для M4.2

Сначала устранить M41-01 и подтвердить отсутствие HTTP при ошибочной цели.
Затем проверить M41-02–04 на новых регрессионных тестах и закрыть M41-05
до выпуска. Новые сервисы, БД и серверный интерфейс подтверждения для этих
правок не требуются. Полная матрица приёмки FR/NFR и решение о выпуске остаются
за следующими этапами.
