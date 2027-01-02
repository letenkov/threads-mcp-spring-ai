# Streamable HTTP

[Документация](../README.md) · [English](../en/streamable-http.md) · v0.17.1

[Развёртывание за HTTPS-прокси](http-deployment.md) · [Отчёт о проверках](../development/v0.17.1-review.md) · [Ревизия HTTP](../development/v0.2.0-review.md)

[Проверить в ChatGPT через OpenAI Tunnel](openai-tunnel.md)

Используйте [JAR v0.17.1](installation.md) или соберите проект с JDK 21.
В v0.17.1 по HTTP доступны восемь [инструментов чтения](tools.md) для одного владельца.
В [предыдущих проверках](../development/v0.9.0-review.md) ChatGPT получил данные Threads через OpenAI Tunnel с локально выпущенным JWT.
На отдельном стенде Ubuntu владелец подключился по HTTPS через Auth0 и проверил все восемь инструментов чтения в ChatGPT Web в Chrome.

Перед выдачей доступа к HTTP проверьте [права поиска и упоминаний](meta-setup.md).

## Проверка без аккаунтов

Выполните в Bash из корня проекта. Токены и провайдер авторизации не нужны.
Запросы к реальному API Meta не выполняются.

```bash
./mvnw -B --no-transfer-progress -Dtest=HttpTransportTest clean test
```

На macOS и Linux ожидаются 19 успешных тестов, включая проверку продления токена. Проверка запускает Tomcat на временном локальном порту,
подписывает тестовые JWT, получает список инструментов и тестовый профиль,
закрывает сессии и проверяет отказы доступа и ошибки конфигурации.

## Запуск

[Скачайте JAR](installation.md) или [соберите его](../development/building.md). Замените примеры значений своими.
Нужен провайдер OAuth, совместимый с [авторизацией ChatGPT](https://developers.openai.com/plugins/build/auth)
и выпускающий JWT доступа с подписью RS256. Вход и регистрацию клиента обеспечивает провайдер.
Укажите точный адрес издателя, URL открытых ключей JWKS, публичный URL MCP в качестве
аудитории и постоянный идентификатор владельца из поля sub. Токен должен содержать
право `threads.read` и срок действия. Для чтения реальных данных нужен отдельный
[токен пользователя Threads](meta-setup.md). В окружении Java укажите
`THREADS_ACCESS_TOKEN` для ручного режима или задайте параметры
[управления токеном](configuration.md#управление-токеном). Сначала остановите
процесс STDIO, если он использует тот же файл. Не передавайте токен Threads
MCP-клиенту. JAR не читает `.env`.

```bash
export THREADS_HTTP_ISSUER=https://issuer.example.org
export THREADS_HTTP_JWKS=https://issuer.example.org/keys
export THREADS_HTTP_RESOURCE=https://mcp.example.org/mcp
export THREADS_HTTP_SUBJECT=example-owner
export THREADS_WRITE_ENABLED=false
java -jar target/threads-mcp-spring-ai.jar --spring.profiles.active=streamable-http
```

Во втором терминале проверьте метаданные и требование авторизации.

```bash
curl -i http://127.0.0.1:8080/.well-known/oauth-protected-resource/mcp
curl -i http://127.0.0.1:8080/mcp
```

Ожидайте HTTP 200 с публичным URL ресурса, затем 401 с заголовком `WWW-Authenticate`.
Неверный токен даёт 401. Чужой аккаунт, отсутствие права или недопустимый Origin дают 403.
По умолчанию принимаются только запросы без Origin. При необходимости укажите
в `THREADS_HTTP_ORIGIN` один точный HTTPS-источник без завершающего слеша.
Авторизация на /mcp обязательна всегда. При включённой записи или диагностическом ping
HTTP-сервер не запустится.

## Подключение клиента

1. Настройте на том же хосте обратный HTTPS-прокси. Направьте /mcp и путь метаданных
   из примера на 127.0.0.1:8080. Сохраняйте Authorization, Origin, заголовки MCP и потоки SSE.
   Отключите буферизацию ответов, ограничьте размер и частоту запросов. Исключите из логов
   токены, идентификаторы сессий и тела сообщений. Не открывайте HTTP-порт наружу.
2. В Inspector выберите Streamable HTTP и публичный URL ресурса. Войдите через провайдера
   OAuth. Проверьте каталог своей версии и профиль до передачи данных в ChatGPT.
3. Если разрешения рабочего пространства позволяют, следуйте [инструкции ChatGPT](https://developers.openai.com/plugins/deploy/connect-chatgpt).
   Используйте тот же HTTPS-адрес и OAuth. Результаты будут переданы ChatGPT. Не вставляйте
   секреты в чат. При истечении сессии повторите инициализацию. Лимит — 15 минут простоя
   и до 32 сессий на процесс. Используйте один экземпляр сервера.
4. Для отключения уберите маршрут прокси и остановите процесс. Для возврата к STDIO
   уберите активный профиль Spring из окружения и запустите JAR без профиля.

## Проверка перед подключением ChatGPT

После настройки HTTPS откройте второй терминал. В Bash подставьте свой домен.
Эти два запроса не требуют токена и не вызывают инструменты Threads.

```bash
base=https://mcp.example.org
curl -sS -i --max-time 10 "$base/.well-known/oauth-protected-resource/mcp"
curl -sS -i --max-time 10 "$base/mcp"
```

1. Первый ответ должен вернуть 200. Поле `resource` должно точно совпадать с
   `THREADS_HTTP_RESOURCE`, а `authorization_servers` — содержать `THREADS_HTTP_ISSUER`.
   Во втором ответе ожидается 401 с заголовком `WWW-Authenticate` и ссылкой
   `resource_metadata` на первый адрес. При редиректе на HTML-страницу входа
   проверьте, что прокси пропускает запрос к приложению.
2. У провайдера OAuth проверьте поддержку Authorization Code с PKCE S256.
   Настройте выпуск токена доступа с `aud`, равным публичному URL с /mcp,
   `sub`, равным `THREADS_HTTP_SUBJECT`, и правом `threads.read`.
   Сверьте `iss` посимвольно, включая завершающий слеш.
3. В [ChatGPT Plugins](https://chatgpt.com/plugins) выберите **+ → Add custom MCP server**.
   Укажите имя **Threads MCP**, публичный HTTPS-адрес с /mcp и OAuth.
   Если клиент регистрируется вручную, скопируйте точный Redirect URI из настроек
   подключения в список разрешённых адресов провайдера OAuth для MCP.
   Настройки обратного вызова приложения Meta при этом не меняются.
4. После входа проверьте число инструментов чтения. В v0.17.1 их восемь. Для проверки без
   данных аккаунта оставьте `THREADS_ACCESS_TOKEN` пустым и попросите ChatGPT
   вызвать только `threads_get_profile`. Ожидается ошибка инструмента
   `NOT_AUTHORIZED`. Если вместо неё пришёл HTTP 401, проверьте авторизацию MCP.
   До проверки списка инструментов не передавайте серверу токен реального аккаунта.

## Экспорт Prometheus

По умолчанию экспорт выключен. Для включения добавьте две строки
в приватный файл настроек HTTP и перезапустите процесс.

~~~properties
threads.metrics.enabled=true
threads.metrics.token-file=/absolute/private/metrics.token
~~~

В снимке есть английские описания HELP, загрузка CPU процесса, виртуальная память,
куча JVM, потоки, время работы и суммарные показатели GC. Виртуальная память
не показывает физическую память процесса. Если срок управляемого токена известен
и совместное хранилище отключено, `threads_token_expires_in_seconds` показывает
оставшиеся секунды. Отсутствие ряда означает, что срок недоступен.

Сгенерируйте отдельный случайный ключ из 32 байт и запишите его в Base64URL
без дополнения (43 символа, допустим один LF в конце). Укажите абсолютный путь
без ссылок к обычному файлу в приватном каталоге вне репозитория. Владелец файла
должен совпадать с пользователем сервера, права 0400 или 0600. При неверном файле
сервер остановится. Не используйте для сбора токен Threads или JWT клиента MCP.

На том же хосте настройте сбор через `GET http://127.0.0.1:8080/internal/metrics`.
Для [Prometheus](https://prometheus.io/docs/prometheus/latest/configuration/configuration/)
подготовьте отдельную приватную копию ключа. Не открывайте маршрут на внешнем
прокси. После смены ключа перезапустите сервер. Для отключения уберите обе
настройки и перезапустите процесс. STDIO не открывает порт.
См. [ADR 016](../development/adr/016-http-metrics.md).

[Стенд с дашбордом Grafana и тремя правилами Prometheus](../../deploy/monitoring/README.md) использует job `threads-lab`. При использовании примера ниже замените в селекторах job на `threads-mcp`.

~~~yaml
scrape_configs:
  - job_name: threads-mcp
    metrics_path: /internal/metrics
    follow_redirects: false
    authorization:
      type: Bearer
      credentials_file: /absolute/collector/metrics.token
    static_configs:
      - targets: ["127.0.0.1:8080"]
~~~
