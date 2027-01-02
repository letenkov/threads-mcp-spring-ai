# MCP Inspector без AI-клиента

[Документация](../README.md) · [English](../en/mcp-inspector.md) · v0.18.0

[Inspector](https://github.com/modelcontextprotocol/inspector) запускает локальный сервер Java и позволяет вручную вызвать инструмент. Нужен доверенный компьютер с Java 21, Node.js и npx. Команды рассчитаны на терминал macOS/Linux. CLI проверен на macOS. Шаги для браузера приведены как инструкция, отдельно их не проверяли.

## Проверка без аккаунта

Для CLI откройте [первый вызов](getting-started.md). Для браузера выполните команду в папке с [проверенным JAR](installation.md) в терминале без секретов.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false
```

1. Откройте локальную ссылку из терминала. Не передавайте ссылку и токен сессии другим людям. Не открывайте сетевой доступ к прокси Inspector.
2. Выберите **STDIO**, проверьте команду и аргументы. Нажмите **Connect → Tools → List Tools**. Должны появиться [девять инструментов чтения](tools.md).
3. Выберите `threads_get_profile`, оставьте аргументы пустыми и нажмите **Run Tool**. Ожидается `NOT_AUTHORIZED`. При таком запуске токен всегда отключён.
4. Отключитесь и нажмите Ctrl+C в терминале. Интерфейс в браузере принадлежит Inspector. При запуске по STDIO сервер не открывает HTTP-порт.

## Подключение тестового аккаунта

Получите [токен Threads](meta-setup.md) и [настройте приватный файл](configuration.md#как-использовать-env). Откройте корень проекта, где находятся `scripts/`, `target/` и `.env`. Оставьте `THREADS_WRITE_ENABLED=false`. Не экспортируйте токен в окружение терминала, где запускаете npx.

**Проверки CLI без обращений к API.** Каждая команда запускает новый процесс. Список инструментов доступен даже с просроченным токеном. Вторая команда должна вернуть `INVALID_ARGUMENT` и код выхода 5, так как размер страницы больше 50.

В сборке v0.18.0 для чтения проектного `.env` укажите `--env-file` сразу после `run_local.py`. В загрузчике v0.15.0 этот флаг не нужен.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/list
```

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_threads --tool-arg limit=51
```

**Реальное чтение.** Выполняйте только для согласованного доступа к аккаунту. Сначала сверьте `id` и `username`. При несовпадении остановитесь.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_profile
```

Затем получите до пяти публикаций. Используйте строковый ID одной из них для просмотра [метрик и ответов](tools.md).

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_threads --tool-arg limit=5
```

**Вариант для браузера.** Из той же папки запустите Inspector с загрузчиком.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 python3 -I "$PWD/scripts/run_local.py" --env-file
```

Повторите шаги подключения. Выберите инструмент по имени и заполните только поля из `arguments`. Для массива, например `metrics`, добавляйте значения по одному. Завершив работу, остановите Inspector.

> [!WARNING]
> При включённой записи кнопка Run Tool может привести к реальной публикации. Оставляйте режим чтения для проверки и диагностики. До записи изучите [правила публикации](publishing.md).

[Проблемы подключения](troubleshooting.md) · [Другие клиенты](clients.md)
