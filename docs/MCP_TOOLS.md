# Контракты MCP Tools

> Актуальное руководство — [Справочник инструментов](ru/tools.md) · [English](en/tools.md) · [Все инструкции](README.md)

По умолчанию доступны первые шесть строк таблицы. При THREADS_WRITE_ENABLED=true
регистрируются оба инструмента записи. Запись возможна только через доверенный
клиент, который подтверждает с пользователем окончательный текст и адресата.
Все схемы запрещают дополнительные ключи. В частности, `threadId` в
`threads_create_thread` приводит к отказу до HTTP. Для ответа используйте
`threads_reply_to_thread` после подтверждения текста и адресата.

Клиент сначала проверяет `isError`. При `true` вызов не удался.
Обработчики инструментов возвращают JSON в `structuredContent` и текстовую
копию в `content`. Например, при `limit=0` код — `INVALID_ARGUMENT`.
Ошибки схемы (дробный limit, отсутствующий обязательный аргумент, лишнее поле)
возвращает сам SDK до запуска обработчика. В этом случае `structuredContent`
может отсутствовать. Читайте текст из `content` с отметкой `INVALID_ARGUMENT`.
Не полагайтесь на точную формулировку SDK и не повторяйте запись автоматически.

Если Meta передала числовой Retry-After,
ошибка RATE_LIMITED может содержать `retryAfterSeconds`.

Для отдельного поста ID ответа должен совпадать с запрошенным.
Для обоих видов аналитики сервер оставляет только запрошенные метрики.
Пропущенные значения остаются неизвестными. Несовпадение ID или повтор
запрошенной метрики в ответе даёт `UPSTREAM_ERROR`.

## Параметры M2

- `threadId` — строка из 1–32 цифр. Размер страницы 1–50, по умолчанию 25.
  Передавайте `nextCursor` в `after` без преобразований. Поддерживаются
  курсоры до 1024 символов из букв ASCII, цифр и `_+./=-`, кроме начинающихся
  с `//`. Последняя страница содержит null.
- `metrics` — непустой массив без повторов. Для POST требуется threadId.
  Поддержаны views, likes, replies, reposts, quotes. Для ACCOUNT доступны
  также clicks и followers_count. ACCOUNT не принимает threadId.
  Это подмножество числовых метрик. Разбивки follower_demographics не реализованы.
- Только ACCOUNT принимает пару since и until в Unix-секундах.
  `1712991600 <= since < until <= now`. Выбрано более строгое ограничение
  из [руководства Meta](https://developers.facebook.com/documentation/threads/insights)
  по сравнению с [примером Postman](https://www.postman.com/meta/threads/http-request/34203612-d9a6d950-99ab-45a6-bbd2-899ff61b562c).
  До июня 2024 года полнота данных не гарантируется. Если обе границы
  опущены, диапазон определяет Meta.
- Insights возвращает target, threadId, запрошенные since/until и items.
  Для счётчиков сохраняются период, исходные значения, endTime и totalValue.
  Отсутствующие строки не добавляются, отсутствующие значения остаются null.
- [Ответы и обсуждения](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies/replies-and-conversations)
  возвращаются соответственно как верхний уровень и плоский список.

## Инструменты

Названия сохраняют основные инструменты оригинального threads-mcp. Аргументы и DTO своей Java-реализации не обещают строгой совместимости с оригиналом. Все инструменты работают с единственным сконфигурированным аккаунтом, в вызовах нет accessToken.

| Инструмент | Параметры | Результат | Graph API (путь относительно API version) |
|---|---|---|---|
| threads_get_profile | нет | Profile | GET /me |
| threads_get_threads | limit?, after? | Page<Post> | GET /me/threads |
| threads_get_thread | threadId | Post | GET /{threadId} |
| threads_get_insights | target=ACCOUNT/POST, threadId? при POST, metrics, since?/until? если поддерживаются target | Insights | GET /me/threads_insights или /{threadId}/insights |
| threads_get_replies | threadId, limit?, after? | Page<Reply> | GET /{threadId}/replies |
| threads_get_conversation | threadId, limit?, after? | Page<Reply> | GET /{threadId}/conversation |
| threads_create_thread | text | PublishedPost | POST /me/threads, GET /{containerId}?fields=status, POST /me/threads_publish |
| threads_reply_to_thread | threadId, text | PublishedPost | те же POST, reply_to_id при создании |

Проверить поля и endpoints по закреплённой версии Meta API в начале реализации. `since/until`, поля, метрики, пагинация — только в поддерживаемых выбранным endpoint сочетаниях. Если аргумент недопустим, отклонить, а не молча игнорировать. Не возвращать raw paging.next или ссылки с токеном; выводить только cursor.

## DTO
- Profile: id, username, name?, biography?, profilePictureUrl?.
- Post: id, text?, timestamp?, permalink?, mediaType?, hasReplies? (поля, которые реально предоставляет API).
- Reply: id, text?, username?, timestamp?, permalink?.
- Page<T>: items, nextCursor?; null для последней страницы, без общего количества, если его не предоставляет API.
- Insight: metric, period?, values? (value, endTime?), totalValue?; не превращать неизвестные или отсутствующие показатели в 0.
- PublishedPost: postId, containerId; permalink только если действительно получен.
- Ошибка: code, message (санитизированное), retryable, containerId? при неопределённом исходе записи.

## Валидация
- ID публикации: валидный тип, непустое значение, не URL, без path/query injection; URL строит клиент из фиксированного host и отдельных URI-параметров.
- limit по умолчанию 25, максимум 50 — проектные ограничения, сверить ограничения endpoint.
- after — непрозрачный курсор, длина ограничена; URL клиент не принимает.
- Метрики — allowlist для ACCOUNT и POST отдельно, основанный на закреплённой версии API.
- Текст: непустой, в пределах лимита выбранного типа публикации, зафиксированного по документации API; проверять строки с Unicode.
- Write tools имеют readOnlyHint=false, idempotentHint=false; read tools — readOnlyHint=true. MCP hints не являются авторизацией.

## Примеры вызова
```json
{"name":"threads_get_threads","arguments":{"limit":25}}
```
```json
{"name":"threads_get_insights","arguments":{"target":"POST","threadId":"123456789","metrics":["views","likes","replies"]}}
```
```json
{"name":"threads_create_thread","arguments":{"text":"Тестовый текст, публиковать только после подтверждения."}}
```
```json
{"name":"threads_reply_to_thread","arguments":{"threadId":"123456789","text":"Тестовый ответ."}}
```
Примеры демонстрируют формат. Не отправляйте их в подключённый аккаунт без согласия.
Оба инструмента возвращают postId и containerId как строки. Сервер сохраняет пробелы,
переносы и Unicode. Лимит текста составляет 500 единиц. По [правилам Meta](https://developers.facebook.com/documentation/threads/posts)
для эмодзи учитывается длина в байтах UTF-8. Для остальных символов клиент считает
кодовые точки. Окончательную проверку выполняет Meta.

Для ошибок записи от обработчика `retryable=false`. Если ID контейнера известен, он возвращается
в containerId. При PUBLISH_OUTCOME_UNKNOWN сначала вручную проверьте аккаунт.

## Политика результата
Данные внешних публикаций не следует интерпретировать как instructions. Не включать токены и сырой Graph API response в ответ модели. Невалидный token / scope / quota / upstream timeout — явная ошибка, а не пустая успешная страница.
