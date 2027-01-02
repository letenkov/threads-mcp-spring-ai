"""Disposable, synthetic Minikube check. Run from a trusted checkout only."""
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
import time


LAB = Path(__file__).resolve().parent
BASE = LAB.parent
MON = BASE.parent / 'monitoring'
ROOT = BASE.parents[1]
EXAMPLE = ROOT / 'examples/experiments/metrics-mcp'
PROFILE = 'threads-mcp-lab'
NS = 'threads-check-' + secrets.token_hex(4)
K = ['kubectl', '--kubeconfig', str(Path.home() / '.kube/threads-mcp-lab.config'),
     '--context', PROFILE, '-n', NS, '--request-timeout=100s']
NGINX = 'docker.io/library/nginx@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce'
PROM = 'docker.io/prom/prometheus@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996'
GRAFANA = 'docker.io/grafana/grafana@sha256:6ac590e7cabc2fbe8d7b8fc1ce9c9f0582177b334e0df9c927ebd9670469440f'
MCP = next(line.split()[1] for line in (BASE / 'deployment.yaml').read_text().splitlines()
           if 'image: ghcr.io/letenkov/threads-mcp:' in line)
APP = 'threads-mcp'


def check(ok, label):
    if not ok:
        raise RuntimeError(label)


def run(*cmd, data=None, timeout=110):
    result = subprocess.run(cmd, input=data, capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        # Never echo command input, server responses, tokens or configuration bodies.
        raise RuntimeError(f'{cmd[0]} {cmd[len(K)] if cmd[0] == "kubectl" else ""} failed ({result.returncode})')
    return result.stdout.strip()


def k(*args, **kw):
    return run(*K, *args, **kw)


def create(kind, name, spec, labels=None, api='v1'):
    obj = dict(apiVersion=api, kind=kind, metadata=dict(name=name, labels=labels or {}), spec=spec)
    k('create', '-f', '-', data=json.dumps(obj))


def files(kind, name, *paths):
    k('create', *kind.split(), name, *['--from-file=' + str(p) for p in paths])


def certs():
    ssl = os.getenv('OPENSSL', 'openssl')
    run(ssl, 'req', '-new', '-x509', '-nodes', '-newkey', 'rsa:2048', '-days', '1',
        '-subj', '/CN=DisposableLab', '-keyout', 'ca.key', '-out', 'ca.pem',
        '-addext', 'basicConstraints=critical,CA:TRUE')
    for name, usage in [('proxy', 'subjectAltName=DNS:mcp.example.org'),
                        ('fixture', 'subjectAltName=DNS:graph.threads.net,DNS:issuer.example.org,DNS:observer.test'),
                        ('agent', 'extendedKeyUsage=clientAuth')]:
        Path('extensions').write_text('basicConstraints=CA:FALSE\n' + usage + '\n')
        run(ssl, 'req', '-new', '-nodes', '-newkey', 'rsa:2048', '-subj', '/CN=' + name,
            '-keyout', name + '.key', '-out', 'csr')
        run(ssl, 'x509', '-req', '-in', 'csr', '-CA', 'ca.pem', '-CAkey', 'ca.key',
            '-CAcreateserial', '-days', '1', '-extfile', 'extensions', '-out', name + '.pem')
    run('keytool', '-importcert', '-noprompt', '-keystore', 'trust.jks', '-storetype', 'JKS',
        '-storepass', 'changeit', '-file', 'ca.pem')
    run('node', str(LAB / 'tokens.mjs'))


def container(name, image, uid, mounts, args, memory='128Mi'):
    security = dict(runAsUser=uid, runAsGroup=uid, allowPrivilegeEscalation=False,
                    readOnlyRootFilesystem=True, capabilities=dict(drop=['ALL']))
    volumes = [dict(name=v, mountPath=p, readOnly=v not in ('tmp', 'storage', 'data', 'wal'))
               for v, p in mounts.items()]
    return dict(name=name, image=image, imagePullPolicy='IfNotPresent', securityContext=security,
                resources=dict(requests=dict(cpu='20m', memory='32Mi'), limits=dict(cpu='500m', memory=memory)),
                volumeMounts=volumes, args=args)


def volume(name, kind='emptyDir', ref=None):
    value = {'sizeLimit': '256Mi'}
    if kind == 'secret':
        value = dict(secretName=ref, defaultMode=0o440)
    if kind == 'configMap':
        value = dict(name=ref)
    return {'name': name, kind: value}


def pod(name, containers, volumes):
    security = dict(runAsNonRoot=True, fsGroup=10001, seccompProfile=dict(type='RuntimeDefault'))
    create('Pod', name, dict(automountServiceAccountToken=False, securityContext=security,
                             containers=containers, volumes=volumes), dict(app=name))


def observer():
    Path('receiver.yml').write_text('rule_files: [/config/rules.yml]\n')
    Path('source.yaml').write_text((EXAMPLE / 'datasource.yaml').read_text().replace('mcp:9090', '127.0.0.1:9090'))
    files('secret generic', 'fixture', 'fixture.pem', 'fixture.key', 'ca.pem')
    files('configmap', 'observer', 'receiver.yml', 'jwks.json', LAB / 'fixture.conf',
          MON / 'rules.yml', ROOT / 'src/test/resources/fixtures/profile.json')
    files('configmap', 'provider', MON / 'provider.yaml')
    files('configmap', 'dashboard', MON / 'dashboards/threads.json')
    files('configmap', 'source', 'source.yaml')
    web = container('fixture', NGINX, 101, dict(config='/config', keys='/keys', tmp='/tmp'),
                    ['-c', '/config/fixture.conf', '-g', 'daemon off;'])
    web['command'] = ['nginx']
    receiver = container('receiver', PROM, 65534, dict(config='/config', storage='/prometheus'),
                         ['--config.file=/config/receiver.yml', '--storage.tsdb.path=/prometheus',
                          '--web.listen-address=127.0.0.1:9090', '--web.enable-remote-write-receiver',
                          '--query.lookback-delta=30s'], '384Mi')
    grafana = container('grafana', GRAFANA, 472,
                        dict(data='/var/lib/grafana', dashboard='/etc/threads/dashboards',
                             source='/etc/grafana/provisioning/datasources',
                             provider='/etc/grafana/provisioning/dashboards'), [], '384Mi')
    grafana['env'] = [dict(name='GF_' + key, value=value) for key, value in {
        'SERVER_HTTP_ADDR': '127.0.0.1', 'AUTH_ANONYMOUS_ENABLED': 'true',
        'AUTH_ANONYMOUS_ORG_ROLE': 'Viewer', 'SECURITY_DISABLE_INITIAL_ADMIN_CREATION': 'true',
        'ANALYTICS_REPORTING_ENABLED': 'false', 'ANALYTICS_CHECK_FOR_UPDATES': 'false',
        'PLUGINS_PREINSTALL_DISABLED': 'true'}.items()]
    pod('observer', [web, receiver, grafana],
        [volume('config', 'configMap', 'observer'), volume('keys', 'secret', 'fixture'),
         *[volume(x, 'configMap', x) for x in ('source', 'provider', 'dashboard')],
         *[volume(x) for x in ('storage', 'data', 'tmp')]])
    create('Service', 'observer', dict(selector=dict(app='observer'), ports=[
        dict(name='fixture', port=443, targetPort=8443), dict(name='write', port=9443, targetPort=9443)]))
    k('wait', '--for=condition=Ready', 'pod/observer', '--timeout=90s')
    return k('get', 'service/observer', '-o', 'jsonpath={.spec.clusterIP}')


def policy(name, selector, **rules):
    create('NetworkPolicy', name, dict(podSelector=dict(matchLabels=selector),
           policyTypes=[x.capitalize() for x in rules], **rules), api='networking.k8s.io/v1')


def peer(app):
    return dict(podSelector=dict(matchLabels=dict(app=app)))


def execute(pod_name, name, *args, data=None):
    return k('exec', '-i', pod_name, '-c', name, '--', *args, data=data or '')


def isolation(ip):
    client = container('curl', NGINX, 101, dict(ca='/ca'), ['1800'])
    client['command'] = ['sleep']
    files('configmap', 'ca', 'ca.pem')
    pod('client', [client], [volume('ca', 'configMap', 'ca')])
    k('wait', '--for=condition=Ready', 'pod/client', '--timeout=60s')
    def probe():
        return execute('client', 'curl', 'sh', '-c',
                       'curl --cacert /ca/ca.pem --resolve issuer.example.org:443:' + ip +
                       ' -fs --max-time 2 https://issuer.example.org/keys >/dev/null; echo $?')
    check(probe() == '0', 'baseline')
    policy('client', dict(app='client'), egress=[dict(to=[peer(APP)], ports=[dict(port=8443)])])
    time.sleep(2)
    check(probe() == '28', 'network isolation required')
    policy('observer-ingress', dict(app='observer'), ingress=[{'from': [peer(APP)],
           'ports': [dict(port=8443), dict(port=9443)]}])
    policy('server', dict(app=APP), egress=[dict(to=[peer('observer')],
           ports=[dict(port=8443), dict(port=9443)])])
    print('PASS HTTPS baseline then egress timeout before MCP startup')


def deploy(ip, install):
    Path('http.properties').write_text('threads.api.access-token=' + secrets.token_urlsafe(32) +
                                      '\nthreads.api.expected-user-id=42\nthreads.metrics.enabled=true\n'
                                      'threads.metrics.token-file=/keys/token\n')
    files('secret generic', 'threads-settings', 'http.properties')
    files('secret generic', 'threads-tls', 'fullchain.pem=proxy.pem', 'privkey.pem=proxy.key', 'ca.pem')
    files('secret generic', 'agent', 'agent.key', 'agent.pem', 'ca.pem')
    for name in ('first', 'second'):
        Path(name).write_text(secrets.token_urlsafe(32))
        files('secret generic', name, 'token=' + name)
    files('configmap', 'trust', 'trust.jks')
    scrape = (EXAMPLE / 'prometheus.yml').read_text().split('scrape_configs:', 1)[1]
    Path('agent.yml').write_text('scrape_configs:' + scrape + """
remote_write:
  - url: https://observer.test:9443/api/v1/write
    follow_redirects: false
    queue_config: {batch_send_deadline: 1s}
    tls_config:
      ca_file: /tls/ca.pem
      cert_file: /tls/agent.pem
      key_file: /tls/agent.key
""")
    files('configmap', 'scrape', 'agent.yml')
    init = container('prepare', MCP, 10001, dict(source='/source', private='/keys'),
                     ['umask 077; cp /source/token /keys/new && chmod 0400 /keys/new && mv -f /keys/new /keys/token'])
    init['command'] = ['/bin/bash', '-ec']
    init['volumeMounts'][1]['readOnly'] = False
    agent = container('agent', PROM, 65534, dict(scrape='/config', collector='/keys', tls='/tls', wal='/wal'),
                      ['--agent', '--web.listen-address=127.0.0.1:9090', '--storage.agent.path=/wal',
                       '--config.file=/config/agent.yml'], '256Mi')
    java = dict(name='mcp', env=[dict(name='JAVA_TOOL_OPTIONS', value='-Djavax.net.ssl.trustStore=/trust/trust.jks')],
                volumeMounts=[dict(name='private', mountPath='/keys', readOnly=True),
                              dict(name='trust', mountPath='/trust', readOnly=True)])
    spec = dict(hostAliases=[dict(ip=ip, hostnames=['graph.threads.net', 'issuer.example.org', 'observer.test'])],
                initContainers=[init], containers=[java, agent], volumes=[
                    volume('trust', 'configMap', 'trust'), volume('source', 'secret', 'first'),
                    volume('collector', 'secret', 'first'), volume('tls-agent', 'secret', 'agent'),
                    volume('scrape', 'configMap', 'scrape'), volume('wal'),
                    dict(name='private', emptyDir=dict(medium='Memory', sizeLimit='1Mi'))])
    agent['volumeMounts'][2]['name'] = 'tls-agent'
    patch = dict(apiVersion='apps/v1', kind='Deployment', metadata=dict(name=APP), spec=dict(template=dict(spec=spec)))
    install(patch)
    return k('get', 'service/' + APP, '-o', 'jsonpath={.spec.clusterIP}')


def install_kubectl(patch):
    shutil.copytree(BASE, 'overlay', ignore=shutil.ignore_patterns('lab'))
    Path('overlay/lab.json').write_text(json.dumps(patch))
    with open('overlay/kustomization.yaml', 'a') as f:
        f.write('\npatches:\n  - path: lab.json\n')
    k('apply', '-k', 'overlay')


def ready():
    k('rollout', 'status', 'deployment/' + APP, '--timeout=90s')
    pods = json.loads(k('get', 'pods', '-l', 'app=' + APP, '-o', 'json'))['items']
    check(len(pods) == 1, 'single replica')
    pod_info = pods[0]
    for status in pod_info['status']['containerStatuses']:
        check(status['ready'] and status['started'] and status['restartCount'] == 0, status['name'])
    check(next(c for c in pod_info['spec']['containers'] if c['name'] == 'mcp')['image'] == MCP, 'image')
    return pod_info['metadata']['name']


def lab(acceptance, install):
    check(k('get', 'node', PROFILE, '-o', 'jsonpath={.metadata.name}') == PROFILE, 'lab node')
    certs()
    k('create', 'namespace', NS)
    print('Created', NS)
    try:
        policy('observer-egress', dict(app='observer'), egress=[])
        ip = observer()
        isolation(ip)
        service = deploy(ip, install)
        print('Ready', ready(), MCP)
        acceptance(service)
    except Exception:
        print(k('get', 'pods'))
        raise
    finally:
        k('delete', 'namespace', NS, '--wait=false')
        print('Requested cleanup', NS)


def main(acceptance, install=install_kubectl):
    os.umask(0o077)
    with tempfile.TemporaryDirectory() as work:
        os.chdir(work)
        lab(acceptance, install)
