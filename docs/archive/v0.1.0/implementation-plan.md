# План реализации v0.1.0

> Архив v0.1.0 · [Контекст и актуальная документация](../README.md)

M0–M2 реализованы локально. Ограничения сборки и ручной приёмки указаны в [журнале](build-status.md). В M3 выполнены T11–T14. Согласованные пост и ответ проверены через API. Владелец подтвердил отображение поста и ответа в Threads. [Ревью M4.1](../reviews/m4-1-review.md) завершено. [Исправления и проверка M4.2](../reviews/m4-2-verification.md) вошли в main через [PR №2](https://github.com/letenkov/threads-mcp-spring-ai/pull/2). M4.3 вошёл в main через [PR №3](https://github.com/letenkov/threads-mcp-spring-ai/pull/3). M4.4 вошёл в main через [PR №4](https://github.com/letenkov/threads-mcp-spring-ai/pull/4), CI прошёл. M4.5 вошёл в main через [PR №5](https://github.com/letenkov/threads-mcp-spring-ai/pull/5). Для M4.6 подготовлены [описание версии](../../releases/v0.1.0.md), JAR и контрольная сумма SHA-256. Транспорт v0.1.0 — только STDIO.

| Этап | Задачи | Результат и условие перехода |
|---|---|---|
| M0 — Bootstrap | T01 согласовать scope, license и repo; T02 сверить Spring BOM/Boot и актуальные Meta endpoints, scopes, fields; T03 начать Maven проект, подключить STDIO и logging stderr | mvn clean verify проходит; Inspector видит тестовый профильный tool без внешнего запроса |
| M1 — Read foundation | T04 добавить ThreadsProperties; T05 RestClient с фиксированным upstream, авторизацией, deadline/timeouts; T06 безопасное отображение ошибок; T07 get_profile/get_threads/get_thread и курсоры | 3 инструмента проходят mocked API тесты; smoke test MCP, затем ручное чтение с реальным токеном |
| M2 — Read-only complete | T08 analytics для account/post; T09 get_replies/get_conversation; T10 проверить pagination, параметры, missing metrics и rate limit | Все 6 read-only tools обнаруживаются и работают через MCP; тесты ошибок и фикстур зелёные |
| M3 — Text publishing | T11 условно зарегистрировать WriteTools; T12 create container, publish, reply; T13 тестировать неизвестный исход, запрет записи, invalid args; T14 подтвердить реальную запись отдельным ручным тестом только по разрешению | По умолчанию write tools отсутствуют, при явном включении доступны 2; 8 в расширенном режиме; нет auto-retry |
| M4 — Release | T15 README, env example, примеры клиентского конфига; T16 GitHub Actions, smoke test, исключение секретов; T17 review всех требований, CHANGELOG, tag после подтверждения | Release candidate accepted; артефакт JAR собирается, документированы ограничения и результаты тестирования |

## Рабочие задачи для GitHub Issues
- [x] T01 Scope, repository name and [MIT license](../../../LICENSE)
- [x] T02 Resolve dependencies and Threads API contract
- [x] T03 Bootstrap local MCP server
- [x] T04 Configuration and secrets
- [x] T05 Threads API client
- [x] T06 API error mapping
- [x] T07 Profile and posts
- [x] T08 Insights
- [x] T09 Replies and conversations
- [x] T10 Read-only acceptance
- [x] T11 Write mode policy
- [x] T12 Text publish and reply
- [x] T13 Publishing failure cases
- [x] T14 Controlled live verification
- [x] T15 README and examples
- [x] T16 CI and protocol smoke test
- [x] T17 Release readiness review

## v0.2.0 — Streamable HTTP для ChatGPT

Цель следующей версии — подключение ChatGPT через Streamable HTTP с сохранением
локального STDIO для Codex. В v0.1.0 сетевой MCP endpoint отсутствует.

1. Описать границы доступа к одному аккаунту, аутентификацию клиента,
   требования к HTTPS, проверке Origin и изоляции сессий.
2. Добавить отдельный режим Streamable HTTP. При обычном запуске STDIO
   сервер не должен открывать порт. Сохранить существующие контракты инструментов.
3. Проверить отказ без авторизации до обращения к Meta, отсутствие секретов
   в ответах и логах, шесть инструментов по умолчанию и запрет записи в сервисе.
4. Проверить подключение ChatGPT и чтение. Включать запись только после проверки
   подтверждения точного текста и адресата. Реальная запись требует отдельного согласия.

## Другие приоритеты
- Отдельного согласования требуют изображения, видео и автоматизация OAuth.
- v0.3.0: дополнительные Threads endpoints (поиск, упоминания, лимиты), только после проверки необходимых permissions.
- Отдельный проект AI Content Intelligence: накопление снимков метрик, база, планирование, агенты, UI. Не включать в этот репозиторий без нового решения.

## Риски и зависимости
| Риск | Что делаем |
|---|---|
| Meta App не разрешает нужные scopes | Тестируем mock, делаем явную проверку доступов; не заявляем live-ready до ручного теста |
| Несовместимость версий Spring | Проверяем BOM и сборку до написания сервисов |
| STDIO несовместим с рабочим клиентом | Smoke test в MCP Inspector и выбранном клиенте; не внедряем HTTP только ради гипотетической совместимости |
| Meta обновляет API | Версионируем API и храним fixtures; избегаeм raw URL и произвольных полей |
| Двойной пост при тайм-ауте | Не повторяем write, возвращаем неопределённое состояние и проверяем вручную |
| Утечка секретов | Токен только в окружении; redaction, .gitignore, тесты; log stderr без token |
