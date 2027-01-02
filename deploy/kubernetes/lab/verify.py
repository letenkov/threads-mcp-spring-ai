"""Functional and lifecycle assertions for the dedicated Minikube lab."""
import json
from pathlib import Path
import time
from urllib.parse import urlencode

from run import APP, MON, check, execute, k, ready


def query(url):
    return json.loads(execute('observer', 'fixture', 'curl', '-fsS', '--max-time', '5', url))


def graph():
    return k('logs', 'observer', '-c', 'fixture').splitlines()


def request(ip, path, status, token=None, body=None, session=None):
    config = ''
    if token:
        config += 'header = "Authorization: Bearer ' + Path(token).read_text() + '"\n'
    if body:
        config += 'data = ' + json.dumps(json.dumps(dict(jsonrpc='2.0', **body))) + '\n'
    if session:
        config += 'header = ' + json.dumps('Mcp-Session-Id: ' + session) + '\n'
    response = execute('client', 'curl', 'curl', '-sS', '-i', '--max-time', '12',
                       '--resolve', 'mcp.example.org:443:' + ip, '--cacert', '/ca/ca.pem',
                       '-H', 'Content-Type: application/json', '-H', 'Accept: application/json, text/event-stream',
                       '-H', 'MCP-Protocol-Version: 2025-11-25', '-K', '-', 'https://mcp.example.org' + path,
                       data=config)
    headers, _, payload = response.partition('\n\n')
    code = int(headers.split()[1])
    check(code == status, f'{path} {token} expected {status}, got {code}')
    if code != 200:
        return
    if path != '/mcp':
        return json.loads(payload)
    if 'data:' in payload:
        payload = next(s[5:] for s in payload.splitlines() if s.startswith('data:'))
    result = json.loads(payload)['result']
    if body['method'] == 'initialize':
        return next(s.split(':', 1)[1].strip() for s in headers.splitlines() if s.lower().startswith('mcp-session-id:'))
    return result


def smoke(ip, offline=False):
    doc = request(ip, '/.well-known/oauth-protected-resource/mcp', 200)
    check(doc['resource'] == 'https://mcp.example.org/mcp', 'resource')
    request(ip, '/internal/metrics', 404)
    init = dict(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities={},
                                                      clientInfo=dict(name='lab', version='1')))
    before = graph()
    for token, status in [(None, 401), ('audience', 401), ('owner', 403), ('scope', 403)]:
        request(ip, '/mcp', status, token, init)
    check(graph() == before, 'rejected call reached Graph')
    session = request(ip, '/mcp', 200, 'valid', init)
    request(ip, '/mcp', 202, 'valid', dict(method='notifications/initialized'), session)
    tools = request(ip, '/mcp', 200, 'valid', dict(id=2, method='tools/list', params={}), session)['tools']
    check({t['name'] for t in tools} == {'threads_get_' + n for n in
          ('profile', 'threads', 'thread', 'replies', 'conversation', 'mentions', 'insights')} |
          {'threads_search_posts'}, 'read-only catalog ' + str(len(tools)))
    call = dict(id=3, method='tools/call', params=dict(name='threads_get_profile', arguments={}))
    result = request(ip, '/mcp', 200, 'valid', call, session)
    rows = graph()[len(before):]
    if offline:
        check(result.get('isError') and rows and set(rows) == {'graph 503'}, 'fixture failure')
    else:
        check(not result.get('isError'), 'tool returned error')
        profile = result.get('structuredContent') or json.loads(result['content'][0]['text'])
        check(profile.get('username') == 'fixture' and profile.get('id') == '42', 'fixture profile')
        check(rows == ['graph 200'], 'Graph call count ' + str(len(rows)))
    print('PASS TLS discovery, protected routes, JWT, 8 tools, Graph', rows)


PROM = 'http://127.0.0.1:9090/api/v1/'
GRAFANA = 'http://127.0.0.1:3000/api/'


def wait_for(predicate, label, timeout=120):
    start = time.monotonic()
    while time.monotonic() - start < timeout:
        if predicate():
            print(f'PASS {label} after {time.monotonic() - start:.1f}s')
            return
        time.sleep(2)
    raise RuntimeError(label)


def up():
    rows = query(PROM + 'query?query=up')['data']['result']
    return [row['value'][1] for row in rows]


def alert():
    rules = query(PROM + 'rules')['data']['groups']
    return next(r['state'] for g in rules for r in g['rules'] if r['name'] == 'ThreadsScrapeUnavailable')


def dashboard():
    panels = query(GRAFANA + 'dashboards/uid/threads-mcp')['dashboard']['panels']
    expected = json.loads((MON / 'dashboards/threads.json').read_text())['panels']
    check([p['targets'] for p in panels] == [p['targets'] for p in expected], 'dashboard queries')
    count = populated = 0
    for panel in panels:
        for target in panel['targets']:
            result = query(GRAFANA + 'datasources/proxy/uid/threads/api/v1/query?' +
                           urlencode({'query': target['expr']}))
            check(result['status'] == 'success', panel['title'])
            count += 1
            populated += bool(result['data']['result'])
    print('PASS Grafana', len(panels), 'panels', count, 'queries', populated, 'nonempty')


def metrics(pod, key):
    mode = execute(pod, 'mcp', 'stat', '-c', '%u:%a:%h', '/keys/token')
    check(mode == '10001:400:1', 'private key file')
    for credential, expected in [(None, '401'), ('first', '200' if key == 'first' else '401'),
                                 ('second', '200' if key == 'second' else '401')]:
        header = '' if not credential else 'Authorization: Bearer ' + Path(credential).read_text() + '\n'
        result = execute(pod, 'proxy', 'curl', '-sS', '--max-time', '3', '-H', '@-', '-o', '/dev/null',
                         '-w', '%{http_code}', 'http://127.0.0.1:8080/internal/metrics', data=header)
        check(result == expected, 'metrics key ' + str(credential) + ' status ' + result)
    print('PASS metrics owner, mode, accepted and rejected keys')


def available(ip):
    result = execute('client', 'curl', 'sh', '-c',
                     'curl -s --max-time 1 --cacert /ca/ca.pem --resolve mcp.example.org:443:' + ip +
                     ' -o /dev/null -w "%{http_code}" https://mcp.example.org/.well-known/oauth-protected-resource/mcp'
                     ' || true')
    return result == '200'


def change(ip, name, *args):
    replace_pod(ip, name, lambda: k(*args))


def replace_pod(ip, name, action):
    old = ready()
    check(available(ip), 'initial availability')
    action()
    start = time.monotonic()
    first = None
    while time.monotonic() - start < 100:
        if not available(ip):
            if first is None:
                first = time.monotonic()
        elif first is not None:
            break
        time.sleep(0.3)
    else:
        raise RuntimeError('replacement timeout')
    downtime = time.monotonic() - first
    pod = ready()
    check(old != pod, 'pod not replaced')
    print(f'{name} discovery outage ~{downtime:.1f}s, {pod} Ready')


def patch(ip, name, source, collector):
    volumes = [dict(name='source', secret=dict(secretName=source)),
               dict(name='collector', secret=dict(secretName=collector))]
    spec = dict(spec=dict(template=dict(spec=dict(volumes=volumes))))
    change(ip, name, 'patch', 'deployment/' + APP, '--type=strategic', '-p', json.dumps(spec))


def stage(ip, key='first'):
    pod = ready()
    for probe in ('startup', 'ready', 'live'):
        execute(pod, 'mcp', '/bin/bash', '/checks/probe.sh', probe)
    metrics(pod, key)
    smoke(ip)
    after = time.time() - 1
    def fresh():
        data = query(PROM + 'query?' + urlencode({'query': 'timestamp(up)'}))['data']['result']
        return len(data) == 1 and float(data[0]['value'][1]) > after and up() == ['1']
    wait_for(fresh, 'fresh up=1', 50)
    dashboard()
    for name in ('mcp', 'agent', 'proxy', 'prepare'):
        logs = k('logs', pod, '-c', name)
        for file in ('first', 'second', 'owner', 'valid', 'scope', 'audience'):
            check(Path(file).read_text() not in logs, 'credential in logs')
        check(Path('http.properties').read_text().splitlines()[0].split('=')[1] not in logs, 'API token in logs')


def acceptance(ip):
    stage(ip)
    change(ip, 'restart', 'rollout', 'restart', 'deployment/' + APP)
    stage(ip)
    patch(ip, 'update', 'second', 'second')
    stage(ip, 'second')
    change(ip, 'rollback', 'rollout', 'undo', 'deployment/' + APP)
    stage(ip)
    check_recovery(ip)


def check_recovery(ip):
    wait_for(lambda: alert() == 'inactive', 'initial inactive')
    patch(ip, 'wrong key', 'first', 'second')
    wait_for(lambda: up() == ['0'], 'up=0')
    wait_for(lambda: alert() == 'firing', 'invalid credential firing')
    change(ip, 'restore key', 'rollout', 'undo', 'deployment/' + APP)
    wait_for(lambda: up() == ['1'] and alert() == 'inactive', 'key recovery')
    k('scale', 'deployment/' + APP, '--replicas=0')
    wait_for(lambda: up() == [], 'absent up')
    wait_for(lambda: alert() == 'firing', 'missing pod firing')
    execute('observer', 'fixture', 'touch', '/tmp/offline')
    k('scale', 'deployment/' + APP, '--replicas=1')
    ready()
    smoke(ip, offline=True)
    execute('observer', 'fixture', 'rm', '/tmp/offline')
    wait_for(lambda: up() == ['1'] and alert() == 'inactive', 'pod recovery')
    stage(ip)


if __name__ == '__main__':
    from run import main
    main(acceptance)
