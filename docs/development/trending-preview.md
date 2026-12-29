# Trending Topics · Test build for #64

## English

This experimental STDIO server exposes one read-only tool, `threads_get_trending_topics`.
Each valid call that passes the local limits requests real topics from Meta and
returns them to the MCP client. Use a client you trust and are authorized to
use for this data. Check its storage and forwarding settings before testing.
The standard server and Remote HTTP catalog are unchanged.

### Build from source

Use JDK 21, Python 3.10+ and Bash on macOS or Linux. The first build needs
access to Maven repositories. Build without credentials. If you already have
the test branch checked out, start at the Maven command in the repository root.

```bash
git clone --single-branch --branch feat/79-trending-preview https://github.com/letenkov/threads-mcp-spring-ai.git threads-64
cd threads-64
./mvnw -B --no-transfer-progress clean package -Dtest=TrendingLiveReadTest,TrendingTopicsClientTest,TrendingTopicsIsolationTest
python3 -B scripts/trending_preview.py
```

The build tests use simulated responses. The resulting preview JAR has no
sample topics or fallback mode.

### How the client connects · Как подключается клиент

Choose **one** local client below. It starts Java 21 as a child process and exchanges
MCP messages over stdin/stdout. You do not need to start Java yourself, open a port
or change your Remote connection. Listing tools checks the connection without
contacting Meta. A valid tool call within the local limits sends a real request and returns data to the client.

Выберите **один** локальный клиент ниже. Он сам запускает Java 21 и обменивается
с JAR сообщениями через стандартные потоки ввода и вывода (STDIO). Порт и URL
не нужны. Подключение Remote остаётся прежним. Просмотр списка инструментов
проверяет связь без обращения к Meta. Вызов с допустимой страной запрашивает
реальные данные. Заранее проверьте, где клиент хранит и куда пересылает ответы.

#### Local setup · Подготовка

From the repository root, open Bash and run the following in the same terminal.
The temporary launcher reads a dedicated Threads token from a private file and
passes it to Java as `THREADS_TRENDS_TEST_TOKEN`. Enter it only at the hidden
prompt. A missing or malformed token stops startup. Keep the terminal open.

В корне репозитория запустите Bash. Выполняйте команды в этом же окне.
Временный скрипт читает отдельный токен Threads из закрытого файла и передаёт
его процессу Java через `THREADS_TRENDS_TEST_TOKEN`. Введите токен только
в скрытом приглашении. Без него сервер не запустится. Оставьте терминал открытым.

```bash
bash
```

```bash
set +x
jar="$PWD/target/trending-preview/threads-trending-preview.jar"
test -r "$jar" || { echo "Build the preview JAR first"; exit 1; }
preview=$(mktemp -d "$HOME/threads-preview.XXXXXXXX") || exit 1
(
  umask 077
  IFS= read -rs -p "Threads token: " token </dev/tty || exit 1
  test -n "$token" || exit 1
  printf '\n'
  printf '%s\n' "$token" > "$preview/token"
) || { rmdir "$preview"; exit 1; }
cat > "$preview/start.sh" <<'SH'
set +x
IFS= read -r THREADS_TRENDS_TEST_TOKEN < "${0%/*}/token" || exit 1
export THREADS_TRENDS_TEST_TOKEN
exec java -jar "$1"
SH
printf '%s\n' "$preview/start.sh" "$jar"
```

#### A. [MCP Inspector](https://github.com/modelcontextprotocol/inspector) CLI

Requires Node.js and npx. The first run may download Inspector. No AI model is
involved. Expect exactly one tool, `threads_get_trending_topics`.

Нужны Node.js и npx. При первом запуске npx может скачать Inspector.
Модель не участвует. В списке должен быть только `threads_get_trending_topics`.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli bash "$preview/start.sh" "$jar" --method tools/list
```

Only if authorized, request real US trends once. Each Inspector CLI command
starts a fresh process. Stop on error.

Если у вас есть разрешение, запросите реальные тренды США один раз.
Каждая команда Inspector CLI запускает новый процесс. При ошибке остановитесь.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli bash "$preview/start.sh" "$jar" \
  --method tools/call --tool-name threads_get_trending_topics --tool-arg countryCode=US
```

Inspector 2.20.0 may show a schema error about missing `countryCode` and
`trends` instead of the server error code. We observed this with an unsupported
country. If this happens, stop and report “Inspector schema error” and the
country you entered. The message alone does not establish an authorization failure.

Inspector 2.20.0 может сообщить об отсутствии `countryCode` и `trends`
вместо кода ошибки сервера. Мы увидели это при вводе неподдерживаемой страны.
В таком случае остановитесь и укажите в отзыве «Inspector schema error»
и введённую страну. По этому сообщению нельзя судить о состоянии токена.

#### B. [Codex CLI](https://developers.openai.com/codex/mcp/)

Add this block to `~/.codex/config.toml` temporarily. Replace both example paths
with the two lines printed during setup, in order. Start a new local `codex`
session and enter `/mcp`. Check that the preview lists only the tool below.
Use Inspector instead if you cannot share real results with an AI service.

Временно добавьте блок в `~/.codex/config.toml`. Замените оба пути двумя строками
из конца шага подготовки в том же порядке. Запустите новую локальную сессию
`codex`, введите `/mcp` и проверьте список инструментов этого сервера.
Если передавать реальные данные ИИ-сервису нельзя, выберите Inspector.

```toml
[mcp_servers.threads_trending_preview]
command = "bash"
args = ["/absolute/path/start.sh", "/absolute/path/threads-trending-preview.jar"]
```

Optional live prompt · Запрос к Meta при наличии разрешения

> Use only threads_trending_preview. Call threads_get_trending_topics once
> with {"countryCode":"US"}. Report only success or the error code. Do not retry.

#### Cleanup · Завершение

Close the client, remove the temporary Codex block if added, then delete the
temporary files in the original Bash session. Do this even if the check failed.

Закройте клиент, удалите добавленный блок Codex и выполните очистку в исходном
окне Bash даже после ошибки.

```bash
rm -f -- "${preview:?}/token" "$preview/start.sh"
rmdir -- "$preview"
exit
```

### Results · Результаты

`countryCode` is required. Choose one of `BR`, `JP`, `TW`, `US` or `VN`.
Never paste credentials into commands, chat, tool arguments or issues.

A successful result contains `countryCode` and a `trends` array. Each topic has
a string `trendId`, a `title` and a `description` that may be absent for Japan.
An empty list is valid. The local limit is five requests per minute per process.
The server sends the token in the Bearer header. If access fails, stop and
report the error code. Live compatibility remains unverified.

In [#64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64), share
only the client version, country and outcome. For build failures include
the failing step and a redacted error summary. Omit credentials, topic data,
raw responses and full logs. Remove the test server and its token when done.

## Русский

Тестовый STDIO-сервер предоставляет один инструмент чтения
`threads_get_trending_topics`. Он запрашивает реальные темы у Meta и возвращает
их MCP-клиенту. До проверки убедитесь, что клиенту можно передавать эти данные,
и проверьте настройки хранения и пересылки. Штатный сервер и Remote HTTP
остаются без изменений.

1. На macOS или Linux установите JDK 21, Python 3.10+ и Bash. Выполните команды
   из раздела **Build from source**. Для сборки токен не нужен. Только тесты
   используют синтетические ответы.
2. Выполните шаги раздела **Подготовка** выше и выберите MCP Inspector
   или Codex CLI. После проверки выполните шаг **Завершение**.
   Не вставляйте токен в команду, запрос, чат или issue.
3. Для вызова обязателен один код страны из списка `BR`, `JP`, `TW`, `US`, `VN`.

В ответе ожидаются `countryCode` и массив `trends`. У каждой темы есть строковый
`trendId`, заголовок `title` и описание `description`. Для Японии описание может
отсутствовать. Пустой список допустим. Лимит процесса — пять запросов в минуту.
Совместимость заголовка Bearer с реальным API пока не подтверждена.

При отказе остановитесь. В #64 укажите версию клиента, страну и результат
или код ошибки. При сбое сборки укажите шаг и краткое описание. Не публикуйте
секреты, темы, ответы API и полные логи. После проверки удалите тестовую
конфигурацию и токен.
