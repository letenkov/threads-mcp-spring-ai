# Roadmap · План развития

[Documentation](README.md) · [Changelog](../CHANGELOG.md) · [History](archive/README.md)

## v0.1.0 · Released / Выпущено

Local STDIO, six read tools and two optional text publishing tools.
[Download the release](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.1.0)
or read the [limits](en/limitations.md).

Локальный STDIO, шесть инструментов чтения и два инструмента записи текста.
[Ограничения релиза](ru/limitations.md).

## v0.2.0 · In development / В разработке

[Test HTTP from source](en/streamable-http.md) · [Проверить HTTP из исходников](ru/streamable-http.md)

[Implementation status and acceptance criteria · Ход работ и критерии приёмки](development/v0.2.0-plan.md)

The development build adds Streamable HTTP alongside local STDIO. ChatGPT reads worked
through OpenAI Tunnel. Public HTTPS and OAuth sign-in are still unverified.
Version 0.1.0 has no remote endpoint. No release date has been set.

В сборке из исходников есть Streamable HTTP и локальный STDIO. Чтение в ChatGPT через
OpenAI Tunnel проверено. Публичный HTTPS и вход через OAuth ещё предстоит проверить.
В v0.1.0 удалённой точки подключения нет. Дата выхода не назначена.

| Step | Задача |
|---|---|
| Define client authentication, HTTPS, Origin checks and session isolation | Определить аутентификацию клиента, требования HTTPS, проверку Origin и изоляцию сессий |
| Add a separate transport mode and keep STDIO free of listening ports | Добавить отдельный режим транспорта. Сохранить STDIO без прослушивания портов |
| Reject unauthorized access before contacting Meta and verify read-only defaults | Отклонять запросы без авторизации до обращения к Meta. Проверить режим чтения по умолчанию |
| Test discovery and reading in ChatGPT before considering writes | Проверить обнаружение инструментов и чтение в ChatGPT до включения записи |

Writes still require confirmation of the account, exact text and target.
Media, OAuth automation and additional endpoints remain separate proposals.

Для записи по-прежнему потребуется подтверждение аккаунта, текста и адресата.
Медиа, автоматизация OAuth и новые операции API остаются отдельными предложениями.
