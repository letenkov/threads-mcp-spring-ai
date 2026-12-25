# P1 · Проверка подтверждения в ChatGPT Desktop

Отдельный локальный плагин `threads-confirm-test` v0.1.0 для [эксперимента P1](../../../docs/development/v0.5.0-plan.md).
Требуется Java 21. Единственный инструмент — `threads_demo_confirm`.
Он показывает готовый пример через форму MCP. В нём нет клиента Threads,
отправки публикаций и работы с хранилищем. Не вводите ID или токен.

## Проверка в Desktop на Mac

Используйте тестовый профиль. В каталоге проекта уже собрана пара файлов
в `examples/experiments/elicitation/target/`. Для повторной сборки см. следующий раздел.
Команды ниже добавят отдельный локальный каталог в выбранный профиль Codex.
Если каталог уже существует, остановитесь и проверьте его назначение.

```bash
bash <<'SETUP'
set -eu
cd examples/experiments/elicitation/target
shasum -a 256 -c threads-confirm-test-0.1.0.zip.sha256
root="$HOME/.local/share/threads-p1-local"
mkdir -p "$HOME/.local/share"
mkdir "$root"
mkdir -p "$root/.agents/plugins" "$root/plugins/threads-confirm-test"
unzip -q threads-confirm-test-0.1.0.zip -d "$root/plugins/threads-confirm-test"
cat > "$root/.agents/plugins/marketplace.json" <<'JSON'
{"name":"threads-p1-local","plugins":[{"name":"threads-confirm-test","source":{"source":"local","path":"./plugins/threads-confirm-test"},"policy":{"installation":"AVAILABLE","authentication":"ON_USE"},"category":"Developer Tools"}]}
JSON
codex plugin marketplace add "$root"
codex plugin add threads-confirm-test@threads-p1-local
codex mcp list
SETUP
```

Откройте новый локальный чат **This computer**. Если доступно несколько
одноимённых подключений, остановитесь. Отправьте один запрос.

```text
Используй только плагин threads-confirm-test.
Вызови threads_demo_confirm один раз с {"scenario":"comment"}.
Если плагин недоступен или выбор неоднозначен, остановись.
Не используй терминал и другие инструменты. Не повторяй вызов.
Сообщи только результат инструмента.
```

Сначала отклоните форму. Затем повторите запрос вручную и подтвердите
имитацию. Если клиент отдельно спрашивает разрешение вызвать инструмент,
отличайте его от формы с заголовком «ТЕСТ» и номером проверки.
Если форма не появляется, не считайте ответ в чате подтверждением.

| Сценарий | Что должно быть видно |
|---|---|
| `comment` | Аккаунт @threads_demo, комментарий @demo_reader с ID 73 под постом 42, полный текст в две строки |
| `reply` | Ответ на пост @demo_author с ID 42 |
| `post` | Новый пост и текст «Привет, Threads! Это проверка формы.» |
| `long` | Эмодзи, переносы, разметка, тестовая ссылка и последняя строка КОНЕЦ-73 |

Каждый раз проверяйте новый номер. Отказ даёт `DECLINED`, отмена — `CANCELLED`.
Только `accept` с единственным полем `confirm=true` даёт `SIMULATED_ONLY`.
`NOT_CONFIRMED`, `FORM_UNAVAILABLE` и `BUSY` исключают имитацию.
Клиент может прервать вызов до получения результата. Зафиксируйте фактическое
поведение и версию Desktop, включая случай автоматического ответа.

После теста при необходимости удалите только тестовую регистрацию.

```bash
codex plugin remove threads-confirm-test@threads-p1-local
codex plugin marketplace remove threads-p1-local
```

## Повторяемая проверка без Desktop

Из корня проекта с JDK 21, Maven Wrapper и Python 3 выполните следующие команды.
Последняя команда требует Codex CLI и сама создаёт временные HOME и CODEX_HOME.
Она использует программный ответ формы только для фиктивного плагина.

```bash
./mvnw -B --no-transfer-progress -f examples/experiments/elicitation/pom.xml clean verify
python3 examples/experiments/elicitation/package_probe.py
python3 examples/experiments/elicitation/test_probe.py
python3 examples/experiments/elicitation/check_codex.py
```

Сборка эксперимента отделена от основного Maven-проекта и выпуска v0.4.0.

Две проверки могут занимать примерно по 90 секунд. В `test_probe.py`
закрывается канал STDIO при открытой форме. В `check_codex.py` клиент
остаётся подключённым и не отвечает. Дождитесь завершения обоих сценариев.

Стенд Codex проверяет шесть временных профилей. Он сравнивает имя сервера
и `pluginId` перед отправкой тестовых решений. При двух источниках или
подмене плагина одноимённой регистрацией вызов пропускает сам стенд.
В профиле без плагина выполняется только отрицательная проверка вызова
по отсутствующему имени. См. [результаты и ограничения P1](../../../docs/development/v0.5.0-plan.md#решение-по-p1).
