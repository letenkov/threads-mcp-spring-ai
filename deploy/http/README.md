# Streamable HTTP · Проверка контейнера

[План D2](../../docs/development/v0.9.0-plan.md) · [ADR 008](../../docs/development/adr/008-http-deployment.md) · [Пример настроек](http.example.properties)

Один сервер на Java 21 для одного владельца. Базовый стенд работает без NGINX,
публичных портов и действующих учётных данных. Проверяем запуск процесса,
метаданные и требование авторизации. Для локального STDIO Docker не нужен.

## Быстрый запуск без Meta

Выполняйте из корня чистой рабочей копии. Нужны Bash, Java 21 с JDK,
Docker Engine с BuildKit и Docker Compose. Проверенные версии клиента
и Compose — 29.10.2 и 5.8.1. При первой сборке нужны доступ к Maven
и загрузка образа Eclipse Temurin, закреплённого по digest.

```bash
./mvnw -B --no-transfer-progress clean package -DskipTests
bash deploy/http/check.sh
```

Команда Maven здесь только упаковывает JAR. Для полной проверки используйте
`clean verify`. Скрипт создаёт отдельный проект Compose и временную копию
общедоступных тестовых настроек. Он проверяет непривилегированного пользователя,
корневую файловую систему только для чтения, отсутствие опубликованных портов,
метаданные 200 и ответ 401 с указанием метаданных. Повторяет проверки после
перезапуска. Убеждается, что приложение отклоняет файл без владельца и
некорректный ID Threads. В конце удаляет собственные контейнер, сеть и образ.
Ожидаемые отказы запуска в конце сопровождаются строками `PASS rejected`.

## Запуск вручную

В Bash из корня проекта после сборки JAR выполните

```bash
export HTTP_SETTINGS_FILE="$PWD/deploy/http/http.example.properties"
dc=(docker compose --env-file /dev/null -p threads-http -f deploy/http/compose.yaml)
"${dc[@]}" up -d --build --wait --wait-timeout 90
"${dc[@]}" ps
"${dc[@]}" exec -T mcp id
"${dc[@]}" restart mcp
"${dc[@]}" up -d --no-recreate --wait --wait-timeout 90
"${dc[@]}" down
```

`healthy` означает, что приложение отдаёт метаданные внутри контейнера.
С хоста порт 8080 недоступен через Compose. Проверка не выполняет вход,
запрос ключей JWKS или чтение Threads. После замены файла настроек используйте
`up -d --force-recreate --wait`, после замены JAR добавьте `--build`.
Для остановки используйте тот же проект и путь к настройкам.

## Контекст сборки и настройки

[Dockerfile](Dockerfile) копирует только `target/threads-mcp-spring-ai.jar`.
Контекст — корень репозитория. [Dockerfile.dockerignore](Dockerfile.dockerignore)
оставляет в нём только этот JAR для операций COPY. Правила относятся
к этому Dockerfile. При переносе сохраняйте оба файла рядом. См.
[правила выбора файла исключений Docker](https://docs.docker.com/build/concepts/context/#dockerignore-files).

Для своего стенда укажите в `HTTP_SETTINGS_FILE` абсолютный путь к отдельному
файлу вне репозитория. При запуске он монтируется только для чтения в
`/run/threads/http.properties`. Путь должен существовать на хосте Docker.
На Linux обеспечьте доступ UID 10001, например через группу 10001 и режим
0640 с владельцем root. Не открывайте приватный файл всем пользователям.
Доступ к записи оставьте оператору. Файл задаёт свойства Spring, поэтому
используйте только доверенную конфигурацию. Не добавляйте другие параметры.

Обязательные значения описаны в [руководстве](../../docs/ru/http-deployment.md).
Здесь используются имена свойств Spring из примера. Для клиента с Origin
добавьте `threads.http.origin` с точным HTTPS-источником без пути.
Для будущего разрешённого чтения предусмотрены `threads.api.access-token`
и `threads.api.expected-user-id` в том же приватном файле. В D2 оставьте
их незаданными. Не передавайте секреты через аргументы сборки, Compose YAML
или отслеживаемый пример. `--env-file /dev/null` исключает автоматическое
чтение локального файла .env через Compose.

## HTTPS на локальном стенде

После сборки JAR выполните из корня проекта с Node.js 22+, OpenSSL и keytool

```bash
node deploy/http/check-https.mjs
```

[Сценарий](check-https.mjs) создаёт отдельный проект Compose и временные
сертификаты, подписывает тестовый JWT и обслуживает JWKS внутри стенда.
Он проверяет метаданные, ответ 401, заголовки, каталог, SSE, разрыв,
истечение сессии, DELETE и смену сертификата. Для теста интервал keep-alive
составляет одну секунду, время простоя сессии — четыре секунды.
В конце сценарий удаляет свой проект и временные файлы. Ожидаются четыре
строки `PASS`. При первом запуске Docker загрузит также образ NGINX.

### Ручная проверка

[Дополнительный файл Compose](compose.https.yaml) подключает NGINX
к [сетевому пространству Java](https://docs.docker.com/compose/how-tos/networking/).
Поэтому порт 8443 указан у сервиса mcp, хотя HTTPS принимает NGINX.
На хосте доступен только 127.0.0.1:18443. Java слушает внутренний 127.0.0.1:8080.
[Конфигурация](nginx.conf) пропускает GET метаданных и GET, POST, DELETE
для `/mcp`. Для SSE [буферизация отключена](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_buffering).

Для примера подготовьте за пределами репозитория каталог `$HOME/threads-tls`
с файлами `fullchain.pem` и `privkey.pem` для имени `mcp.example.org`.
Сохраните доверенный сертификат тестового центра в `$HOME/threads-ca.pem`.
Дайте процессу NGINX (UID/GID 101) доступ на чтение ключа, например через
группу 101 с правами 0750 на каталог и 0640 на ключ. Записывать файлы
может только оператор. Не помещайте в каталог другие секреты.

```bash
export HTTP_SETTINGS_FILE="$PWD/deploy/http/http.example.properties"
export TLS_DIR="$HOME/threads-tls" HTTPS_PORT=18443
export NGINX_CONFIG="$PWD/deploy/http/nginx.conf"
dc=(docker compose --env-file /dev/null -p threads-https -f deploy/http/compose.yaml -f deploy/http/compose.https.yaml)
"${dc[@]}" up -d --build --wait --wait-timeout 90
"${dc[@]}" exec -T proxy nginx -t
probe=(curl -siS --cacert "$HOME/threads-ca.pem" --connect-to mcp.example.org:443:127.0.0.1:18443)
"${probe[@]}" https://mcp.example.org/.well-known/oauth-protected-resource/mcp
"${probe[@]}" https://mcp.example.org/mcp
```

Ожидайте 200 с ресурсом `https://mcp.example.org/mcp` и 401 с заголовком
`WWW-Authenticate`. Параметр `--connect-to` сохраняет имя и внешний URL
при локальном подключении. Пример настроек не обеспечивает реальный вход.

### Смена сертификата и остановка

Сохраните предыдущую пару в защищённом месте вне смонтированного каталога.
Замените оба файла внутри того же каталога, сохранив права доступа.
В том же сеансе Bash выполните [проверку и перезагрузку NGINX](https://nginx.org/en/docs/control.html).

```bash
"${dc[@]}" exec -T proxy nginx -t && "${dc[@]}" exec -T proxy nginx -s reload
"${probe[@]}" https://mcp.example.org/.well-known/oauth-protected-resource/mcp
openssl x509 -in "$TLS_DIR/fullchain.pem" -noout -fingerprint -sha256
openssl s_client -connect 127.0.0.1:18443 -servername mcp.example.org </dev/null | openssl x509 -noout -fingerprint -sha256
```

Проверьте ответ 200 и совпадение отпечатков. При ошибке восстановите
предыдущую пару и повторите проверку и reload. При пересоздании Java
пересоздайте оба сервиса через `"${dc[@]}" up -d --force-recreate --wait`.
После потери сессии и ответа 404 клиент заново выполняет initialize.
Для остановки используйте `"${dc[@]}" down`.
