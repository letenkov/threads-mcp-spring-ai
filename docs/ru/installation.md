# Установка Threads MCP

[Документация](../README.md) · [English](../en/installation.md) · v0.17.1

[Главная](../../README.ru.md) · [Быстрый старт](getting-started.md)

[Установка на Windows, macOS и Linux · JAR и плагин Threads MCP](plugin-installation.md)

## Выберите способ запуска

| Задача | Что потребуется |
|---|---|
| [Установить ZIP плагина](plugin-installation.md#2-первый-запуск-zip) | Java 21, Codex CLI, unzip и локальное хранилище POSIX. Проверено на macOS. Установка на Linux не проверена. Нативная Windows не поддерживается |
| Подключить готовый клиент STDIO | Java 21 и JAR из релиза |
| Проверить инструменты без AI-клиента | Дополнительно Node.js с npx для MCP Inspector |
| Использовать приватный .env проекта | Дополнительно Python 3 и файлы проекта на macOS/Linux |
| [Собрать или изменить сервер](../development/building.md) | Исходники, JDK 21, Maven Wrapper и Python 3 для проверки JAR |

## Установите Java

**Установите Java 21 LTS.** Для готового JAR и ZIP достаточно
[Eclipse Temurin JRE 21](https://adoptium.net/temurin/releases/?version=21&package=jre).
Для сборки из исходников выберите [JDK 21](https://adoptium.net/temurin/releases/?version=21&package=jdk).
Если JDK 21 уже установлен, дополнительно устанавливать JRE не нужно.
Java в архив не входит.

Выберите свою ОС и процессор (Apple Silicon — aarch64, Intel или AMD 64 бита — x64).
Добавьте каталог `bin` Java 21 в PATH и полностью перезапустите клиент.
В новом терминале выполните `java -version`. Первая строка должна содержать
версию `21` или `21.0.x`. Проверьте путь командой `where.exe java` на Windows
или `command -v java` на macOS и Linux. Если клиент не находит Java, проверьте
его PATH. При прямом подключении JAR можно задать абсолютный путь к Java 21.

## Скачайте и проверьте файлы

Сохраните оба файла одного релиза в отдельной папке. Оставьте исходные имена.

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.17.1/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.17.1/threads-mcp-spring-ai.jar.sha256)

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
> Если проверка не прошла, остановитесь. Сверьте имена и версии и заново скачайте оба файла из [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.17.1).

## Подключите клиент

Для [локальных профилей](configuration.md#именованные-локальные-профили) нужны Java 21 и приватное хранилище POSIX.
Вместо `target/threads-mcp-spring-ai.jar` укажите путь к скачанному JAR.
Для именованного профиля замените аргумент Spring в примерах двумя аргументами, `--profile` и именем профиля.
Для `default` уберите все аргументы после пути к JAR. Для запуска через окружение оставьте аргумент Spring.

Перейдите к [MCP Inspector](mcp-inspector.md) или перенесите в клиент настройки из
[JSON](../../examples/mcp-client.example.json) или [TOML для Codex](../../examples/codex.example.toml).
Замените весь путь к JAR, включая каталог `target/` из примера, на абсолютный путь к скачанному файлу.
Передайте каждый аргумент отдельным элементом массива. Клиент сам запустит Java и будет
общаться с сервером через стандартные ввод и вывод. URL и порт для подключения отсутствуют.

## Как использовать .env

Следуйте [инструкции для загрузчика](configuration.md#как-использовать-env) на macOS/Linux. Все шесть переменных перечислены в [настройках сервера](configuration.md#настройки-сервера).
