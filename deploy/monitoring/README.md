# HTTP monitoring · Мониторинг HTTP

[Access model · Доступ](../../docs/development/adr/016-http-metrics.md) ·
[Local lab · Стенд](../../examples/experiments/metrics-mcp/README.md)

## Setup

This single-target example uses the Prometheus job `threads-lab` and Grafana
datasource UID `threads`. For another job or UID, adjust the selectors in
[rules](rules.yml) and [dashboard](dashboards/threads.json) before loading them.
Use the separate collector credential from the [HTTP guide](../../docs/en/streamable-http.md).
Keep the scrape route off the public proxy. The lab provisions the JSON via
[provider.yaml](provider.yaml). For an existing Grafana instance, import the JSON
and select the same datasource. Add the rules file to Prometheus `rule_files`.
Check the configuration before reloading. Notification routing is not included.

Verify a healthy target, run the two checks below and wait for a rule evaluation
before checking dashboards. When rolling back, remove this provider/dashboard,
rules and scrape job, reload monitoring, disable export, restart MCP and verify
normal discovery and denied collection. Revoke the lab key when retiring the stack.

## Установка

Все запросы рассчитаны на один экземпляр с job `threads-lab` и UID источника
`threads`. Для другого job или UID измените селекторы в правилах и JSON панели.
Выдайте сборщику отдельный ключ по [инструкции HTTP](../../docs/ru/streamable-http.md).
Путь сбора не открывайте в публичном прокси. Импортируйте JSON в Grafana
и добавьте rules.yml в `rule_files` Prometheus. В стенде это сделано автоматически.
Доставка уведомлений во внешние каналы настраивается отдельно.

При откате удалите панели, правила и задание сбора этого стенда. Перечитайте
конфигурацию, отключите экспорт, перезапустите MCP. Проверьте доступность discovery
и отказ доступа к метрикам. Отзовите ключ при выводе стенда из эксплуатации.

## Проверки · Checks

From the repository root / из корня проекта

~~~sh
docker run --rm --network none -v "$PWD/deploy/monitoring:/rules:ro" -w /rules \
  --entrypoint /bin/promtool \
  prom/prometheus:v3.5.0@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996 \
  test rules rules.test.yml
cd examples/experiments/metrics-mcp
python3 -B check.py
python3 -B check-dashboard.py
~~~

Allow at least 30 seconds for the first rule evaluation.
Дождитесь первого расчёта правил, до 30 секунд. Панель p95 требует событий.
Пустая панель срока токена ожидаема без управляемого токена с известным сроком.

| Alert | Condition · Условие |
|---|---|
| ThreadsScrapeUnavailable | Down or absent for 1 min · Сбор недоступен или источник отсутствует минуту |
| ThreadsUpstreamFailures | Estimated increase ≥3 in 5 min sustained for 1 min · Прирост ошибок API, сети и тайм-аутов за 5 минут держится на уровне 3 или выше минуту |
| ThreadsRateLimited | External limit in 5 min · Внешний лимит за 5 минут, без локальной квоты |

These thresholds are lab defaults. Пороги выбраны для стенда и требуют настройки под нагрузку.
