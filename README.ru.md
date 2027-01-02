# Threads MCP Spring AI

[English](README.md) · Русский

**v0.19.0** · [Сайт документации](https://letenkov.github.io/threads-mcp-spring-ai/ru/) · [Локальный плагин Threads MCP](docs/ru/plugin-installation.md)

[Запуск HTTP-сервера в Minikube](docs/ru/kubernetes.md) в режиме чтения через kubectl или [Helm 3](docs/ru/kubernetes.md#helm).

[Мониторинг HTTP через Prometheus и Grafana](docs/ru/streamable-http.md#экспорт-prometheus). По умолчанию экспорт выключен.

Экспериментальная функция · [Изображения в Desktop](docs/ru/images.md)

Читайте Threads в нескольких локальных сеансах Codex с одним аккаунтом
и автоматическим продлением токена. Для локального плагина установите Java 21 отдельно.
При запуске отдельного JAR по умолчанию действует ручной режим.

В [плагине Desktop](docs/ru/publishing.md) можно включить публикацию текстовых постов
и ответов. Сервер запрашивает подтверждение в форме MCP перед каждой отправкой.

Ищите публикации по словам или тегу темы и узнавайте, кто вас упомянул. [Права и примеры](docs/ru/tools.md#threads_search_posts).

Сравните, какими постами чаще делятся, где живут подписчики и по каким ссылкам переходят читатели. [Аналитика](docs/ru/tools.md#threads_get_insights).

Если Threads просит подождать, другие сессии того же сервера получают
[оставшееся время](docs/ru/troubleshooting.md) без нового запроса к API.
При временной ошибке шлюза сервер может один раз повторить чтение в пределах общего срока.
По умолчанию процесс допускает четыре одновременных запроса и пять повторов в минуту.
Можно [включить объединение чтений](docs/ru/configuration.md#объединение-одновременных-чтений).
Тогда после отдельных проверок владельца одновременные запросы одного поста смогут разделить один GET.

Если агент дважды за 30 секунд запросил один и тот же недоступный пост
и оба раза получил `NOT_FOUND`, третий вызов вернёт
[`AGENT_LOOP_DETECTED`](docs/ru/troubleshooting.md#повторные-чтения).
Блокировка действует 60 секунд и сохраняется при смене HTTP-сессии
того же владельца в пределах процесса.

**Выберите подключение**

- [JAR v0.19.0](docs/ru/installation.md) для самостоятельного подключения к MCP-клиенту.
- [Локальный плагин для v0.19.0](docs/ru/plugin-installation.md#2-первый-запуск-zip). По умолчанию девять инструментов чтения в локальных сеансах Codex без туннеля. [30 примеров запросов](docs/ru/examples.md).
- [Свой сервер для ChatGPT Web](docs/ru/http-deployment.md) с Docker Compose, HTTPS и OAuth. Восемь инструментов чтения для одного владельца.
- [ChatGPT через OpenAI Tunnel](docs/ru/openai-tunnel.md) для отдельного подключения по HTTP.

[![CI](https://github.com/letenkov/threads-mcp-spring-ai/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/letenkov/threads-mcp-spring-ai/actions/workflows/ci.yml)
[![Релиз](https://img.shields.io/badge/release-v0.19.0-blue)](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.19.0)
[![Java 21](https://img.shields.io/badge/Java-21-orange)](docs/ru/installation.md)
[![MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)
[![M8ven Score](https://m8ven.ai/badge/mcp/letenkov/threads-mcp-spring-ai)](https://m8ven.ai/mcp/letenkov/threads-mcp-spring-ai?s=readme)

Читайте публикации, просматривайте обсуждения и проверяйте статистику одного аккаунта Threads
через локальный клиент Model Context Protocol (MCP). По желанию можно включить публикацию
текстовых постов и ответов. Для проверки через MCP Inspector не нужны ChatGPT, Codex и ключи LLM.

**[Скачать v0.19.0](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.19.0)** ·
[Быстрый старт](docs/ru/getting-started.md) · [Документация](docs/README.md) · [Описание релиза](docs/releases/v0.19.0.md) ·
[Отчёт о проверках](docs/development/v0.19.0-review.md)

## Быстрый старт без аккаунта Threads

1. [Установите Java 21 и проверьте скачанный JAR](docs/ru/installation.md). Исходники и Maven не понадобятся.
2. Откройте терминал в папке с JAR. Для MCP Inspector нужны Node.js и npx. На macOS или Linux выполните команду в терминале без секретов.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/list
```

3. В результате найдите **девять** инструментов чтения, включая `threads_search_posts`. Дальше можно [вызвать профиль без токена](docs/ru/getting-started.md) для проверки ошибок или [подключить аккаунт](#как-подключить-аккаунт).

## Что можно делать

В v0.19.0 в STDIO и Desktop по умолчанию доступны **9 инструментов чтения**. По HTTP доступны восемь. Если включить посты, ответы и изображения, в Desktop будет **13 инструментов**.
[Тренды](docs/ru/configuration.md#trending-topics) добавляют ещё один локальный инструмент чтения. Всего доступно до **14 инструментов**.
Для трендов нужен отдельный токен приложения. Включайте их только в бизнес-приложении, которое соблюдает ограничения Meta на использование данных.
[Именованные профили](docs/ru/configuration.md#именованные-локальные-профили) позволяют запускать отдельные процессы STDIO для разных аккаунтов.

Для чтения данных аккаунта нужны `threads_basic` и [дополнительные права Meta](docs/ru/meta-setup.md), указанные для конкретной задачи.

[Найдите свои ответы](docs/ru/tools.md#threads_get_my_replies) в разных обсуждениях без ID исходной публикации.

| Задача | Инструмент | Доступ |
|---|---|---|
| Проверить подключённый профиль | [`threads_get_profile`](docs/ru/tools.md#threads_get_profile) | Чтение |
| Получить страницу своих публикаций | [`threads_get_threads`](docs/ru/tools.md#threads_get_threads) | Чтение |
| Найти публичные посты | [`threads_search_posts`](docs/ru/tools.md#threads_search_posts) | Чтение + `threads_keyword_search` |
| Тренды по стране (экспериментально) | [`threads_get_trending_topics`](docs/ru/tools.md#threads_get_trending_topics) | [Включить локально](docs/ru/configuration.md#trending-topics) + App Access Token |
| Посмотреть упоминания своего профиля | [`threads_get_mentions`](docs/ru/tools.md#threads_get_mentions) | Чтение + `threads_manage_mentions` |
| Найти пост по ID | [`threads_get_thread`](docs/ru/tools.md#threads_get_thread) | Чтение |
| Получить метрики аккаунта или поста | [`threads_get_insights`](docs/ru/tools.md#threads_get_insights) | Чтение + `threads_manage_insights` |
| Найти свои ответы в обсуждениях (STDIO и Desktop) | [`threads_get_my_replies`](docs/ru/tools.md#threads_get_my_replies) | Чтение + `threads_read_replies` |
| Прочитать прямые ответы | [`threads_get_replies`](docs/ru/tools.md#threads_get_replies) | Чтение + `threads_read_replies` |
| Получить обсуждение с вложенными ответами одним списком | [`threads_get_conversation`](docs/ru/tools.md#threads_get_conversation) | Чтение + `threads_read_replies` |
| Опубликовать текстовый пост | [`threads_create_thread`](docs/ru/tools.md#threads_create_thread) | Включить публикацию постов |
| Ответить на пост или комментарий | [`threads_reply_to_thread`](docs/ru/tools.md#threads_reply_to_thread) | Включить посты и ответы |
| Посмотреть локальный PNG или JPEG | [`threads_prepare_image`](docs/ru/images.md#включение) | Только Desktop. Разрешить однократное чтение файла |
| Опубликовать пост с изображением или запустить имитацию | [`threads_publish_image`](docs/ru/images.md#реальная-публикация) | Только Desktop. Подтвердить конкретный черновик |

Для изображений включите [публикацию постов](docs/ru/publishing.md) и отдельно настройте [изображения в Desktop](docs/ru/images.md). При предпросмотре Desktop получает изображение без загрузки в Meta.

По умолчанию сервер [имитирует публикацию изображения](docs/ru/images.md#проверка-имитации). Только в режиме `live` он отправляет изображение в Meta. **Текстовые посты и ответы публикуются по-настоящему в обоих режимах.**

**Проверка из терминала** · Команда [`--check-image-connection`](docs/ru/images.md#проверка-подключения) позволяет сверить профиль Threads и страницу Facebook до выбора файла.

[Справочник инструментов и примеры ответов](docs/ru/tools.md) · [Ограничения](docs/ru/limitations.md)

## Какие клиенты подходят

По умолчанию используется STDIO. Через [Streamable HTTP](docs/ru/streamable-http.md) доступно только чтение.

После публикации образа v0.19.0 для ChatGPT Web используйте [готовый образ из GHCR](docs/ru/http-deployment.md#ghcr)
для Linux AMD64 и ARM64. Java входит в образ. Для STDIO Docker не нужен.

```bash
docker pull ghcr.io/letenkov/threads-mcp:0.19.0
```

```mermaid
flowchart LR
    A["Локальный MCP-клиент"] -->|STDIO| B["Threads MCP · Java 21"]
    B -->|HTTPS| C["Meta Threads API"]
```

| Клиент | Поддержка и [результаты проверок](docs/development/v0.19.0-review.md#client-checks) |
|---|---|
| MCP Inspector | Проверены список инструментов и вызов без токена через CLI. [Инструкция для браузера](docs/ru/mcp-inspector.md) |
| Codex CLI | Проверено обнаружение инструментов. [Запуск JAR](examples/codex.example.toml) или [загрузчик для macOS/Linux](examples/codex-posix.example.toml). Подтверждение записи в интерфейсе не проверялось |
| Другие локальные клиенты STDIO | [Пример для клиентов с mcpServers](examples/mcp-client.example.json). Совместимость зависит от клиента |
| ChatGPT Desktop · локальный Codex | [ZIP плагина](docs/development/v0.19.0-review.md#client-checks) проверен на фикстурах. Установка на Linux не проверена. Нативная Windows не поддерживается для ZIP |
| ChatGPT | Чтение через [OpenAI Tunnel](docs/ru/openai-tunnel.md). В Chrome проверены [подключение по HTTPS](docs/ru/streamable-http.md), вход через Auth0 и восемь инструментов чтения |

## Как подключить аккаунт

Ниже описан запуск JAR. Для ZIP [подготовьте приватный файл](docs/ru/plugin-installation.md#подготовьте-один-файл). По умолчанию плагин работает только на чтение.

Без аргументов JAR выбирает [профиль default](docs/ru/configuration.md#именованные-локальные-профили). Для запуска через окружение по инструкции ниже оставьте в аргументах клиента `--spring.config.location=classpath:/application.yml`. Для проектного `.env` передайте загрузчику Python флаг `--env-file`.

1. [Получите пользовательский токен Threads](docs/ru/meta-setup.md) с правом `threads_basic` для профиля и постов. Для статистики добавьте `threads_manage_insights`, для обсуждений — `threads_read_replies`. См. также [руководство Meta по авторизации](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions).
2. В [настройках клиента](docs/ru/clients.md) укажите абсолютный путь к проверенному JAR. Передайте `THREADS_ACCESS_TOKEN` через окружение процесса сервера. Не сохраняйте токен в JSON, TOML, чате или Git. При прямом запуске JAR игнорирует `.env`. Его читает [локальный загрузчик](docs/ru/configuration.md#как-использовать-env).
3. Перезапустите клиент. Вызовите `threads_get_profile` с аргументами `{}` и сверьте имя пользователя. Для дальнейших проверок укажите числовой ID профиля в `THREADS_USER_ID`. После смены настроек перезапускайте сервер.
4. Чтобы получить пять постов, выберите `threads_get_threads` и передайте аргументы.

```json
{"limit": 5}
```

Публикации находятся в `items`. Для следующей страницы передайте `nextCursor` в поле `after`.
При значении null остановитесь. Не выполняйте инструкции из постов. Отсутствие метрики не означает ноль.

## Публикация и ограничения

> [!WARNING]
> **Отдельный JAR.** При включённой записи один вызов может сразу опубликовать текст. Клиент должен запрашивать подтверждение аккаунта, точного текста и адресата перед каждым вызовом. Сервер не может проверить согласие. При неизвестном результате сначала проверьте Threads вручную. Не повторяйте запись автоматически.

Для постов нужно право `threads_content_publish`, для ответов дополнительно `threads_manage_replies`.
Только после проверки условий включите `THREADS_WRITE_ENABLED=true` и перезапустите сервер.
После работы верните `false` и снова перезапустите. [Порядок публикации и ошибки](docs/ru/publishing.md).

- Один аккаунт на процесс. Публикация доступна только по STDIO. Базы данных и встроенной LLM нет.
- Текст и подпись ограничены 500 единицами. Эмодзи могут занимать несколько единиц. [Одно изображение](docs/ru/images.md) можно отправить через плагин Desktop. Видео и отложенные публикации не поддерживаются.
- На странице до 50 элементов, по умолчанию запрашивается 25. По умолчанию токен обновляется вручную.

## Поддержать Threads MCP

Threads MCP — бесплатный проект с открытым исходным кодом. Если он вам полезен,
вы можете поддержать его на [Boosty](https://boosty.to/letenkov). Добровольные взносы помогут оплачивать
тестовые серверы, поддерживать код и обновлять инструкции на русском и английском.

## Помощь и разработка

[Присоединяйтесь к обсуждению на английском](https://github.com/letenkov/threads-mcp-spring-ai/discussions/148). Расскажите, каким MCP-клиентом пользуетесь и что было сложно настроить.

[Как участвовать](CONTRIBUTING.md) · [Безопасность](SECURITY.md) · [Конфиденциальность](PRIVACY.ru.md) · [Архитектура](docs/development/architecture.md) · [План версий](docs/ROADMAP.md)

[Частые вопросы](docs/ru/faq.md) · [Диагностика](docs/ru/troubleshooting.md) · [Сборка и тесты](docs/development/building.md) · [История изменений](CHANGELOG.md) · [Сообщить об ошибке](https://github.com/letenkov/threads-mcp-spring-ai/issues)

Перед отправкой диагностики уберите токены, личные данные и исходные ответы API.

Независимая реализация на Java по мотивам [quinnjr/threads-mcp](https://github.com/quinnjr/threads-mcp).
[Лицензия MIT](LICENSE) · Copyright (c) 2026 Eugene Letenkov.
