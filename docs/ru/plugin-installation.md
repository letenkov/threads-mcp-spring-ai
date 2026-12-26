# Установка Threads MCP на Windows, macOS и Linux

[Изображения в Desktop](images.md) требуют отдельной настройки. Имитация изображений не отключает реальную отправку текста.

[English](../en/plugin-installation.md) · [Документация](../README.md) · [30 примеров запросов для ChatGPT Desktop](examples.md)

**Нужна Java 21 LTS.** Установите [JRE 21 для вашей ОС](installation.md#установите-java).
Уже установленная JDK 21 тоже подходит. Java в ZIP не входит.
Проверьте версию командой `java -version`.

| Способ установки | Доступность | Где указать данные |
|---|---|---|
| [Отдельный JAR](#1-первый-запуск-с-токеном-threads) | Версия v0.8.0. Ручная настройка на macOS, Linux и Windows. Проверка Windows ещё предстоит. | Токен в окружении процесса |
| [Локальный ZIP](#2-первый-запуск-zip) | v0.8.0. Проверена на фикстурах. Предыдущую версию проверили на macOS. Установка на Linux не проверена. Нативная Windows не поддерживается. | Числовой ID и долгосрочный токен в приватном файле при первом запуске |

Для ZIP v0.8.0 см. [настройку разрешений](#разрешения-на-публикацию-в-desktop) и [публикацию](publishing.md).

По умолчанию ZIP v0.8.0 предоставляет восемь инструментов чтения в локальных сеансах Codex без туннеля.
Если у вас уже есть хранилище, сначала [проверьте его формат](shared-stdio.md).
Отдельная учётная запись ОС и другой токен нужны только для проверки чистой
установки рядом с существующим хранилищем.

## Где указать секреты

У ZIP нет полей ввода секретов. В [проверке на Mac](../research/chatgpt-desktop-plugin-credentials.md#передача-переменных-окружения-в-java)
плагин не получил переменные из окружения Codex. Новый ZIP читает
локальный файл один раз для импорта, при следующих запусках в файле нужен только ID.
Ни один вариант не требует секрета приложения для готового долгосрочного токена.

В [ChatGPT Desktop](https://learn.chatgpt.com/docs/extend/mcp) откройте
**Settings → MCP servers → Add server**. Здесь можно отдельно подключить
JAR через **STDIO**, указать команду и аргументы, затем выбрать **Save → Restart**.
Это не создаёт хранилище плагина. Ниже показан вариант через общий файл
настроек Codex. Выберите один способ регистрации сервера.

При проверке Codex CLI 0.180.0 команда `codex mcp add --env` сохранила
тестовое значение открытым текстом в TOML. Не передавайте так токен.
[Как проверяли настройки плагина](../research/chatgpt-desktop-plugin-credentials.md)

## 1. Первый запуск с токеном Threads

1. [Установите Java 21, скачайте JAR и проверьте SHA-256](installation.md).
   Выполните `java -version` в той системе, где клиент запускает сервер.
2. [Получите пользовательский токен Threads](meta-setup.md). Через локальный
   менеджер секретов передайте процессу клиента `THREADS_ACCESS_TOKEN`.
   Для проверки владельца можно передать `THREADS_USER_ID` с числовым ID Threads.
   Полностью перезапустите клиент в этом окружении. Приложение, запущенное
   через значок, может не видеть переменные терминала.
3. Откройте или создайте файл из таблицы. Добавьте блок один раз, сохранив
   остальные настройки. Замените путь к JAR на свой абсолютный путь.

| ОС | Файл Codex по умолчанию | Пример пути к JAR |
|---|---|---|
| Windows | `%USERPROFILE%/.codex/config.toml` | `C:/Tools/Threads/threads-mcp-spring-ai.jar` |
| macOS | `~/.codex/config.toml` | `/Users/alex/Threads/threads-mcp-spring-ai.jar` |
| Linux | `~/.codex/config.toml` | `/home/alex/Threads/threads-mcp-spring-ai.jar` |

```toml
[mcp_servers.threads]
command = "java"
args = ["-jar", "C:/Tools/Threads/threads-mcp-spring-ai.jar", "--spring.config.location=classpath:/application.yml"]
env_vars = ["THREADS_ACCESS_TOKEN", "THREADS_USER_ID"]
```

В `env_vars` перечислены только имена. Не вставляйте секреты в чат, TOML,
аргументы команд, архив или Git. Для WSL используйте Java, пути и окружение
Linux внутри WSL. Откройте новый локальный сеанс и перейдите к разделу 3.

### Разовый запуск через Codex CLI

Если менеджера секретов нет, откройте новый терминал и выполните команду
для своей системы после сохранения TOML. Введите токен в скрытом приглашении
терминала. Значение будет доступно процессу Codex и его дочерним процессам.
Используйте доверенный каталог. Эти команды не передают токен уже открытой
программе Desktop. В запущенном сеансе перейдите к проверке из раздела 3.

**Windows · PowerShell 7**

```powershell
$env:THREADS_ACCESS_TOKEN = Read-Host "Threads access token" -MaskInput
try {
    if ($env:THREADS_ACCESS_TOKEN) { codex }
} finally {
    Remove-Item Env:THREADS_ACCESS_TOKEN -ErrorAction SilentlyContinue
}
```

**macOS / Linux · Bash**

```bash
bash -c 'IFS= read -rs -p "Threads access token: " THREADS_ACCESS_TOKEN && printf "\n" && test -n "$THREADS_ACCESS_TOKEN" && export THREADS_ACCESS_TOKEN && exec codex'
```

## 2. Первый запуск ZIP

Нужны Java 21, Codex CLI, `unzip` и локальная файловая система POSIX.
Скачайте оба файла одного релиза в `~/Downloads`.

- [threads-mcp-0.8.0.zip](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.8.0/threads-mcp-0.8.0.zip)
- [threads-mcp-0.8.0.zip.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.8.0/threads-mcp-0.8.0.zip.sha256)

Если `threads-mcp` уже установлен, [перейдите к обновлению](#обновление-и-откат-плагина).

**Обновление с ранней сборки.** Если уже есть совместимое хранилище v2,
остановите старый плагин. Создайте рядом с `token.json` файл `config.properties`
с правами 0600 и только строкой `threads.user-id=123456789`, подставив свой ID.
Не добавляйте токен повторно. Старый файл настроек не переносится автоматически.
После этого перейдите к [подключению плагина](#подключите-плагин).

### Подготовьте один файл

Если `~/.threads-mcp` уже существует, остановитесь. Не удаляйте хранилище
или файлы блокировок для повторной настройки. Для новой установки создайте
локальную папку с правами 0700 и файл с правами 0600 вне Git и облачных дисков.

```bash
(
  set -eu
  umask 077
  mkdir "$HOME/.threads-mcp"
  touch "$HOME/.threads-mcp/config.properties"
)
```

Откройте `~/.threads-mcp/config.properties` в редакторе обычного
текста без синхронизации и резервных копий. На Mac открыть папку можно
через Finder → ⌘⇧G → `~/.threads-mcp`. Замените примеры на свой числовой
ID Threads и [действующий долгосрочный токен](meta-setup.md).
Сохраните только две строки без кавычек, комментариев и пробелов. Закройте
редактор, чтобы он не восстановил секрет из старого буфера.

```properties
threads.user-id=123456789
threads.access-token=YOUR_LONG_LIVED_ACCESS_TOKEN
```

### Подключите плагин

Включение плагина разрешает серверу проверить владельца через Meta уже при
запуске. Токен хранится без шифрования. Скопируйте ZIP и файл контрольной
суммы в `~/Downloads`. Выполните блок целиком, остановитесь при ошибке.

```bash
bash <<'SETUP'
set -eu
archive="$HOME/Downloads/threads-mcp-0.8.0.zip"
root="$HOME/.local/share/threads-mcp-local"
read -r expected _ < "$archive.sha256"
case "$(uname -s)" in
  Darwin) digest=$(shasum -a 256 "$archive") ;;
  Linux) digest=$(sha256sum "$archive") ;;
  *) exit 1 ;;
esac
[ "${digest%% *}" = "$expected" ] || { echo "SHA-256 mismatch" >&2; exit 1; }
mkdir -p "$HOME/.local/share"
mkdir "$root"
mkdir -p "$root/.agents/plugins" "$root/plugins/threads-mcp"
unzip -q "$archive" -d "$root/plugins/threads-mcp"
cat > "$root/.agents/plugins/marketplace.json" <<'JSON'
{
  "name": "threads-mcp-local",
  "plugins": [
    {
      "name": "threads-mcp",
      "source": {
        "source": "local",
        "path": "./plugins/threads-mcp"
      },
      "policy": {
        "installation": "AVAILABLE",
        "authentication": "ON_USE"
      },
      "category": "Developer Tools"
    }
  ]
}
JSON
SETUP
```

**Подключите каталог**, если ещё не добавляли его в Codex.

```bash
codex plugin marketplace add "$HOME/.local/share/threads-mcp-local"
```

**Установите плагин.** Проверьте, что у `threads-mcp` указан статус `enabled`.

```bash
codex plugin add threads-mcp@threads-mcp-local
codex mcp list
```

Статус `enabled` подтверждает только регистрацию. Откройте новый локальный
сеанс **This computer** и попросите перечислить инструменты
`threads-mcp` без их вызова. При обнаружении инструментов
запускается Java и выполняется проверка владельца в Meta. Если два сеанса
стартовали одновременно, после успешного импорта перезапустите второй.

### Как убедиться, что импорт завершён

После первого запуска Java проверьте имена файлов и наличие ключа без
вывода значения. Во втором запуске ожидается тот же результат.

```bash
(
  set -eu
  cd "$HOME/.threads-mcp"
  test -s token.json && test -f token.json.lock && test -f token.json.maintenance.lock &&
    awk '
      /^threads[.]user-id=[0-9]+$/ { owners++; next }
      /^threads[.]publish-enabled=(true|false)$/ { posts++; next }
      /^threads[.]reply-enabled=(true|false)$/ { replies++; next }
      { unexpected = 1 }
      END { exit (unexpected || owners != 1 || posts > 1 || replies > 1) }
    ' config.properties && echo "Import OK"
)
```

Ожидается `Import OK`. Эта проверка подтверждает наличие файлов после импорта. Права записи проверяются отдельно. При неверном ID или отказе Meta исправьте исходные
данные только если хранилище и обе блокировки отсутствуют. Если остались
одновременно токен в настройках и файлы хранилища, остановите плагин и
проверьте состояние локально. Автоматической перезаписи нет.

Сервер не знает даты истечения импортированного токена. Выберите токен
с запасом срока действия. Первое продление возможно через 24 часа после
проверки или при следующем запуске. Если токен истечёт раньше, потребуется
повторная авторизация. После продления используются срок из ответа Meta,
окно 7 дней и интервал проверки 6 часов. До первого продления старые
сборки не смогут прочитать новую запись с полем `importedAt`.

## 3. Проверка

Если установили ZIP в Desktop, перед вызовом инструмента откройте
**Settings → MCP servers**. Убедитесь, что `threads-mcp` находится в разделе
**From plugins**. Ручная регистрация с тем же именем в разделе **Servers**
может скрыть сервер плагина. При конфликте переименуйте ручную запись
или удалите её, если она больше не нужна. Перезапустите Desktop и снова
проверьте источник.

Откройте [новый локальный сеанс](https://learn.chatgpt.com/docs/plugins)
в режиме **This computer** или запустите `codex` в терминале.
Если разрешаете один запрос к Meta, отправьте текст ниже. Для ZIP замените
`threads` на `threads-mcp`.

> Используй только сервер threads. Один раз вызови threads_get_profile с
> аргументами {}. Сообщи только успех или код ошибки без данных профиля.
> Если сервер недоступен, остановись.

Статус `enabled` подтверждает включение. Получение профиля подтверждает
доступ к Threads. При `NOT_AUTHORIZED` проверьте срок действия токена и
окружение клиента для JAR или [хранилище и ID владельца](shared-stdio.md)
для ZIP. [Другие ошибки](troubleshooting.md).

## Обновление и откат плагина

Выберите способ по источнику установки.

- Для своего приватного ZIP, импортированного через **New Plugin**, используйте [Plugin Creator](#обновление-через-plugin-creator).
- Для `threads-mcp@threads-mcp-local` используйте [локальный каталог](#обновление-локального-каталога).

### Обновление через Plugin Creator

Повторный импорт через **New Plugin** может вызвать ошибку
`A plugin named threads-mcp already exists`. Сохраните имя плагина и обновите
существующую запись. Этот способ [проверен на macOS](../development/v0.5.0-review.md#plugin-creator-update).

1. Скопируйте ссылку на свой приватный плагин. ID — часть ссылки после
   `/plugins/`. Если ссылки нет, попросите Plugin Creator показать ID и состав
   ваших плагинов без изменений. Проверьте наличие `mcp.json` и
   `server/threads-mcp-spring-ai.jar`. Если найдено только подключение
   App-backed с `.app.json`, остановитесь.
2. Скачайте ZIP из доверенного релиза и сверьте SHA-256. В чате с Plugin Creator
   прикрепите только ZIP. Не прикрепляйте файлы из `~/.threads-mcp/`.
   Подставьте свой ID и версию нового пакета в запрос.

```text
Обнови через Plugin Creator мой приватный плагин threads-mcp с ID <ID>
до версии <версия> из приложенного ZIP. Сначала проверь ID, имя,
приватность и наличие локального JAR. При несовпадении остановись.
Сохрани ID и приватность. Не создавай новый плагин и не вызывай Threads.
После обновления проверь версию, JAR, настройки MCP и список скиллов.
```

3. Полностью закройте Desktop и запустите снова. В **Settings → Plugins →
   threads-mcp** проверьте версию и скиллы. Если версия прежняя, не отправляйте
   ZIP повторно. Сначала сравните ID и версию в аккаунте и Desktop.
4. В новом локальном чате [проверьте доступ](#3-проверка). Для сборки с полем
   автора можно запросить `threads_get_thread` по ID своего поста и сверить
   `username`. Публиковать новый пост не нужно.

Откат через Plugin Creator не проверен. Команды ниже меняют только локальный каталог.

### Обновление локального каталога

Если переходите с установки через **New Plugin**, сначала отключите её
в Desktop и один раз [подключите локальный каталог](#подключите-плагин).
Проверьте источник `threads-mcp@threads-mcp-local`. Не включайте обе копии одновременно.

1. Сохраните текущий ZIP и контрольную сумму. В отдельной папке проверьте
   новый пакет командой `shasum -a 256 -c threads-mcp-0.8.0.zip.sha256`
   на macOS или `sha256sum -c threads-mcp-0.8.0.zip.sha256` на Linux.
   Укажите имя файла своей сборки. При ошибке остановитесь.
2. Закройте все сеансы с этим аккаунтом и остановите их процессы Java.
   Сохраните `~/.threads-mcp/` без изменений. Для совместимого хранилища v2
   в `config.properties` достаточно одной строки с `threads.user-id`.
3. Убедитесь, что `codex plugin marketplace list` показывает `threads-mcp-local`
   с путём `~/.local/share/threads-mcp-local`. Откройте в терминале папку
   с проверенным ZIP. Замените имя файла в блоке ниже на своё.
   Команда сохранит предыдущую папку плагина и выведет путь к ней.
   Метаданные каталога и другие плагины останутся на месте.

   ```bash
   bash <<'UPDATE'
   set -eu
   archive="threads-mcp-0.8.0.zip"
   root="$HOME/.local/share/threads-mcp-local"
   dest="$root/plugins/threads-mcp"
   test -f "$dest/plugin.json"
   stage=$(mktemp -d "$root/update.XXXXXXXX")
   unzip -q "$archive" -d "$stage/new"
   test -f "$stage/new/server/threads-mcp-spring-ai.jar"
   grep -Eq '"name"[[:space:]]*:[[:space:]]*"threads-mcp"' "$stage/new/plugin.json"
   echo "Backup: $stage/previous"
   mv "$dest" "$stage/previous"
   mv "$stage/new" "$dest" || { mv "$stage/previous" "$dest"; exit 1; }
   codex plugin add threads-mcp@threads-mcp-local
   UPDATE
   ```

4. [Проверьте доступ](#3-проверка) в новом локальном сеансе. В Codex CLI 0.180.0
   повторный `add` обновил и две разные сборки с одинаковой версией.
   Если установка не удалась, остановите сеансы и повторите шаги 1–3 с прежним
   проверенным ZIP. Перед возвратом к v0.4.0 удалите из `config.properties`
   обе строки `threads.publish-enabled` и `threads.reply-enabled`, даже если
   значение равно `false`. Сохраните ID и журнал. Не заменяйте обновлённый
   токен старой копией. Проверьте [совместимость хранилища](shared-stdio.md#переход-и-откат).

Чтобы подтвердить продление, локально сравните поля `generation`, `phase` и
`expiresAt` до и после обновления. Поколение должно вырасти, фаза перейти
в `READY`, а срок действия получить подтверждённое значение. После этого
проверьте доступ после перезапуска. Не выводите весь файл и не меняйте даты
для принудительного продления.

## Разрешения на публикацию в Desktop

ZIP v0.8.0 использует
то же имя `threads-mcp` и те же локальные файлы. Отключите дублирующие
подключения. **Разрешения из preview сохраняются.** Оставьте ID пользователя
в `~/.threads-mcp/config.properties`. Укажите каждый параметр только один раз
и перезапустите локальный сервер.

| Инструменты | `threads.publish-enabled` | `threads.reply-enabled` |
|---|---|---|
| 8 для чтения по умолчанию | false | false |
| 9 с публикацией постов | true | false |
| 10 с постами и ответами | true | true |

Чтобы вернуться к чтению, удалите оба параметра или задайте обоим `false`.
Для ответов требуется разрешение на посты. Проверьте [права токена](meta-setup.md).
Для безопасной проверки попросите «Используй `$threads-mcp:publish-to-threads`.
Подготовь черновик приветствия без вызова инструментов и публикации».

Перед отправкой проверьте аккаунт, адресата и точный текст в чате. После
согласия в чате выбор **Yes + Accept** в форме MCP может сразу отправить текст.
Для отказа нажмите **Deny**. Без поддержки формы сервер блокирует запись.
Если результат неизвестен, проверьте аккаунт и обсуждение. Не повторяйте
запрос автоматически. HTTP остаётся доступным только для чтения.
