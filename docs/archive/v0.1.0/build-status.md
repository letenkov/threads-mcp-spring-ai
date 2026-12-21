# Журнал сборок и проверок

> Архив v0.1.0 · [Контекст и актуальная документация](../README.md)

## M0–M2 · 21.12.2026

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

[Инструкция по проверке](https://github.com/letenkov/threads-mcp-spring-ai/blob/v0.1.0/docs/MCP_CHECK.md) включает MCP Inspector и Codex.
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
не проверялись. Лицензия и публикация не согласованы. На момент проверки M2 запись ещё не реализовывалась.

## M3 · 21.12.2026

Локальная ветка `feat/text-publishing`. Проверки выполнялись на JDK 21
для автоматических тестов без токена Meta, с подменой HTTP на уровне тестового RestClient.

| Проверка | Результат |
|---|---|
| `./mvnw -B --no-transfer-progress clean verify` | 45 тестов, 0 ошибок, 0 пропусков |
| PublishingServiceTest | 26 проверок режима, текста, адресата, запросов и отказов |
| StdioTest | Два процесса с фикстурами, проверены каталоги из 6 и 8 инструментов |
| Остальные Java-тесты | 16 проверок чтения и тест ping |
| Python unittest | 4 проверки загрузчика на временных файлах |
| smoke_stdio.py | Три запуска JAR без токена. По умолчанию 6 инструментов, с ping 7, с записью 8 |

Оба инструмента на фикстурах получили postId 8001 и containerId 7001.
Тайм-аут публикации вернул PUBLISH_OUTCOME_UNKNOWN, containerId 7001
и retryable=false. Повторных POST не было. При IN_PROGRESS публикация
не отправляется. Отдельной проверки задержки обработки не было.

## T14 · 21.12.2026 · Реальная публикация и ответ

Владелец подтвердил оба точных текста и размещение ответа под новым постом.
Для проверки использован отдельный локальный клиент STDIO. До записи сверены
ожидаемый профиль и отсутствие совпадений среди последних десяти постов.

- В отдельном процессе с записью доступны 8 инструментов. Оба контейнера были
  готовы при первой проверке. Вызовы создания поста и ответа выполнены по одному разу.
- ID и текст поста подтверждены в публикациях аккаунта и через threads_get_thread.
- После завершения процесса записи новый процесс показал 6 инструментов чтения.
  ID, автор и текст ответа совпали в threads_get_replies и threads_get_conversation.
- Рабочий .env не изменялся. Публикации оставлены в Threads.

Проверка выполнена через API. Отображение в пользовательском интерфейсе Threads
и подтверждение через интерфейс Codex не проверялись. Результаты CI доступны в [GitHub Actions](https://github.com/letenkov/threads-mcp-spring-ai/actions).

## M4.1–M4.3 · 21.12.2026

[Ревью](../reviews/m4-1-review.md) и [исправления](../reviews/m4-2-verification.md) объединены в
main через [PR №2](https://github.com/letenkov/threads-mcp-spring-ai/pull/2).
[CI для d580f1e](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50789943154)
прошёл. Это проверка сборки после слияния, до правок документации M4.3.

В M4.3 локально повторены clean verify (50 Java-тестов без пропусков),
6 Python-тестов и три запуска smoke-теста готового JAR. Все прошли.

Для проверки FR-11 и T15 использовали [инструкцию](https://github.com/letenkov/threads-mcp-spring-ai/blob/v0.1.0/docs/MCP_CHECK.md) и
[три шаблона](../../../examples). Временный каталог с пробелами в пути содержал
копии JAR, загрузчика и .env.example с синтетическим токеном в приватном .env.
Codex CLI прочитал оба TOML через `codex mcp get threads --json` с отдельным
CODEX_HOME. Команды из полученных настроек и JSON запущены локальным
STDIO-клиентом. Во всех трёх случаях каталог содержал ровно шесть инструментов.
При прямом запуске без токена профиль вернул NOT_AUTHORIZED. Для загрузчика
выполнены только инициализация и получение каталога.

Рабочий .env не использовался. В M4.3 не проверялись чистая установка JDK,
Windows, вызовы из чата Codex, графические интерфейсы и реальные запросы Meta.

## M4.4 · Воспроизводимость сборки и CI · 21.12.2026

[PR №3](https://github.com/letenkov/threads-mcp-spring-ai/pull/3) объединён
в main. [CI коммита 7e490ed](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50790771687)
прошёл на прежней версии workflow.

Две распаковки исходников 5e913d8 из Git имели то же дерево, что и 7e490ed.
В обеих прошли 50 Java-тестов. У JAR различались SHA-256. Содержимое и порядок
всех 227 записей совпали, у 46 записей различались метки времени.

После установки `project.build.outputTimestamp` в [pom.xml](../../../pom.xml)
повторены две сборки из отдельных каталогов на macOS arm64, Homebrew OpenJDK
21.0.13.1 и Maven Wrapper 3.3.4 с Maven 3.9.9. На каждом прогоне выполнены
50 Java-тестов (4 XML Surefire, 0 ошибок, отказов и пропусков), 6 Python-тестов
и 3 запуска JAR по STDIO. Все прошли. Сравнение `cmp` подтвердило совпадение
байтов. SHA-256 обеих сборок

```text
033788397752d69efc15ff88676dda22d8c5432fdeee6f4e4f9768acd0bb3db8
```

Ещё две сборки выполнены с пустыми раздельными каталогами MAVEN_USER_HOME
и maven.repo.local. Wrapper загрузил Maven с проверкой SHA-256, зависимости
получены заново. Обе сборки прошли по 50 Java-тестов без пропусков и дали
тот же JAR по cmp и SHA-256. Команды проверки из README также прошли.

В первых двух копиях после исправления использован синтетический .env. Контрольная строка отсутствовала
в содержимом записей JAR, журналах сборки и smoke-теста, отчётах Surefire.
Рабочие секреты и реальные вызовы Meta не использовались.

[Workflow](../../../.github/workflows/ci.yml) проверен через actionlint. Все команды
run выполнены локально. Две последовательные сборки дали тот же SHA-256.
Временный репозиторий с отслеживаемым .env.local и тестовые архивы с .env,
.env.prod или fixtures отклонены. Проверки путей дополняют защиту GitHub и
не обнаруживают произвольные секреты в содержимом файлов.

Обновлённый workflow ещё не запускался на GitHub. Сравнение выполняется
внутри одного окружения. Совпадение между разными ОС и версиями JDK
не проверялось. [Инструкция для повторения](../../development/building.md#verify-reproducible-packaging).

### Завершение T16

[PR №4](https://github.com/letenkov/threads-mcp-spring-ai/pull/4) прошёл
[проверку ветки](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50792282465)
и [проверку PR](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50792356356),
включая сравнение JAR, проверки файлов и STDIO. После слияния в main
первый запуск остановился на загрузке Maven 3.9.9 через wget.
[Повторный запуск](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50792584860/attempts/2)
для того же коммита d1cebd8 прошёл без изменений кода.

## M4.5 · Подготовка 0.1.0 · 21.12.2026

В локальной ветке подготовлены [CHANGELOG](../../../CHANGELOG.md) и
[черновик описания релиза](../../releases/v0.1.0.md). Maven подставляет
версию проекта в application.yml при сборке. Значения в POM, манифесте
JAR, упакованном application.yml и serverInfo.version совпали во всех
трёх запусках STDIO. Версия сервера 0.1.0, версия протокола 2025-11-25.

Два локальных clean verify прошли по 50 Java-тестов без пропусков.
Пройдены 7 Python-тестов, включая отказ при несовпадении версий, и
3 запуска JAR без токена. Проверки упакованных ресурсов и сравнение
байтов прошли. Локальный SHA-256 JAR версии 0.1.0

```text
1e685f797f166c10ff47c56e6ba42e81118df96eceaa6f4db9fcf81e7bbf31a9
```

[PR №5](https://github.com/letenkov/threads-mcp-spring-ai/pull/5) объединён
в main. [CI после слияния](https://github.com/letenkov/threads-mcp-spring-ai/actions/runs/50793403919)
прошёл для 14b8a36. В M4.5 реальных вызовов Meta не было.

## M4.6 · Проверка артефакта v0.1.0 · 21.12.2026

В чистой распаковке 14b8a36 из Git без .env выполнены clean verify
(50 тестов без ошибок и пропусков), 7 Python-тестов и 3 запуска JAR.
SHA-256 совпал с M4.5. Проверка файла threads-mcp-spring-ai.jar.sha256
прошла. Inspector CLI 2.20.0 обнаружил шесть инструментов чтения.
Вызов threads_get_profile без токена вернул NOT_AUTHORIZED (код выхода 5).
Новых обращений к Meta и публикаций в Threads не было.
Streamable HTTP запланирован для v0.2.0.

Владелец подтвердил [лицензию MIT](../../../LICENSE) и строку
`Copyright (c) 2026 Evgeny Letenkov`. Владелец также подтвердил, что в интерфейсе Threads видны
ранее опубликованный пост и ответ под ним. Подтверждение записи через
интерфейс Codex и запуск на Windows не проверялись.
