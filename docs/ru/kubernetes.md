# Threads MCP в Minikube

[English](../en/kubernetes.md) · [План и результаты](../development/v0.18.0-plan.md) · [ADR 017](../development/adr/017-kubernetes-deployment.md)

Одна реплика предоставляет восемь инструментов чтения. Внутренний Service
типа ClusterIP передаёт TLS с порта 443 на nginx в том же Pod на порту 8443.
К Java на `127.0.0.1:8080` идут только discovery и `/mcp`. В базовой
конфигурации нет Ingress, NodePort, сборщика метрик и тестовых ключей.

## Helm

Используйте Helm 3 в отдельном пространстве имён без установки через kubectl. Чарт 0.19.0 фиксирует HTTP-образ 0.17.1 по digest.

`ghcr.io/letenkov/threads-mcp:0.17.1@sha256:5fee7354bd383f9582e2e8962b97a841c163b1601e2ce561535141d9f1b6f352`

Проверьте контекст kubectl. Создайте пространство имён `threads-lab` и оба [необходимых Secret](../../deploy/helm/threads-mcp/README.md#configuration) в нём. Скопируйте [values.yaml](../../deploy/helm/threads-mcp/values.yaml) в `lab.yaml`. Замените домен, issuer, URL ключей JWKS, subject и имена Secret. Не передавайте ключи и токены в параметрах Helm. Скачайте архив без авторизации и сверьте контрольную сумму перед установкой.

```bash
helm pull oci://ghcr.io/letenkov/charts/threads-mcp --version 0.19.0
echo "4b0cbb61b92552c6767dc18f443b08e1681c9943271e556fc06d2c2c94bfb427  threads-mcp-0.19.0.tgz" | shasum -a 256 -c -
```

Устанавливайте только после успешной проверки.

```bash
helm install threads-mcp ./threads-mcp-0.19.0.tgz -n threads-lab -f lab.yaml --wait
helm status threads-mcp -n threads-lab
```

Для ротации создайте новый Secret, измените его имя в `lab.yaml` и сохраните предыдущий Secret для отката. При перезапуске единственного Pod будет перерыв в работе.

```bash
helm upgrade threads-mcp ./threads-mcp-0.19.0.tgz -n threads-lab -f lab.yaml --wait
helm history threads-mcp -n threads-lab
```

Для возврата к начальной конфигурации убедитесь по истории, что вам нужна ревизия 1.

```bash
helm rollback threads-mcp 1 -n threads-lab --wait
```

Чтобы удалить релиз, выполните `helm uninstall threads-mcp -n threads-lab --wait`. Внешние Secret останутся. [Результаты испытаний](../development/v0.19.0-plan.md).

## Проверка на синтетических данных

Нужны Docker Desktop, Minikube, kubectl с Kustomize, Python 3.10+,
Node.js 20+, JDK 21 с keytool и OpenSSL 3. Используйте доверенную рабочую
копию и отдельный пустой стенд. Для загрузки образов нужен доступ к реестрам.
Проверка оповещений занимает несколько минут.

В отдельной оболочке из корня проекта один раз создайте профиль.
Предварительно проверьте, что имя и путь kubeconfig свободны. Для готового
стенда пропустите `minikube start`.

```bash
export KUBECONFIG="$HOME/.kube/threads-mcp-lab.config"
minikube start -p threads-mcp-lab --driver=docker --cpus=2 --memory=4096 \
  --cni=calico --keep-context --wait=all --wait-timeout=8m
kubectl --context threads-mcp-lab get nodes
# macOS с OpenSSL из Homebrew
export OPENSSL="$(brew --prefix openssl@3)/bin/openssl"
python3 -Bu deploy/kubernetes/lab/verify.py
```

Для проверки локального чарта установите Helm 3 и замените последнюю команду Python
на `python3 -Bu deploy/kubernetes/lab/verify_helm.py`. [Сценарий Helm](../../deploy/kubernetes/lab/verify_helm.py)
собирает архив, выполняет `helm install`, перезапускает Deployment и через
`helm upgrade` меняет ссылку на Secret настроек и ключ метрик. После проверки
ревизии 2 сценарий восстанавливает ревизию 1 как ревизию 3, проверяет
восстановление мониторинга и выполняет `helm uninstall`. Временный обработчик
манифестов добавляет настройки тестового API и сборщика метрик только на стенде.
Образ остаётся прежним. Установку из OCI-реестра проверяем отдельно.

В Linux достаточно `openssl` из PATH, строку с Homebrew пропустите.
[Скрипт](../../deploy/kubernetes/lab/run.py) использует только указанные выше kubeconfig и контекст.
Он создаёт временный namespace `threads-check-…`, сертификаты, JWT и ключи
метрик. До запуска MCP проверяет доступность HTTPS-фикстуры, затем таймаут
после применения NetworkPolicy. Серверу разрешён исходящий трафик только
к фикстуре и приёмнику метрик с mTLS. Подмена имён Graph и JWKS, а также
доверие к тестовому CA действуют только в тестовой конфигурации.
Не переносите их в обычную установку. Реальные токены не нужны.

[Проверки](../../deploy/kubernetes/lab/verify.py) выполняются при установке, перезапуске,
обновлении конфигурации со сменой ключа метрик и откате. Образ остаётся
одним и тем же. Ожидается одна готовая реплика, три успешные пробы Java,
discovery 200, отказ 404 для внешнего маршрута метрик. Без JWT или с чужой
аудиторией ожидается 401, с другим владельцем или правами — 403.
Отказы не должны добавлять строки в журнал Graph. После авторизации
проверяются восемь инструментов и чтение одного тестового профиля.
Перерыв оценивается по периодическим запросам discovery.

Prometheus Agent читает метрики через loopback и отправляет их по mTLS
в отдельный Pod. В нём Prometheus и Grafana слушают loopback. Проверяем
свежую точку `up=1` и выполнение 21 запроса на 18 панелях. Части запросов
нужно накопить историю. При неверном ключе ожидается `up=0`, при удалении Pod
приложения — отсутствие ряда. Для стенда окно поиска последней точки сокращено
до 30 секунд. В обоих случаях ждём срабатывания `ThreadsScrapeUnavailable`
и снятия после восстановления. В новом процессе дополнительно проверяем
ошибку инструмента при ответе 503 от фикстуры Graph.

При выходе скрипт запускает удаление своего namespace. При прерывании
сверьте имя с напечатанным при запуске и задайте его в TEST_NAMESPACE.

```bash
kubectl --context threads-mcp-lab get namespaces
# Только если тестовый namespace остался и его удаление не началось
kubectl --context threads-mcp-lab delete namespace "$TEST_NAMESPACE"
minikube stop -p threads-mcp-lab
```

## Отдельная установка базовых манифестов

В частной копии заполните issuer, JWKS, resource, subject и имя узла для
пробы в [http.env](../../deploy/kubernetes/http.env). Согласуйте [server_name nginx](../../deploy/kubernetes/nginx.conf),
SAN сертификата, имя сервера у клиента и URL ресурса. Настройте внутренний
DNS для Service. См. [настройки HTTP](http-deployment.md).
Выберите контекст CTX и новый namespace NS. В каталоге PRIVATE вне Git
подготовьте файл с `threads.api.access-token` и `threads.api.expected-user-id`,
цепочку сертификатов, закрытый ключ и публичный CA для пробы.
Не сохраняйте созданные Secret в репозитории.

```bash
kubectl --context "$CTX" -n "$NS" create secret generic threads-settings \
  --from-file=http.properties="$PRIVATE/http.properties"
kubectl --context "$CTX" -n "$NS" create secret generic threads-tls \
  --from-file=fullchain.pem="$PRIVATE/fullchain.pem" --from-file=privkey.pem="$PRIVATE/privkey.pem" \
  --from-file=ca.pem="$PRIVATE/ca.pem"
kubectl --context "$CTX" -n "$NS" apply -k deploy/kubernetes
kubectl --context "$CTX" -n "$NS" rollout status deployment/threads-mcp
```

При обновлении `Recreate` останавливает старый Pod до запуска нового.
В этот период сервис недоступен. Сессии, квоты и счётчики циклов в памяти
сбрасываются. После изменения содержимого Secret перезапустите Pod.
Откат Deployment восстанавливает только шаблон Pod. Храните предыдущие
ConfigMap и версии Secret. Для удаления используйте
`kubectl --context "$CTX" -n "$NS" delete -k deploy/kubernetes`
с теми же входными файлами. Отдельно удалите только свои Secret и устаревшие
ConfigMap. Отказоустойчивость, работу с реальным API Meta и предельную
нагрузку этот тест не проверяет.

## Ручная проверка жизненного цикла

Только для одноразовой базовой установки. Сохраните номер исходной ревизии.
Вручную меняем лимит CPU Java на том же образе. После каждого действия
дождитесь готовности и проверьте историю ревизий. В автоматическом сценарии
обновление проверяется сменой ключей метрик.

```bash
labctl() { kubectl --context "$CTX" -n "$NS" "$@"; }
check_rollout() {
  labctl rollout status deployment/threads-mcp --timeout=120s &&
  labctl get pods -l app=threads-mcp &&
  labctl rollout history deployment/threads-mcp
}
check_rollout
revision=$(labctl get deployment threads-mcp -o jsonpath='{.metadata.annotations.deployment\.kubernetes\.io/revision}')
labctl rollout restart deployment/threads-mcp && check_rollout
labctl set resources deployment/threads-mcp -c mcp --limits=cpu=900m && check_rollout
labctl rollout undo deployment/threads-mcp --to-revision="$revision" && check_rollout
```

После каждой операции ожидается один Pod в состоянии Running с готовностью 2/2.
При ошибке остановитесь. После отката лимит CPU должен вернуться к одному ядру.
