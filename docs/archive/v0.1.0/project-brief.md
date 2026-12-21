# Threads MCP Spring AI — проект на согласование

> Архив v0.1.0 · [Контекст и актуальная документация](../README.md)

**Версия документации:** 0.1.0-draft\
**Дата:** 20.12.2026\
**Статус:** проектный документ; фактическое состояние каркаса и проверок см. в корневом README\
**Репозиторий:** `letenkov/threads-mcp-spring-ai`

## Цель
Небольшой локальный MCP-сервер для работы с Meta Threads API на Java. Один аккаунт, один процесс, один JAR. На первом этапе — восемь базовых инструментов оригинального проекта (шесть чтения и два записи); запись только текстовая, выключена по умолчанию. Не создавать AI-платформу, собственный LLM, UI и хранение исторических данных.

## Последовательность чтения
1. [Архитектура и ограничения](architecture-proposal.md)
2. [Требования и критерии приёмки](../../development/requirements.md)
3. [Контракты инструментов MCP](https://github.com/letenkov/threads-mcp-spring-ai/blob/v0.1.0/docs/MCP_TOOLS.md)
4. [Интеграция и защита](https://github.com/letenkov/threads-mcp-spring-ai/blob/v0.1.0/docs/THREADS_API_AND_SECURITY.md)
5. [План разработки](implementation-plan.md)
6. [Стратегия тестирования](test-strategy.md)
7. [Архитектурное решение ADR-001](../../development/adr/001-minimal-stdio-server.md)
8. [Задание Codex после согласования](codex-task.md)

Исходное исследование: https://github.com/quinnjr/threads-mcp/blob/main/README.md и https://github.com/quinnjr/threads-mcp/blob/main/src/client/threads-client.ts.

## Решения для v0.1.0
- Репозиторий `letenkov/threads-mcp-spring-ai`, [лицензия MIT](../../../LICENSE).
- Локальный STDIO как единственный транспорт v0.1.0.
- Java 21, Spring Boot 4.2.1, Spring AI 2.1.1 ([результаты сборки](build-status.md)).
- 6 read-only инструментов и 2 инструмента текстовой записи, включаемые оператором.
- OAuth-токен вручную, без автоматического обновления в v0.1.0.
- Изображения/видео, автоматический OAuth, HTTP и webhooks — исключительно после базового релиза.
