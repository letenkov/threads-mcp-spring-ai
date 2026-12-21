# Журнал M0–M2 · 21.12.2026

Итоговый прогон на macOS arm64 выполнен с Homebrew OpenJDK 21.0.13.1,
Maven Wrapper 3.3.4 и Maven 3.9.9. В манифесте JAR указан Build-Jdk-Spec 21.
Штатная сборка прошла с упаковщиком 4.2.1, все 18 тестов и оба запуска
STDIO успешны. Inspector CLI обнаружил шесть инструментов на JDK 21.
Первые проверки M0–M2 выполнялись на Temurin 25.0.5.1 с `--release 21`.

| Этап | Surefire | Проверка протокола 2025-11-25 |
|---|---|---|
| M0 | 1 | initialize, tools/list, диагностический pong |
| M1 | 13 | Три инструмента, NOT_AUTHORIZED без токена, отдельный запуск с ping |
| M2 | 18 | Шесть инструментов, вызовы через дочерний STDIO-процесс с MockRestServiceServer, отдельная проверка JAR с ping и без него |

На каждом этапе в успешном прогоне 0 failures, 0 errors, 0 skipped.
В M2 это 16 проверок клиента, 1 тест ping и 1 интеграционный тест STDIO.
Фикстуры синтетические. Все HTTP-запросы тестов перехватываются в памяти.

## Сборка

При первом прогоне Maven Central был недоступен. Для M0–M2 временно
использовался упаковщик 4.2.0. После загрузки зависимостей штатный
spring-boot-maven-plugin 4.2.1 успешно собрал JAR. Повторный запуск
через Maven Wrapper 3.3.4 с Maven 3.9.9 также прошёл.

```bash
./mvnw -B --no-transfer-progress clean verify
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

[Инструкция по проверке](MCP_CHECK.md) включает MCP Inspector и Codex.
В Inspector CLI 2.20.0 с Node.js 26.15.1 проверены tools/list и
tools/call для threads_get_profile без токена. Получены шесть инструментов
и ожидаемая ошибка NOT_AUTHORIZED (код выхода Inspector 5).

Внутри JAR проверены spring-boot-4.2.1 и spring-ai-starter-mcp-server-2.1.1.
[Пара версий Spring](https://spring.io/blog/2026/12/18/spring-ai-2-1-1-and-2-0-4-available-now/),
[настройка STDIO](https://docs.spring.io/spring-ai/reference/mcp/server/stdio-sse.html)
и [аннотации](https://docs.spring.io/spring-ai/reference/mcp/annotations/server.html)
сверены с документацией и проверены запуском.

## Примеры из StdioTest

Показаны аргументы tools/call и выбранные поля structuredContent.

| Вызов | Результат |
|---|---|
| `threads_get_profile {}` | `{"id":"42","username":"fixture"}` |
| `threads_get_threads {}` | первый ID `123`, nextCursor `a+/=` |
| `threads_get_thread {"threadId":"123"}` | `{"text":"Привет","hasReplies":true}` |
| `threads_get_insights {"target":"ACCOUNT","metrics":["views","likes"]}` | views за два дня 12 и null, likes totalValue 0 |
| `threads_get_insights {"target":"POST","threadId":"123","metrics":["likes","views"]}` | likes 7, views без значений |
| `threads_get_replies {"threadId":"123"}` | ID 456, nextCursor next1 |
| `threads_get_conversation {"threadId":"123"}` | ID 456 и 789, nextCursor next2 |

Локальный запуск с .env проверен тремя тестами Python на синтетических данных.

## Проверка реального аккаунта через MCP STDIO · 21.12.2026

Первоначально Meta отклонила токен (HTTP 401, Graph 190). При повторной проверке
все шесть инструментов чтения отработали без ошибок.

- Профиль совпал с ожидаемым THREADS_USER_ID.
- Получены две страницы по 5 публикаций с переходом по nextCursor.
- ID отдельного поста совпал с ID из списка.
- Получены значения views и likes для аккаунта, likes и replies для поста.
- Для выбранного поста replies и conversation вернули пустые списки.
  Непустые обсуждения проверены только на фикстурах.

Запросов записи не было.

## Подключение Codex · 21.12.2026

Codex CLI 0.179.0 запускает сервер threads через локальный загрузчик
`scripts/run_local.py`. В пользовательском конфиге указаны только команда
и аргументы запуска. Через `mcpServerStatus/list` в Codex app-server проверено
обнаружение всех шести инструментов. Проверка каталога не вызывает Meta.
Реальные запросы выше выполнялись отдельным клиентом STDIO.

Вызовы из чата Codex, графический интерфейс Inspector, Windows и GitHub Actions
не проверялись. Лицензия и публикация не согласованы. M3 и M4 не начаты.
