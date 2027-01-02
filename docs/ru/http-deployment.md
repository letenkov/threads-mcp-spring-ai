# Развёртывание Streamable HTTP для одного владельца

[Документация](../README.md) · [English](../en/http-deployment.md) · v0.19.0

[Настройки и команды](streamable-http.md)

Для локального STDIO прокси не нужен. Разделы 1–5 описывают отдельный JAR v0.19.0.

## GHCR

Для Docker Compose дождитесь публикации образа v0.19.0 в GHCR. [Стенд Minikube](kubernetes.md) использует закреплённый по digest образ v0.17.1.

В образ 0.19.0 для Linux AMD64 и ARM64 входят Java, защита квоты и защита от циклических вызовов.
На хосте нужны Bash, Docker и Compose с поддержкой `!reset`.
Тег `0.19.0` закрепляет версию, а `0.19` следует за последним опубликованным
патчем серии.

```bash
docker pull ghcr.io/letenkov/threads-mcp:0.19.0
```

### Проверка без токена Meta

Распакуйте [исходники v0.19.0](https://github.com/letenkov/threads-mcp-spring-ai/archive/refs/tags/v0.19.0.zip)
и откройте корень проекта в Bash. В ZIP плагина Desktop файлов Compose нет.
После успешного [релизного запуска CI](https://github.com/letenkov/threads-mcp-spring-ai/actions/workflows/ci.yml)
скопируйте из его сводки полное значение **Pinned reference** для v0.19.0.

```bash
read -r -p 'Pinned reference: ' image
bash deploy/http/check.sh "$image" && export HTTP_IMAGE_DIGEST="${image#*@}"
```

Скрипт скачает образ и запустит его без открытых портов. До и после перезапуска
ожидайте `metadata 200, challenge 401`. Две строки `PASS rejected` означают,
что сервер отклонил некорректные настройки. Скрипт удалит временные контейнеры.

### Запуск с HTTPS

В том же сеансе Bash выполните `mkdir -p "$HOME/threads/tls"`. Храните эти файлы вне репозитория.

1. Скопируйте [пример настроек](../../deploy/http/http.example.properties) в
   `$HOME/threads/http.properties`. Заполните свойства по разделу 2. Дайте
   UID 10001 доступ на чтение. При первом запуске не указывайте токен Meta.
2. Скопируйте [nginx.conf](../../deploy/http/nginx.conf) в `$HOME/threads/nginx.conf`.
   Замените `mcp.example.org` своим доменом. Поместите `fullchain.pem` и `privkey.pem`
   в `$HOME/threads/tls`. Обеспечьте UID 101 доступ к конфигурации и сертификатам.
   Ограничьте доступ к ключу и настройкам сервера.

```bash
export HTTP_SETTINGS_FILE="$HOME/threads/http.properties"
export TLS_DIR="$HOME/threads/tls" HTTPS_PORT=18443
export NGINX_CONFIG="$HOME/threads/nginx.conf"
dc=(docker compose --env-file /dev/null -p threads-ghcr
    -f deploy/http/compose.yaml -f deploy/http/compose.image.yaml
    -f deploy/http/compose.https.yaml)
"${dc[@]}" up -d --no-build --pull always --wait --wait-timeout 90
"${dc[@]}" ps
```

Порт HTTPS доступен только на хосте. Подставьте имя из доверенного сертификата.
Ожидайте 200 для метаданных и 401 для запроса без авторизации.

```bash
domain=mcp.example.org
for path in /.well-known/oauth-protected-resource/mcp /mcp; do
  curl -q --noproxy '*' --connect-to "$domain:443:127.0.0.1:$HTTPS_PORT" \
    -sS -o /dev/null -w "%{http_code} $path\n" "https://$domain$path"
done
```

Для ChatGPT Web потребуется внешний HTTPS на порту 443 с маршрутом к локальному
слушателю. После проверки OAuth добавьте `threads.api.access-token` и
`threads.api.expected-user-id` в приватный файл настроек. Пересоздайте оба
контейнера командой `"${dc[@]}" up -d --force-recreate --no-build --wait`.
После повторного подключения вызовите `threads_get_profile`. Для остановки выполните `"${dc[@]}" down`.
[Что проверено для образа](../development/v0.19.0-review.md#ghcr).

## Проверка сборки из исходников

В корне проекта с JDK 21, Docker Compose, Node.js 22+, Python 3, OpenSSL и awk выполните

```bash
./mvnw -B --no-transfer-progress clean verify
bash deploy/http/check.sh
node deploy/http/check-https.mjs
```

Сценарии создают временные контейнеры и проверяют HTTPS с тестовыми ключами
без токена Meta. В [конфигурации Compose](../../deploy/http/nginx.conf) у всех
запросов общий лимит 20 запросов в секунду и 8 активных соединений.
В примере для отдельного хоста в разделе 4 лимит задан на IP.

Если после авторизации сервер возвращает 400, проверьте, что прокси передаёт один
заголовок `MCP-Protocol-Version` с согласованной версией.

## 1. Подготовьте хост

Понадобятся Java 21, собранный из исходников JAR и один процесс сервера.
Для [сборки и тестов](../development/building.md) дополнительно нужны JDK 21,
Maven Wrapper и Python 3. Для доступа через публичный URL подготовьте доменное имя
и HTTPS с доверенным сертификатом. Оставьте порт 8080 доступным только внутри хоста.
Прокси и JAR должны видеть один и тот же loopback. У отдельных контейнеров он обычно разный.

## 2. Согласуйте адрес и авторизацию

Выберите постоянный URL вида `https://mcp.example.org/mcp`. Замените пример своим доменом.
В [совместимом провайдере OAuth](https://developers.openai.com/plugins/build/auth)
включите Authorization Code с PKCE S256 и ограничьте вход владельцем.

| Переменная процесса | Откуда взять |
|---|---|
| `THREADS_HTTP_ISSUER` | Точный `issuer` из метаданных провайдера, совпадающий с `iss` токена |
| `THREADS_HTTP_JWKS` | Публичный HTTPS-адрес `jwks_uri` этого издателя |
| `THREADS_HTTP_RESOURCE` | Полный URL с /mcp. Он должен входить в `aud` токена доступа |
| `THREADS_HTTP_SUBJECT` | Постоянный `sub` владельца у издателя OAuth. ID Threads задаётся отдельно |
| `THREADS_HTTP_ORIGIN` | Необязательно. Укажите один точный доверенный HTTPS-источник только для клиента, отправляющего Origin |

Требуется JWT доступа RS256 со сроком действия и правом `threads.read`.
Настройте регистрацию клиента у провайдера. При ручной регистрации перенесите точный
Redirect URI из ChatGPT в разрешённые адреса этого клиента. Не меняйте callback Meta.

## 3. Запустите локально без данных Threads

В отдельном процессе без токена Threads выполните [команды запуска](streamable-http.md#запуск).
Убедитесь, что запись отключена, метаданные возвращают 200, а /mcp без авторизации — 401.
Сначала устраните локальные ошибки. Не открывайте порт приложения наружу.

## 4. Настройте прокси

Пример для существующего выделенного HTTPS-хоста NGINX с уже настроенным сертификатом.
Значения лимитов примерные. Конфигурация ниже не проверялась на сервере оператора.

```nginx
# http
limit_req_zone $binary_remote_addr zone=threads_mcp:1m rate=10r/s;

# server (TLS)
location ~ ^/(mcp|\.well-known/oauth-protected-resource/mcp)$ {
    limit_req zone=threads_mcp burst=20 nodelay;
    limit_req_status 429;
    client_max_body_size 64k;
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 16m;
    proxy_next_upstream off;
    access_log off;
}
```

Сохраните заголовки Authorization, Origin, Accept, MCP-Protocol-Version и Mcp-Session-Id.
Проверьте журналы на всех уровнях. Исключите запись токенов, тел и идентификаторов сессий.
До применения проверьте конфигурацию командой `nginx -t`. См. документацию NGINX
по [проксированию](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)
и [ограничению частоты](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html).

## 5. Проверьте подключение и откат

1. Выполните [проверки публичного адреса](streamable-http.md#проверка-перед-подключением-chatgpt).
   Убедитесь, что в метаданных нет адреса 127.0.0.1 и прокси сохраняет `WWW-Authenticate`.
2. Проверьте вход в Inspector и затем отдельно [в ChatGPT](https://developers.openai.com/plugins/deploy/connect-chatgpt).
   В обоих клиентах ожидаются восемь инструментов чтения. Без токена Threads вызов профиля
   должен вернуть ошибку инструмента `NOT_AUTHORIZED`.
3. Только с согласия владельца передайте серверу `THREADS_ACCESS_TOKEN` через защищённое
   окружение и задайте проверенный `THREADS_USER_ID`. Перезапустите процесс, подключитесь
   заново и проверьте профиль. Результаты вызовов станут доступны клиенту.
4. Для отката отключите маршрут HTTPS, отзовите доступ OAuth и остановите HTTP-процесс.
   Запустите JAR без активного Spring-профиля и проверьте список инструментов по STDIO.

## 6. Обновление и восстановление стенда Compose

Локальная проверка проходит без токена Meta. Для резервного запуска по STDIO ниже используется JAR предыдущей версии v0.8.2.

### Перед обновлением

- Запишите рабочие версии приложения, образов Java и NGINX, имена проекта
  Compose и файлов запуска. Сохраните проверенную конфигурацию и JAR v0.8.2
  с контрольной суммой. Подготовьте новый образ в отдельном проекте.
- Держите актуальный файл настроек владельца и каталог TLS вне каталогов
  версий. Сохраняйте ссылки на них. При откате оставьте текущие ключи и
  токены. Не подключайте к стенду хранилище Desktop.
- Проверьте доступ к консоли хоста независимо от MCP. Запланируйте простой.
  Остановите прежний процесс до запуска нового. Две копии сервера не должны
  одновременно владеть одним файлом.

### Замена и откат

Используйте [инструкцию Compose](../../deploy/http/README.md) для подготовки
переменных. В Bash задайте для каждой версии отдельную команду с её файлами
и именем проекта. В примере `old` обозначает уже работающий проект.
Замените пути и имена своими. Проверьте, что обе версии используют нужные
настройки владельца, а у каждой версии свой файл NGINX.

Перед сборкой в каждом каталоге должен быть подготовлен проверенный JAR в `target/`.
Укажите абсолютные пути к актуальному приватному файлу свойств Spring и
каталогу TLS с файлами `fullchain.pem` и `privkey.pem`. Сохраните прежний
локальный порт. В примере это 18443. Если конфигурация прокси лежит отдельно,
сохраните путь к ней для каждой версии и не сбрасывайте `NGINX_CONFIG`.

```bash
export HTTP_SETTINGS_FILE=/srv/private/http.properties
export TLS_DIR=/srv/private/tls
export HTTPS_PORT=18443
old=(docker compose --env-file /dev/null -p threads-https -f /srv/old/deploy/http/compose.yaml -f /srv/old/deploy/http/compose.https.yaml)
new=(docker compose --env-file /dev/null -p threads-next -f /srv/new/deploy/http/compose.yaml -f /srv/new/deploy/http/compose.https.yaml)
unset NGINX_CONFIG
"${old[@]}" images
"${new[@]}" build mcp && "${new[@]}" pull proxy
```

Если подготовка прошла успешно, закройте внешний маршрут. Сохраните образы
и тома. После остановки старой пары запустите новую.

```bash
"${old[@]}" down && "${new[@]}" up -d --no-build --pull never --wait --wait-timeout 90
```

Сверьте сертификат, URL ресурса, ответ 401 без JWT и доступ владельца.
Откройте новую сессию и проверьте восемь инструментов чтения. При отказе
зафиксируйте время и верните прежнюю пару без пересборки.

```bash
"${new[@]}" down && "${old[@]}" up -d --no-build --pull never --wait --wait-timeout 90
"${old[@]}" images
```

Сравните идентификаторы образов и повторите проверки. Старая сессия потеряна.
Цель — восстановить доступ за 30 минут без потери подтверждённых настроек.
При ошибке оставьте внешний маршрут закрытым. Для аварийной остановки выполните
`"${old[@]}" stop proxy` или `"${new[@]}" stop proxy` для активного проекта.
Проверьте отключение с клиента. При подозрении на утечку отзовите доступ у провайдера.

### Если предыдущего образа нет

После остановки новой пары оставьте HTTPS закрытым. Сверьте контрольную сумму
резервного JAR по доверенному источнику. Из корня проекта проверьте STDIO.

```bash
python3 -B scripts/smoke_stdio.py /srv/backup/threads-mcp-spring-ai.jar --read-only-version 0.8.2
```

Проверка запускает JAR без токена Meta, сверяет каталог и ожидает
`NOT_AUTHORIZED` при чтении профиля. Затем процесс завершается.
Для продолжения работы выберите сохранённый JAR в локальном клиенте STDIO.
Это резервный доступ с компьютера владельца. HTTPS остаётся отключённым.
