# Release tracking · Учёт релизов

[Board](https://github.com/users/letenkov/projects/13/views/1) · [Releases](https://github.com/users/letenkov/projects/13/views/2) · [Roadmap](https://github.com/users/letenkov/projects/13/views/3) · [Milestones](https://github.com/letenkov/threads-mcp-spring-ai/milestones)

## Planning and delivery

1. Create one milestone per planned version. Describe its goal and acceptance
   criteria in the [roadmap](../ROADMAP.md). Leave unassigned work in the backlog.
2. Track each outcome in an issue. Split independently verifiable steps into
   sub-issues. Assign each issue and its implementation PR to the intended
   milestone. Link the PR to the issue and record the checks performed.
3. Use **Todo** for planned work, **In Progress** while work is underway and
   **Done** when the acceptance criteria are met. Record limitations. If work
   moves, explain why and assign the new milestone or return it to the backlog.
4. Follow the [release procedure](testing.md#release-documentation-gate).
   After publication, verify the tag, notes, JAR, Desktop ZIP and both checksum
   files. For releases with an HTTP image, verify its digest and platforms.
   Record the publication date in UTC on the release issue under **Released on**.
   Close the milestone after verification and resolution of its remaining scope.

## Планирование и выпуск

1. Для каждой запланированной версии создаём один milestone. Цель и критерии
   готовности фиксируем в [дорожной карте](../ROADMAP.md). Задачи без версии
   остаются в бэклоге.
2. Для каждого результата заводим issue. Шаги, которые можно проверить отдельно,
   оформляем как подзадачи. Указываем версию в задачах и PR, связываем PR
   с задачей и записываем результаты проверок.
3. **Todo** означает, что задача запланирована. **In Progress** означает, что
   работа началась. **Done** ставим после выполнения критериев готовности.
   Фиксируем ограничения. При переносе объясняем причину и назначаем новую
   версию или возвращаем задачу в бэклог.
4. Следуем [процедуре выпуска](testing.md#release-documentation-gate).
   После публикации проверяем тег, описание, JAR, ZIP для Desktop и оба файла
   контрольных сумм. Для HTTP-образа сверяем digest и платформы. В поле
   **Released on** задачи релиза указываем дату публикации в UTC. Закрываем
   milestone после проверок и разбора оставшихся задач.

## Historical records · История

For v0.1.0–v0.12.0, issue creation and closure dates reflect the backfill.
Use **Released on** and the [published releases](https://github.com/letenkov/threads-mcp-spring-ai/releases)
for actual release dates. PRs follow the first tag containing the merge commit.
Post-release documentation corrections and verification reports can belong to
the release they describe. Direct commits are linked as evidence where applicable.

Для v0.1.0–v0.12.0 даты создания и закрытия задач отражают восстановление
истории. Фактические даты указаны в **Released on** и на странице релизов.
PR относим к первому тегу, содержащему коммит слияния. Уточнения документации
и отчёты после выпуска можно отнести к описанной в них версии. Для изменений
без PR приводим ссылки на коммиты.
