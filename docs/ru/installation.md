# Установка Threads MCP

[Документация](../README.md) · [English](../en/installation.md) · v0.3.0

[Главная](../../README.ru.md) · [Быстрый старт](getting-started.md)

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

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.3.0/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.3.0/threads-mcp-spring-ai.jar.sha256)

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
> Если проверка не прошла, остановитесь. Сверьте имена и версии и заново скачайте оба файла из [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.3.0).

## Подключите клиент

Перейдите к [MCP Inspector](mcp-inspector.md) или перенесите в клиент настройки из
[JSON](../../examples/mcp-client.example.json) или [TOML для Codex](../../examples/codex.example.toml).
Замените весь путь к JAR, включая каталог `target/` из примера, на абсолютный путь к скачанному файлу.
Передайте каждый аргумент отдельным элементом массива. Клиент сам запустит Java и будет
общаться с сервером через стандартные ввод и вывод. URL и порт для подключения отсутствуют.

## Как использовать .env

Следуйте [инструкции для загрузчика](configuration.md#как-использовать-env) на macOS/Linux. Все шесть переменных перечислены в [настройках сервера](configuration.md#настройки-сервера).
