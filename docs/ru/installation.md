# Установка Threads MCP v0.1.0

[Главная](../../README.ru.md) · [English](../en/installation.md) · [Быстрый старт](getting-started.md)

## Выберите способ запуска

| Задача | Что потребуется |
|---|---|
| Подключить готовый клиент STDIO | Java 21 и JAR из релиза |
| Проверить инструменты без AI-клиента | Дополнительно Node.js с npx для MCP Inspector |
| Использовать приватный .env проекта | Дополнительно Python 3 и файлы проекта на macOS/Linux |
| [Собрать или изменить сервер](../development/building.md) | Исходники, JDK 21, Maven Wrapper и Python 3 для проверки JAR |

## Установите Java

Установите [Temurin JDK 21](https://adoptium.net/temurin/releases/?version=21) для своей ОС и процессора.
В новом терминале выполните `java -version`. В выводе должна быть версия 21.
Если графический клиент видит другую Java, укажите в его настройках абсолютный путь к исполняемому файлу Java 21.

## Скачайте и проверьте файлы

Сохраните оба файла одного релиза в отдельной папке. Оставьте исходные имена.

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.1.0/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.1.0/threads-mcp-spring-ai.jar.sha256)

Откройте терминал в этой папке. Выполните команду для своей системы.

**macOS**

```bash
shasum -a 256 -c threads-mcp-spring-ai.jar.sha256
```

**Linux**

```bash
sha256sum -c threads-mcp-spring-ai.jar.sha256
```

Ожидаемый результат — `threads-mcp-spring-ai.jar: OK`. В Windows выполните
`Get-FileHash .\threads-mcp-spring-ai.jar -Algorithm SHA256` в PowerShell и сравните
хеш с первым значением из файла контрольной суммы без учёта регистра. Windows не проверялась.

> [!IMPORTANT]
> Если проверка не прошла, остановитесь. Сверьте имена и версии и заново скачайте оба файла из [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.1.0).

## Подключите клиент

Перейдите к [MCP Inspector](getting-started.md) или перенесите в клиент настройки из
[JSON](../../examples/mcp-client.example.json) или [TOML для Codex](../../examples/codex.example.toml).
Замените весь путь к JAR, включая каталог `target/` из примера, на абсолютный путь к скачанному файлу.
Оставьте каждый аргумент отдельной строкой массива. Клиент сам запустит Java и будет
общаться с сервером через стандартные ввод и вывод. URL и порт для подключения отсутствуют.

## Как использовать .env

Этот вариант для macOS/Linux требует [файлов проекта v0.1.0](https://github.com/letenkov/threads-mcp-spring-ai/archive/refs/tags/v0.1.0.zip).
Распакуйте архив, создайте каталог `target/` в корне проекта и положите туда проверенный JAR.
В корне проекта создайте приватный `.env` из [.env.example](../../.env.example), только если файла ещё нет.

```bash
if [ ! -e .env ] && [ ! -L .env ]; then
  (umask 077 && cp -n .env.example .env)
fi
[ -f .env ] && [ ! -L .env ] && chmod 600 .env
```

Используйте обычный файл своего пользователя. Символические ссылки запрещены.
Введите пользовательский токен Threads в локальном редакторе и оставьте запись выключенной.
[Загрузчику](../../scripts/run_local.py) нужен непустой токен. Выберите
[настройки клиента для macOS/Linux](../../examples/codex-posix.example.toml) и перезапустите его.
Для проверки без токена используйте прямой запуск JAR.

## Настройки сервера

| Переменная | Назначение |
|---|---|
| `THREADS_ACCESS_TOKEN` | Пользовательский токен для реальных вызовов. Обязателен для загрузчика |
| `THREADS_USER_ID` | Необязательный ID ожидаемого профиля, 1–32 цифры |
| `THREADS_API_VERSION` | Только `v1.0` |
| `THREADS_WRITE_ENABLED` | По умолчанию `false`. Перед включением изучите [правила публикации](../../README.ru.md#публикация-и-ограничения) |
| `THREADS_CONNECT_TIMEOUT` | Ожидание соединения для каждого запроса, по умолчанию `5s` |
| `THREADS_READ_TIMEOUT` | Ожидание ответа для каждого запроса, по умолчанию `30s` |

Для загрузчика укажите положительное целое число с суффиксом `ms`, `s` или `m` в диапазоне от 1 мс до 5 минут. После изменений перезапустите сервер.
