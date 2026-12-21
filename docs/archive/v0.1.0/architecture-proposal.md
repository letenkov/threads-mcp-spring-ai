# Архитектура v0.1.0

> Архив v0.1.0 · [Контекст и актуальная документация](../README.md)

## 1. Контекст и назначение
Threads MCP не является агентом. Клиент с LLM выбирает инструмент, MCP-сервер выполняет строго типизированную операцию Graph API и возвращает результат. Никаких моделей, промптов для генерации контента и собственной оркестрации в сервере.

```mermaid
flowchart TD
    A[MCP client: Codex / Claude / Inspector] <-->|MCP over STDIO| B[Spring AI MCP server]
    B --> C[ProfileTools]
    B --> D[PostTools]
    B --> E[InsightsTools]
    B --> F[ReplyTools]
    C --> G[ThreadsApiClient]
    D --> G
    E --> G
    F --> G
    G -->|HTTPS| H[Meta Threads Graph API]
    I[ThreadsProperties: env] --> G
    J[Write policy: disabled by default] --> D
    J --> F
```

## 2. Архитектурный стиль
Один Maven-модуль, пакетное разделение по ответственности. Использовать Spring DI и Java records для DTO. MCP-слой не содержит HTTP-кода, API-клиент не зависит от MCP. Не создавать общий слой repository, универсальный gateway framework, десятки интерфейсов ради будущих расширений. Выделить интерфейс/сервис только там, где появляются реальная прикладная логика или необходимость тестирования.

| Компонент | Ответственность |
|---|---|
| ThreadsMcpApplication | Точка входа, запуск Spring и чтение конфигурации |
| ThreadsProperties | Токен, API-версия, account ID, тайм-ауты, write mode; не выводить секрет в toString |
| ProfileTools | get_profile |
| PostTools | get_threads, get_thread |
| InsightsTools | get_insights с явным target и валидируемыми метриками |
| ReplyTools | get_replies, get_conversation |
| WriteTools | create_thread, reply_to_thread при включении записи |
| PublishingService | Проверка возможности записи, валидация текста, создание контейнера и публикация; без автоматических повторов |
| ThreadsApiClient | RestClient, фиксированный upstream, токен, DTO, пагинация, ошибки |
| ApiErrorMapper | Безопасная классификация сетевых ошибок, HTTP и Graph API ошибок, без сырого ответа |

## 3. Предлагаемая структура
```text
threads-mcp-spring-ai/
├── pom.xml
├── README.md
├── LICENSE
├── AGENTS.md
├── .gitignore
├── .env.example
├── docs/
├── .github/workflows/ci.yml
└── src/
    ├── main/
    │   ├── java/ru/letenkov/threadsmcp/
    │   │   ├── ThreadsMcpApplication.java
    │   │   ├── config/
    │   │   │   └── ThreadsProperties.java
    │   │   ├── mcp/
    │   │   │   ├── ProfileTools.java
    │   │   │   ├── PostTools.java
    │   │   │   ├── InsightsTools.java
    │   │   │   ├── ReplyTools.java
    │   │   │   └── WriteTools.java
    │   │   ├── client/
    │   │   │   ├── ThreadsApiClient.java
    │   │   │   ├── ApiErrorMapper.java
    │   │   │   └── dto/
    │   │   └── service/
    │   │       └── PublishingService.java
    │   └── resources/
    │       ├── application.yml
    │       └── logback-spring.xml
    └── test/
        ├── java/ru/letenkov/threadsmcp/
        └── resources/fixtures/
```
В M0 дополнительно есть временный BootstrapTools, включаемый только по флагу threads.bootstrap.smoke-enabled. Он не входит в итоговый набор инструментов.

WriteTools — отдельный условно регистрируемый Spring bean, содержащий два write-инструмента; в итоговом перечне PostTools и ReplyTools остаются read-only. Не дублировать методы между классами.

## 4. Stack и транспорт
- Java 21 LTS, Maven, Spring Boot 4.2.1, Spring AI 2.1.1; подтвердить артефакты, совместимость и imports smoke-сборкой на старте.
- Spring AI BOM и `spring-ai-starter-mcp-server`; `spring-web` для RestClient, валидация, минимальная JSON-зависимость совместимой версии, test starter.
- Синхронный STDIO по совместимому с выбранными клиентами MCP-протоколу; не выбирать MODERN без проверки совместимости.
- Отключить Spring banner; штатные логи только stderr. stdout — только сообщения MCP.
- Не поднимать web server. Не зависеть от порта и не требовать API-ключа LLM.

## 5. Потоки
### Чтение
MCP Tool → валидация аргументов → ThreadsApiClient → Graph API → DTO → структурированный MCP-результат. Для страниц возвращать nextCursor, но не полный URL Meta.

### Запись (только при явном включении оператором)
Write Tool → проверка разрешённого режима и аргументов → создание текстового контейнера → публикация по ID контейнера → вернуть реальный postId. При неизвестном результате записи не выполнять повтор; вернуть безопасную ошибку, при наличии ID контейнера — для ручной проверки. Клиент должен получить подтверждение пользователя перед вызовом. Сервер не предоставляет независимого механизма подтверждения в этом релизе; для недоверенного клиента режим записи запрещено включать.

## 6. Решения, которых избегаем
База данных, токен-хранилище, UI, JWT, удалённая авторизация, кеш, полноценный rate limiter, несколько профилей, scheduled jobs, внешние LLM и чат, webhooks. Обрабатывать ответы 429/квот и сетевые ошибки обязательно, но не строить инфраструктуру лимитов заранее.
