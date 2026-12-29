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

### Connect your MCP client

1. Set `THREADS_TRENDS_TEST_TOKEN` in the environment of the Java process
   using your client's secret settings. Use a dedicated Threads token.
   A missing or malformed value stops startup. Never put the token in a
   command, tool argument, chat or issue.
2. Add a separate STDIO server. Replace the path below with the absolute path
   to your JAR. The client must pass the variable from step 1 to the server.

```json
{
  "mcpServers": {
    "threads-trending-preview": {
      "command": "java",
      "args": ["-jar", "/absolute/path/threads-64/target/trending-preview/threads-trending-preview.jar"]
    }
  }
}
```

3. Restart the client. Select this server and call `threads_get_trending_topics`
   once with `{"countryCode":"US"}`. The country is required. Choose one of
   `BR`, `JP`, `TW`, `US` or `VN`. The server accepts no command-line options.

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
2. Через настройки секретов MCP-клиента передайте процессу Java отдельный
   токен Threads в переменной окружения `THREADS_TRENDS_TEST_TOKEN`. Без неё
   сервер не запустится. Не вставляйте токен в команду, запрос, чат или issue.
3. Добавьте отдельный STDIO-сервер по примеру JSON выше. Укажите абсолютный
   путь к `target/trending-preview/threads-trending-preview.jar`. После пути
   к файлу аргументов нет.
4. Перезапустите клиент и вызовите `threads_get_trending_topics` один раз
   с `{"countryCode":"US"}`. Обязателен один код страны из списка
   `BR`, `JP`, `TW`, `US`, `VN`.

В ответе ожидаются `countryCode` и массив `trends`. У каждой темы есть строковый
`trendId`, заголовок `title` и описание `description`. Для Японии описание может
отсутствовать. Пустой список допустим. Лимит процесса — пять запросов в минуту.
Совместимость заголовка Bearer с реальным API пока не подтверждена.

При отказе остановитесь. В #64 укажите версию клиента, страну и результат
или код ошибки. При сбое сборки укажите шаг и краткое описание. Не публикуйте
секреты, темы, ответы API и полные логи. После проверки удалите тестовую
конфигурацию и токен.
