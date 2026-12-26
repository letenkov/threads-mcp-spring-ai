# Развёртывание Streamable HTTP для одного владельца

[Документация](../README.md) · [English](../en/http-deployment.md) · v0.8.0

[Настройки и команды](streamable-http.md)

Инструкция для закрытого тестового стенда v0.8.0. Перед публичным запуском
закройте [оставшиеся замечания ревизии](../development/v0.2.0-review.md). Для локального STDIO эти шаги не нужны.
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
