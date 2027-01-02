# Threads metrics lab · Два MCP-клиента для мониторинга

Локальный эксперимент на macOS с Docker Compose, Python 3 и JAR из ветки
с экспортом метрик (#219). Не использовать для рабочих данных. Сборка v0.16.0
без изменений #219 для этого стенда не подходит.

- [Prometheus MCP 1.6.2](https://github.com/pab1it0/prometheus-mcp-server/tree/v1.6.2)
  читает выделенный Prometheus через `execute_query`.
- [Grafana MCP 2.10.0](https://github.com/grafana/mcp-grafana/tree/v2.10.0)
  обращается к тому же источнику через `query_prometheus` с UID `threads`.
  Включена только группа Prometheus, операции записи и телеметрия отключены.

## Запуск

В корне репозитория выполните следующие команды. Для другого JAR перед запуском
задайте `LAB_JAR` с абсолютным путём к файлу.

~~~sh
./mvnw -B --no-transfer-progress clean verify
cd examples/experiments/metrics-mcp
docker compose --profile agent pull
docker compose up -d
docker compose exec -T prometheus wget -qO- 'http://127.0.0.1:9090/api/v1/query?query=up'
~~~

Дождитесь `up=1` для `threads-lab`, затем запустите `python3 -B check.py`.
Проверка создаёт один запрос без авторизации к локальному `/mcp`, ожидает 401
и прирост счётчика на единицу. Затем по STDIO проверяет оба каталога инструментов
и сравнивает ряд и значение. Не запускайте несколько проверок одновременно.

## Подключение агента

В [примере JSON](client.example.json) замените оба пути на абсолютный путь
к этому compose.yaml. Добавьте две записи в существующий раздел mcpServers
клиента с поддержкой STDIO. Если Docker отсутствует в PATH клиента, укажите
полный путь к исполняемому файлу. Не предоставляйте агенту доступ к Docker API.

Примеры отдельных запросов после запуска проверки

> Используй только threads-lab-prometheus. Вызови execute_query один раз с запросом
> `threads_mcp_http_requests_total{job="threads-lab",result="4xx"}`. Верни значение.

> Используй только threads-lab-grafana. Вызови query_prometheus один раз для
> datasourceUid threads, queryType instant и выражения
> `threads_mcp_http_requests_total{job="threads-lab",result="4xx"}`. Верни значение.

## Ограничения и остановка

Сеть Docker внутренняя, порты хоста не публикуются. Prometheus собирает данные
с loopback сервиса каждые 5 секунд. Тестовые процессы JAR и Prometheus работают
под UID 65534 и читают общий случайный ключ из отдельного тома. MCP-клиенты
этот том не получают. Здесь разрешены анонимное чтение Grafana с ролью Viewer
и прямое чтение Prometheus внутри сети. Не подключайте к ней другие сервисы.
Стенд не проверяет производственную ротацию ключей, панели или оповещения.
Время хранения данных — один час. Для удаления только тестовых данных и ключа
остановите клиентов и из этой папки выполните `docker compose down -v`.

## Проверка образа с собственным ENTRYPOINT

Из корня репозитория после сборки JAR выполните в отдельной оболочке
с Docker Compose 2.24.4 или новее. Используется отдельный проект стенда.
Первая команда запуска проверяет режим без экспорта. Дождитесь доступного
discovery и HTTP 401 при сборе. Вторая включает экспорт.

~~~sh
docker build --network none --iidfile target/metrics-lab.id -f deploy/http/Dockerfile .
export LAB_IMAGE=$(cat target/metrics-lab.id)
cd examples/experiments/metrics-mcp
export COMPOSE_PROJECT_NAME=threads-accept-220
export COMPOSE_FILE=compose.yaml:image.yaml
LAB_EXPORT=false docker compose up -d
docker compose exec -T prometheus wget -qO- http://127.0.0.1:8080/.well-known/oauth-protected-resource/mcp
docker compose exec -T prometheus wget -qO- http://localhost:9090/api/v1/targets
docker compose up -d --force-recreate mcp prometheus
~~~

После успешного сбора и первого расчёта правил выполните `python3 -B check.py`
и `python3 -B check-dashboard.py`. [Панели и проверка оповещений](../../../deploy/monitoring/README.md).
В этом варианте сервер читает отдельную копию ключа с UID 10001, сборщик — с UID 65534.
Для удаления временного стенда в этой же оболочке выполните `docker compose down -v`.
