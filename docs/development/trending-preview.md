# Trending Topics · Offline preview 1

## English

This standalone test build for [#64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64)
serves **fictional examples** over STDIO. Use Java 21 and a local MCP client.
Keep your regular server configuration unchanged. Do not supply tokens or account details.
The preview has one read-only tool. It cannot retrieve live trends, search or publish posts.

1. Sign in to GitHub and download the preview artifact linked in #64. Extract the ZIP.
2. In the extracted directory, verify the JAR against the digest in the issue.
   On macOS use `shasum -a 256 -c threads-trending-preview.jar.sha256`. On Linux use
   `sha256sum -c threads-trending-preview.jar.sha256`. If the digest differs, stop.
3. Add a separate STDIO server in your MCP client. Replace the example path with
   the absolute path to the extracted JAR. Restart the client if needed.

```json
{
  "mcpServers": {
    "threads-trending-preview": {
      "command": "java",
      "args": ["-jar", "/absolute/path/threads-trending-preview.jar"]
    }
  }
}
```

The client starts the process. Manually running the JAR waits for MCP input.
SLF4J may report that no logging provider is installed on stderr.
Select only this preview and ask it to call `threads_get_trending_topics` once
with `{"countryCode":"US"}` and show the structured result without a web search.

| Input | Expected result |
|---|---|
| US | Two fictional topics. IDs are strings, including `0007` and `9007199254740993`. |
| JP | One topic without a description. |
| BR, TW | One topic per call with a description and Unicode text. |
| VN | A successful empty list. |
| CA, lowercase, missing country or extra field | Rejected by the client schema or returned as `INVALID_ARGUMENT`. |

Each success includes `"synthetic":true`, `countryCode` and `trends`. Please report the client
and version, country and any difference from the table in #64. Do not share credentials,
private paths or full logs. Remove the preview entry and extracted files when finished.

## Русский

Это отдельная тестовая сборка для локального MCP-клиента с Java 21.
Она возвращает только вымышленные темы. Подключение к Meta, поиск и публикация
отсутствуют. Токены и данные аккаунта не нужны.

1. Войдите в GitHub, скачайте архив по ссылке из #64 и распакуйте его.
2. В папке сборки проверьте SHA-256 командой для macOS или Linux из пункта 2 выше.
   Сверьте результат с хешем в #64. При несовпадении не запускайте JAR.
3. Добавьте отдельный сервер STDIO по примеру JSON выше. Укажите полный путь к JAR.
   Оставьте основной сервер без изменений. Процесс запускает MCP-клиент.
4. Выберите только тестовый сервер и попросите вызвать `threads_get_trending_topics`
   с `{"countryCode":"JP"}` один раз без поиска в интернете.

Для JP ожидается одна тема без описания, для US две темы со строковыми ID,
для BR и TW по одной теме с описанием. Для VN ожидается пустой список.
Код страны обязателен. Клиент может отклонить неверный ввод до вызова инструмента.
В каждом успешном ответе есть `"synthetic":true`.

В #64 укажите клиент, версию, страну и расхождение с ожидаемым результатом.
Не прикладывайте токены, личные пути и полные журналы. После проверки удалите
тестовую запись клиента и распакованные файлы.
