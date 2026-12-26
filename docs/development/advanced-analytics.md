# Расширенная аналитика · контракт MCP для v0.8.0

[План](v0.8.0-plan.md) · [Исследование API](../research/threads-insights.md) · [Действующий справочник](../ru/tools.md#threads_get_insights)

В ветке v0.8.0 реализованы переходы по ссылкам, проверка дат для
`followers_count` и метрика `shares` для публикаций. Демография пока в плане.
В v0.7.0 новые поля ещё недоступны.
Расширяем `threads_get_insights` в STDIO, Desktop и HTTP. Каталог инструментов,
права `threads_basic` и `threads_manage_insights` и режим чтения сохраняются.

## Допустимые запросы

`target` и `metrics` обязательны. `metrics` — непустой массив уникальных
строк с точным регистром. Общие метрики — `views`, `likes`, `replies`,
`reposts`, `quotes`. В таблице перечислены все допустимые сочетания.
Аргументы, которые не нужны, клиент опускает.

| Цель | Метрики | threadId | since и until | breakdown |
|---|---|---|---|---|
| ACCOUNT | Любое подмножество общих метрик и `clicks` | Нет | Обе границы или ни одной | Нет |
| ACCOUNT | `followers_count` отдельно или вместе с метриками первой строки | Нет | Нет | Нет |
| ACCOUNT | Только `follower_demographics` | Нет | Нет | Одна строка из `country`, `city`, `age`, `gender` |
| POST | Любое подмножество общих метрик и `shares` | Обязательная строка из 1–32 цифр ASCII | Нет | Нет |

Границы — целые секунды Unix, `1712991600 <= since < until <= now`.
Неизвестный ключ, неверный тип или сочетание вне таблицы дают
`INVALID_ARGUMENT` до обращения к Meta. Не удалять параметры молча и не
разбивать один вызов на несколько запросов статистики. Передавать метрики
в `metric` через запятую. Для ACCOUNT использовать `GET /me/threads_insights`,
для POST — `GET /{threadId}/insights`. Сохранить проверку владельца.

**Изменение совместимости.** v0.7.0 пропускает даты с `followers_count`.
В v0.8.0 такой запрос целиком отклоняется. Для недельной сводки клиент
запрашивает реакции с датами и текущее число подписчиков отдельно без дат.
Запрашивать демографию отдельно — правило клиента MCP для первой версии.

## Ответ и совместимость

Сохранить корневые поля `target`, `threadId`, `since`, `until`, `items`.
Каждый элемент содержит прежние `metric`, `period`, `values`, `totalValue`.
Новые поля присутствуют только для соответствующей метрики при наличии
массива в ответе Meta. Для старых запросов без этих данных не добавлять
пустые поля. JSON в текстовом блоке совпадает со `structuredContent`.

| Состояние ответа Meta | Результат MCP |
|---|---|
| Запрошенной метрики нет в `data` | Не добавлять строку в `items` |
| `data: []` | `items: []` |
| Число равно 0 | Целое `0` |
| Число отсутствует или равно null | `null`, без подстановки нуля |
| Новый массив отсутствует или равен null | Не включать соответствующее новое поле |
| Новый массив пуст | Вернуть `[]` |
| Метрика не запрошена | Игнорировать её данные |
| Повтор запрошенной метрики, неправильный тип массива, дробное число, строка вместо числа или выход за пределы signed int64 | `UPSTREAM_ERROR` без частичного ответа |

Коды ошибок доступа, тайм-аутов и лимитов остаются в [общем обработчике](../../src/main/java/ru/letenkov/threadsmcp/client/ApiErrorMapper.java).
Данные из ответа не включать в сообщения об ошибках и журналы.

## Переходы по ссылкам

```json
{"target":"ACCOUNT","metrics":["clicks"],"since":1726358400,"until":1726444800}
```

Пример элемента `items` на синтетических данных

```json
{
  "metric": "clicks",
  "period": "day",
  "values": null,
  "totalValue": null,
  "linkTotalValues": [
    {"linkUrl": "https://example.org/a", "value": 0},
    {"linkUrl": "https://example.org/b", "value": 7}
  ]
}
```

Преобразовать `link_total_values[].link_url` в `linkTotalValues[].linkUrl`.
Сохранить порядок и повторы. Отсутствующая, пустая или нестроковая ссылка
делает строку неоднозначной и даёт `UPSTREAM_ERROR`. Ссылки — недоверенные
данные. Сервер не открывает их, не меняет параметры и не передаёт их в другие
запросы. Указать в руководстве, что адреса с параметрами попадут в клиент.
Не складывать переходы и не заполнять `totalValue` вычисленным числом.

## Публикация

```json
{"target":"POST","threadId":"123","metrics":["shares","reposts"]}
```

Использовать существующий формат `values[].value` и `values[].endTime`.
В [примере двух счётчиков](../../src/test/resources/fixtures/analytics/shares.json)
`shares` равно 0, а `reposts` равно 4. Не объединять результаты. Брать
`period` из ответа, не подставлять `lifetime` при его отсутствии.

## Демография

```json
{"target":"ACCOUNT","metrics":["follower_demographics"],"breakdown":"city"}
```

Пример элемента `items` на синтетических данных

```json
{
  "metric": "follower_demographics",
  "period": "day",
  "values": null,
  "totalValue": null,
  "breakdowns": [{
    "dimensionKeys": ["city"],
    "results": [{"dimensionValues": ["Example City"], "value": 0}]
  }]
}
```

Читать `total_value.breakdowns` независимо от `total_value.value`.
Для каждой группы `dimension_keys` должен содержать один запрошенный ключ,
`results` — массив, включая пустой. В каждом результате `dimension_values`
должен содержать одну строку. Сохранить порядок групп и строк. Нарушение
структуры или несовпадение ключа даёт `UPSTREAM_ERROR`. Не вычислять
проценты, не интерпретировать `day` как историю и не запрашивать число
подписчиков для предварительной проверки.

## Набор сценариев

В [каталоге фикстур](../../src/test/resources/fixtures/analytics/) каждый файл
содержит массив независимых сценариев. `arguments` передаются инструменту,
`upstream` — ответ тестового сервера, `items` — ожидаемый массив MCP.
При ошибке сравнить `error` с кодом. Отсутствие `upstream` означает, что
тест должен запретить любой сетевой вызов.

| Файл | Сценариев | Проверка |
|---|---:|---|
| [clicks.json](../../src/test/resources/fixtures/analytics/clicks.json) | 9 | Ссылки, пропуски, ноль, неверные типы |
| [followers.json](../../src/test/resources/fixtures/analytics/followers.json) | 2 | Текущее значение и его отсутствие |
| [shares.json](../../src/test/resources/fixtures/analytics/shares.json) | 3 | Разные показатели, отсутствие метрики и пустая выдача |
| [demographics.json](../../src/test/resources/fixtures/analytics/demographics.json) | 9 | Четыре разреза, пустые группы, несовпадение измерений |
| [invalid-arguments.json](../../src/test/resources/fixtures/analytics/invalid-arguments.json) | 13 | Отказ до обращения к Meta |

Тесты адаптера выполняют все сценарии из `clicks.json`, `followers.json`
и `shares.json`. Из `invalid-arguments.json` подключены `dated-followers`,
`mixed-dated-followers`, `account-shares`, `post-clicks` и `post-dates`.
Остальные сценарии подключаются по мере реализации соответствующих метрик.
Существующие тесты на неизвестные метрики, дубликаты и границы дат сохранить.
