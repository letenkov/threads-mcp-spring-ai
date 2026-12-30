# Первый вызов без AI-клиента

[Документация](../README.md) · [English](../en/getting-started.md) · v0.13.0

[Главная](../../README.ru.md) · [Установка](installation.md)

Проверьте локальное подключение через MCP Inspector. Аккаунт Threads, Codex и ChatGPT
для проверки не нужны. Команды не читают данные из Threads и ничего не публикуют.

## 1. Подготовьте терминал

[Проверьте JAR](installation.md). Установите [Node.js с npx](https://nodejs.org/en/download)
для Inspector. Выполните `node -v` и `npx --version`. Проверено с Node.js 26.15.1 и Inspector 2.20.0.
При первом запуске npx может скачать Inspector из npm.

Откройте терминал macOS или Linux в папке с JAR. Используйте окружение без секретов.
Команды передают пустой токен и выключают запись. Каждая запускает свой процесс сервера.

## 2. Получите список инструментов

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/list
```

В списке должно быть восемь инструментов, включая `threads_get_profile`. Сверьте имена
с [таблицей возможностей](../../README.ru.md#что-можно-делать). Журнал запуска в stderr допустим.

## 3. Проверьте вызов профиля

Выполните эту команду отдельно от скриптов сборки.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/call --tool-name threads_get_profile
```

**Ожидаемый результат** — `isError: true`, `NOT_AUTHORIZED` и код выхода Inspector 5.
Сервер получил вызов и отклонил его из-за намеренно пустого токена.
Локальная связь работает. Права доступа к Meta на этом шаге не проверяются.

## 4. Прочитайте свой профиль

Перейдите к [Inspector с приватным токеном](mcp-inspector.md) или [настройке клиента](clients.md).
Команды выше всегда обнуляют токен. Не вставляйте секрет в командную строку.
Вызовите `threads_get_profile` с аргументами `{}`. Перед чтением постов сверьте `id` и `username`.

## Диагностика

| Симптом | Что делать |
|---|---|
| Unable to access jarfile | Выполните `pwd` и убедитесь, что проверенный JAR лежит в этой папке |
| Java ждёт ввода | Процесс STDIO ждёт клиента. Завершите его через Ctrl+C и выполните шаг 2 |
| npx не найден | Проверьте установку Node.js и npm или используйте [прямое подключение](installation.md#подключите-клиент) |
| Реальный профиль по-прежнему возвращает NOT_AUTHORIZED | Проверьте срок действия токена и окружение сервера. Прямой запуск JAR игнорирует .env |

[Подробная диагностика](troubleshooting.md) · [Документация](../README.md)
