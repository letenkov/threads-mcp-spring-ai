# Видео из черновика Facebook Page в контейнер Threads

Изолированный эксперимент. Нет публикации в Threads, удаления или загрузки
произвольных файлов. Нужны Python 3.9+, ffmpeg с libx264 и ffprobe в PATH.
Используются вспомогательные функции соседнего эксперимента facebook-photo.

Из корня проекта без сети

```sh
python3 -B examples/experiments/facebook-video/video_probe.py
python3 -B -m unittest discover -s examples/experiments/facebook-video
```

Скрипт каждый раз генерирует [тестовый ролик](sample.mp4) без звука
(6 секунд, MP4, H.264, 640×360, 30 кадров/с). Фиолетовый и мятный цвета меняются
местами каждую секунду. В личной папке ~/threads-video-… остаётся original.mp4.

## Вертикальный ролик с AAC

Флаг `--vertical` выбирает [второй образец](vertical.mp4). В нём фиолетовая
и мятная половины меняются местами каждую секунду. Звук — тихий тестовый
тон 440 Гц с плавным началом и концом. Формат MP4, 720×1280, H.264, 30 кадров/с,
15 секунд, AAC 48 кГц, моно, целевой битрейт звука 128 кбит/с.
Без флага используется прежний горизонтальный ролик без звука.

```sh
python3 -B examples/experiments/facebook-video/video_probe.py --vertical
python3 -B examples/experiments/facebook-video/video_probe.py --vertical --page PAGE_ID --container USERNAME
```

Первая команда работает без сети. Вторая создаёт новый черновик только после
UPLOAD. Если после обработки появился список монтажа, скрипт выводит
MP4_EDIT_LIST_PRESENT. При потере звука или несовпадении других параметров
проверка также останавливается до CREATE. Не повторяйте загрузку при ошибке.

## Проверка с Meta

Только с разрешения владельца. Подставьте числовой ID страницы и имя Threads без @.

```sh
python3 -B examples/experiments/facebook-video/video_probe.py --page PAGE_ID --container USERNAME
```

1. READ разрешает прочитать приватный ~/.threads-mcp/token.json и проверить
   оба аккаунта. Токен Facebook Page введите в скрытом запросе терминала.
2. UPLOAD разрешает один запрос к [Page Videos](https://developers.facebook.com/docs/graph-api/reference/page/videos/)
   с published=false, unpublished_content_type=DRAFT и no_story=true. Черновик
   может остаться на странице. Автоудаление через сутки не предполагается.
   ID сохраняется в video-id.txt для сверки. Если Meta отклоняет запрос,
   скрипт не меняет режим на публикацию.
3. До 24 запросов чтения [Video.source](https://developers.facebook.com/docs/graph-api/reference/video/)
   с интервалом 5 секунд. Скачивание только с поддомена fbcdn.net по HTTPS
   без токена и редиректов. Ссылка не выводится. Предел файла 2 МиБ.
   Проверяются H.264, пропорции, длительность, частота кадров и цвета
   в одном кадре каждую секунду. Для вертикального видео дополнительно
   проверяются наличие AAC, частота дискретизации, каналы и длительность. SAMPLE_MATCH не гарантирует совпадения всех кадров.
   Проверенная копия сохраняется в facebook.mp4. Потоковое чтение может
   не поддержать некоторые варианты MP4 после перекодирования.
4. CREATE разрешает передать подписанную ссылку в поле video_url для одного
   [контейнера VIDEO](https://developers.facebook.com/documentation/threads/posts).
   Скрипт сохраняет ID в container-id.txt и проверяет статус до 24 раз с
   интервалом 5 секунд. CONTAINER_FINISHED означает готовность контейнера.

При DRAFT_SOURCE_UNAVAILABLE или DRAFT_CDN_FAILED черновик уже создан.
При VIDEO_MISMATCH проверка не пройдена. При тайм-ауте записи результат
может быть неизвестен. Не перезапускайте скрипт вслепую. Каждый новый
UPLOAD создаёт отдельную загрузку. Сообщайте только код и строки SAMPLE_MATCH.

## Диагностика созданного контейнера

Вместо повторной загрузки укажите имя папки из вывода скрипта без пути.

```sh
python3 -B examples/experiments/facebook-video/video_probe.py --status threads-video-XXXXXXXX
```

READ разрешает один GET с локальным токеном Threads. Скрипт берёт ID
из container-id.txt и запрашивает [status и error_message](https://developers.facebook.com/documentation/threads/troubleshooting).
THREADS_REASON UNKNOWN означает, что Meta не уточнила причину ошибки.
Для ERROR выводится распознанный код или состояние поля error_message.
MISSING означает отсутствие поля, EMPTY — null или пустую строку,
NON_TEXT — другой тип данных, FILTERED — скрытый текст. Метки вроде DOWNLOAD, PROCESSING и FORMAT указывают лишь на слова в скрытом
сообщении. Для некоторых ошибок выводятся числовые коды и подкоды. Отсутствие
меток не исключает ни одну из причин. Токен Facebook не нужен.
Если контейнер истёк, первоначальная причина может быть недоступна.

MP4_EDIT_LIST_PRESENT предупреждает о наличии списка монтажа, который
[требования Threads](https://developers.facebook.com/documentation/threads/posts#media-specifications)
исключают. Это отдельная проверка от SAMPLE_MATCH. Само предупреждение
не доказывает причину ошибки. При наличии списка в копии Facebook скрипт вернёт DRAFT_EDIT_LIST_UNSUPPORTED до CREATE.

## Проверка существующего вертикального черновика с Edit List

Только для эксперимента с сохранённой копией. Обычная проверка продолжает
останавливаться при наличии списка монтажа. Укажите имя папки из предыдущего
запуска без пути. Не убирайте флаг `--test-existing-edit-list` из этой команды,
иначе будет запущен сценарий новой загрузки.

```sh
python3 -B examples/experiments/facebook-video/video_probe.py --vertical --page PAGE_ID --container USERNAME --test-existing-edit-list threads-video-XXXXXXXX
```

Скрипт проверяет original.mp4, facebook.mp4 и video-id.txt. После READ и
скрытого ввода токена страницы он сверяет аккаунты, ID и владельца видео,
получает новую ссылку source и сравнивает байты с сохранённой копией.
DRAFT_OWNER_UNVERIFIED или DRAFT_BYTES_CHANGED останавливают тест.
При DRAFT_EXACT_MATCH можно отдельно подтвердить CREATE, чтобы передать
ссылку в один контейнер VIDEO без подписи. Запросов UPLOAD, удаления
черновика и публикации нет.

Перед созданием скрипт резервирует попытку в create-attempt.txt. Повторный
запуск с тем же каталогом после попытки заблокирован. Не удаляйте этот файл.
Если есть container-id.txt, проверяйте только через --status. Успех покажет,
что Threads смог обработать конкретный файл. Ошибка без точной причины
не докажет, что дело в Edit List.
