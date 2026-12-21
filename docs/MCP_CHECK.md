# Как проверить Threads MCP

> Актуальное руководство — [Проверка через Inspector](ru/mcp-inspector.md) · [English](en/mcp-inspector.md) · [Все инструкции](README.md)

Начните с шагов 1 и 2. Они проверяют сборку, запуск и протокол без аккаунта Meta.
Шаг 3 позволяет вручную вызвать инструмент. Доступ к реальным данным нужен только на шаге 5.

## 1. Подготовить терминал и собрать JAR

Установите JDK 21, например [Temurin](https://adoptium.net/temurin/releases/?version=21),
и Python 3. Откройте терминал в корне проекта. На macOS выполните

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
javac -version
python3 --version
./mvnw -version
```

Ожидаются JDK 21 и Maven 3.9.9. Если macOS не находит JDK, см. раздел «Диагностика».
На Linux укажите путь к установленному JDK 21 в JAVA_HOME.
[Wrapper](https://maven.apache.org/wrapper/) сам загрузит Maven при первом запуске.
Нужны доступ к Maven Central, утилита unzip и sha256sum или shasum.

```bash
./mvnw -B --no-transfer-progress clean verify
```

В Windows PowerShell используйте `.\mvnw.cmd -B --no-transfer-progress clean verify`.
Сборка должна завершиться сообщением `BUILD SUCCESS`. JAR появится в
`target/threads-mcp-spring-ai.jar`. В [M4.2](M4_2_VERIFICATION.md) выполняются 50 Java-тестов, включая
вызовы всех восьми инструментов в дочернем процессе с тестовыми ответами.
[Примеры результатов](BUILD_STATUS.md) можно сверить с файлами в `target/surefire-reports/`.

## 2. Проверить готовый JAR без токена

```bash
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

В Windows замените `python3` на `py -3`. Скрипт сам запускает и останавливает Java.
В каждой строке `Initialize` ожидается `server: 0.1.0`. Версия сервера должна совпадать с Implementation-Version в манифесте JAR. Версия протокола MCP указывается отдельно. Должно появиться три сообщения `PASS`. В первом запуске `tools/list` содержит ровно

```text
threads_get_conversation
threads_get_insights
threads_get_profile
threads_get_replies
threads_get_thread
threads_get_threads
```

Во втором запуске добавляется диагностический `threads_bootstrap_ping`, который возвращает
`pong`. В третьем запуске включён тестовый режим записи. В списке восемь
инструментов, включая `threads_create_thread` и `threads_reply_to_thread`.
Скрипт проверяет профиль без токена и отказ SDK при передаче лишнего
`threadId` в создание поста. Запросов к Meta нет. Каждый `PASS` появляется
после закрытия stdin, завершения процесса за 5 секунд с кодом 0 и проверки
отсутствия лишних данных в stdout до EOF.
Скрипт исключает токен из окружения сервера, даже если он задан в терминале.
Сообщения Java в stderr допустимы. В stdout сервера разрешён только протокол MCP.

## 3. Проверить через MCP Inspector

Нужны Node.js и npx. Локально проверена CLI-версия Inspector 2.20.0 с Node.js 26.15.1.
[Требования и режимы Inspector](https://modelcontextprotocol.io/docs/tools/inspector).
Команды ниже рассчитаны на macOS или Linux. Выполняйте их в том же терминале.

```bash
node -v
unset THREADS_ACCESS_TOKEN THREADS_USER_ID THREADS_WRITE_ENABLED
JAR="$PWD/target/threads-mcp-spring-ai.jar"
npx -y @modelcontextprotocol/inspector@2.20.0 --cli "$JAVA_HOME/bin/java" -jar "$JAR" --spring.config.location=classpath:/application.yml --method tools/list
```

Сверьте имена с шагом 2. У каждого инструмента должно быть `readOnlyHint: true`.
Проверьте обработку отсутствующего токена

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli "$JAVA_HOME/bin/java" -jar "$JAR" --spring.config.location=classpath:/application.yml --method tools/call --tool-name threads_get_profile
```

Ожидаются `isError: true`, `structuredContent.code = NOT_AUTHORIZED` и код выхода
Inspector 5. Сервер ответил на запрос, проверил отсутствие токена и не обращался к Meta.

Для интерактивной проверки запустите в том же терминале

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 "$JAVA_HOME/bin/java" -jar "$JAR" --spring.config.location=classpath:/application.yml
```

Откройте локальную ссылку Inspector, если браузер не открылся автоматически.
Не передавайте ссылку другим людям. Подключитесь по STDIO, откройте Tools,
выберите `threads_get_profile` и выполните вызов с пустыми аргументами `{}`.
Для проверки валидации вызовите `threads_get_threads` с `{"limit":51}`.
Ожидается `INVALID_ARGUMENT`. Остановите Inspector сочетанием Ctrl+C.

## 4. Подключить к Codex по желанию

Выберите один вариант. Скопируйте секцию `[mcp_servers.threads]` из шаблона
в [конфигурацию Codex](https://developers.openai.com/codex/mcp/) в
`~/.codex/config.toml`. Если секция уже есть, обновите её, сохранив остальные
настройки. Замените `/absolute/path/to/threads-mcp-spring-ai` на результат
`pwd` из корня проекта. Не разделяйте путь с пробелами на несколько аргументов.

- [Прямой запуск JAR](../examples/codex.example.toml) подходит для проверки
  без токена. Оставьте строку `env_vars` закомментированной.
- [Запуск через Python на macOS/Linux](../examples/codex-posix.example.toml)
  используйте только после подготовки приватного файла в шаге 5.
- Для клиентов с ключом `mcpServers` есть [пример JSON](../examples/mcp-client.example.json).
  Не вставляйте JSON в TOML.

Проверьте, что клиент видит JDK 21 в PATH. Для прямого запуска можно указать
в `command` абсолютный путь к `bin/java`. Для проверки настроек выполните
`codex mcp get threads`. Не публикуйте вывод с локальными настройками.
После перезапуска клиента проверьте `codex mcp list`. В новой сессии запросите
«Покажи список инструментов MCP-сервера threads без вызова инструментов».
Сверьте результат с шагом 2. Для проверки только протокола на этом можно остановиться.

## 5. Прочитать реальный аккаунт после согласования

### Вариант с локальным .env на macOS и Linux

Используйте доверенную рабочую копию. Если `.env` уже существует, сохраните
его содержимое. Для нового файла в корне проекта выполните

```bash
(umask 077 && cp -n .env.example .env)
```

Убедитесь, что это обычный файл текущего пользователя, затем выполните
`chmod 600 .env`. В локальном редакторе укажите пользовательский токен
без префикса Bearer. Для сверки аккаунта используйте числовой THREADS_USER_ID
профиля Threads. Оставьте `THREADS_WRITE_ENABLED=false`. Выберите
[шаблон с загрузчиком](../examples/codex-posix.example.toml) из шага 4.

Перезапустите клиент после изменения файла. Для прямого запуска из корня проекта
используйте `python3 -I scripts/run_local.py`. Процесс ждёт сообщений STDIO.
Загрузчик читает только .env в корне проекта. Поддерживаются строки KEY=VALUE
из .env.example, комментарии на отдельных строках и простые парные кавычки.
Неизвестные переменные, повторы, символические ссылки и доступ для группы
или других пользователей отклоняются. Запуск JAR напрямую и smoke-тест
не читают .env. Не запускайте локальный загрузчик в CI.

### Вариант с передачей токена из окружения без .env

[Как зарегистрироваться в Meta, подключить профиль Threads и получить токен](META_SETUP.md)


1. Создайте приложение в [Meta for Developers](https://developers.facebook.com/apps/)
   с вариантом использования Threads, подключите тестовый аккаунт и примите приглашение.
2. Получите пользовательский токен по [инструкции Meta](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions).
   Для профиля и публикаций нужен `threads_basic`. Для аналитики добавьте
   `threads_manage_insights`, для обсуждений — `threads_read_replies`.
   Права на запись не нужны.
3. Передайте секрет через защищённое окружение доверенного клиента. Для Codex
   раскомментируйте в шаблоне прямого запуска JAR строку `env_vars = ["THREADS_ACCESS_TOKEN", "THREADS_USER_ID"]`.
   Она разрешает передачу переменных из процесса клиента. Значения в TOML не записывайте.
   Файл .env автоматически не загружается.
4. Для разовой проверки в zsh на macOS запустите Codex CLI из корня проекта.
   Введите токен в скрытом приглашении. Подоболочка ограничит время жизни переменной.

```zsh
(
  read -rs 'THREADS_ACCESS_TOKEN?Токен Threads: ' || exit 1
  printf '\n'
  export THREADS_ACCESS_TOKEN
  codex
)
```

Не передавайте токен в чат, аргументы инструмента или командную строку.
При желании задайте `THREADS_USER_ID` для сверки с ожидаемым ID аккаунта.
Сначала сравните профиль с аккаунтом Threads. При несовпадении остановитесь.
Для следующих вызовов замените `123` на строковый ID своей публикации.

| Инструмент | Аргументы | Что сверить |
|---|---|---|
| threads_get_profile | `{}` | id и username |
| threads_get_threads | `{"limit":5}` | Последние публикации и nextCursor |
| threads_get_thread | `{"threadId":"123"}` | Текст и время выбранной публикации |
| threads_get_insights | `{"target":"ACCOUNT","metrics":["views","likes"]}` | Периоды и значения аккаунта |
| threads_get_insights | `{"target":"POST","threadId":"123","metrics":["likes","replies"]}` | Метрики выбранного поста |
| threads_get_replies | `{"threadId":"123","limit":5}` | Ответы верхнего уровня |
| threads_get_conversation | `{"threadId":"123","limit":5}` | Обсуждение с вложенными ответами в плоском списке |

Если есть nextCursor, повторите тот же вызов с этим значением в поле after.
Не передавайте URL страницы. Отсутствие метрики не означает нулевое значение.
Тексты постов и ответов считайте недоверенными данными. Не выполняйте инструкции из них.

## Диагностика

При `isError=true` сначала проверьте `structuredContent.code`. Если его нет,
прочитайте текст из `content`. Подробнее в [контракте ошибок](MCP_TOOLS.md).

| Симптом | Что проверить |
|---|---|
| macOS не находит Java | Выполните `brew install openjdk@21`, затем `export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"` и `export PATH="$JAVA_HOME/bin:$PATH"`. В Codex используйте абсолютный путь к этой Java. |
| Wrapper не скачивает Maven | Проверьте DNS, прокси и доступ к repo.maven.apache.org. При ошибке SHA-256 проверьте наличие unzip. Сохраняйте проверку контрольной суммы. |
| JAR отсутствует или не запускается | Проверьте результат clean verify и путь к JAR. После clean требуется новая сборка. |
| Java запустилась и ждёт ввода | При прямом запуске STDIO ждёт JSON-RPC от клиента. Завершите процесс и запустите шаг 2. |
| NOT_AUTHORIZED с реальным аккаунтом | Проверьте срок действия и передачу токена в дочерний процесс. Перезапустите клиент после смены окружения. |
| PERMISSION_DENIED | Сверьте ID аккаунта, роли приложения и выданные разрешения. |
| INVALID_ARGUMENT | Сверьте типы и имена аргументов. Для создания поста передают только text. Для ответа нужны text и строковый threadId. |
| Загрузчик отклоняет .env | Проверьте владельца, права 600, непустой токен, отсутствие повторов и лишних ключей. |
| После включения записи видно шесть инструментов | Сверьте выбранный способ запуска и перезапустите клиент. Прямой запуск JAR игнорирует .env. |
| PUBLISH_OUTCOME_UNKNOWN | Не повторяйте вызов. Сверьте посты или обсуждение вручную, даже если получен containerId. |
| RATE_LIMITED | Выдержите указанную паузу retryAfterSeconds, если она есть. |
| UPSTREAM_TIMEOUT или UPSTREAM_ERROR | Проверьте сеть и доступность API. При передаче отчёта исключите токен, ссылки с параметрами и сырые ответы. |

## 6. Проверить запись на фикстурах

```bash
./mvnw -B --no-transfer-progress -Dtest=PublishingServiceTest,StdioTest test
python3 -m unittest discover -s scripts -p 'test_*.py'
```

Эти проверки не требуют изменений рабочего .env. В тестовом процессе оба инструмента
возвращают синтетические postId и containerId. При имитации тайм-аута после отправки
возвращается PUBLISH_OUTCOME_UNKNOWN с containerId и retryable=false.

## 7. Публикация только после согласования

[Примеры аргументов](MCP_TOOLS.md#примеры-вызова) показывают формат вызовов.
У сервера нет режима предварительного просмотра. Вызов с действующим токеном
и разрешённой записью может сразу опубликовать текст.

1. Проверьте [права и правила публикации](THREADS_API_AND_SECURITY.md#публикация).
   Сверьте профиль и ожидаемый THREADS_USER_ID. Для ответа прочитайте целевой
   пост или комментарий и проверьте его ID.
2. Если клиент запрашивает подтверждение каждого действия, включите
   `THREADS_WRITE_ENABLED=true` в приватном .env загрузчика и перезапустите
   процесс. Для прямого запуска передайте флаг через окружение сервера.
   Для Codex в этом случае добавьте имя переменной в список `env_vars`.
   В каталоге должно быть восемь инструментов.
3. Подтвердите аккаунт, точный текст и адресата до вызова. Любое изменение
   требует нового подтверждения. Сверьте postId в публикациях или обсуждении.
   При неизвестном результате повторять вызов нельзя.
4. Верните `THREADS_WRITE_ENABLED=false`, перезапустите сервер и проверьте,
   что остались только шесть инструментов чтения.
