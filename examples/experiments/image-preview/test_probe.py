"""Offline black-box tests against the distribution, including real MCP form traffic."""
import base64
from contextlib import contextmanager
import itertools
import json
import os
from pathlib import Path
import select
import subprocess
import sys
import tempfile
from zipfile import ZipFile

from package_probe import NAME, ROOT, ZIP

PREPARE = 'threads_prepare_image'
PUBLISH = 'threads_publish_image'
READ = {'read': True}
ALL = dict(upload=True, publish=True, delete=True)


@contextmanager
def session(forms=True):
    with tempfile.TemporaryDirectory() as work:
        root = Path(work).resolve()
        with ZipFile(ZIP) as archive:
            server = json.loads(archive.read('mcp.json'))['mcpServers'][NAME]
            archive.extractall(root)
        cmd = [server['command'], '-Duser.home=' + str(root)]
        cmd.extend(a.replace('${PLUGIN_ROOT}', str(root)) for a in server['args'])
        with subprocess.Popen(cmd, cwd=root, env={'PATH': os.environ['PATH'], 'HOME': str(root)},
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
            ids = itertools.count(3)

            def send(**fields):
                print(json.dumps(dict(jsonrpc='2.0', **fields)), file=proc.stdin, flush=True)

            def read(timeout=15):
                if not select.select([proc.stdout], [], [], timeout)[0]:
                    raise TimeoutError('No MCP response')
                msg = json.loads(proc.stdout.readline())
                assert 'error' not in msg, str(msg)[:250]
                return msg

            def call(tool, args, expected, answer=None, action='accept', markers=()):
                i = next(ids)
                send(id=i, method='tools/call', params=dict(name=tool, arguments=args))
                msg = read()
                if answer is not None:
                    assert msg.get('method') == 'elicitation/create', str(msg)[:200]
                    params = msg['params']
                    schema = params['requestedSchema']
                    keys = set(READ if tool == PREPARE else ALL)
                    assert set(schema['required']) == set(schema['properties']) == keys
                    assert all(v['type'] == 'boolean' and 'default' not in v
                               for v in schema['properties'].values())
                    assert all(s in params['message'] for s in ('ТЕСТ I1', *markers))
                    if action == 'wait':
                        msg = read(105)
                    else:
                        send(id=msg['id'], result=dict(action=action, content=answer))
                        msg = read()
                assert msg['id'] == i
                result = msg['result']
                parts = result['content']
                if expected == 'PREVIEW_ONLY':
                    data = result['structuredContent']
                    assert data['code'] == expected and data['path'] == args['path']
                    assert data.get('text') == args.get('text') and data['hasCaption'] == ('text' in args)
                    assert data['account'] == '@threads_demo' and data['page'] == 'Demo Page I1'
                    assert len(parts) == 2 and parts[1]['type'] == 'image' and parts[1]['mimeType'] == 'image/png'
                    assert base64.b64decode(parts[1]['data'], validate=True) == (
                        ROOT / 'src/main/resources' / args['path']).read_bytes()
                    return dict(draftId=data['draftId'])
                assert len(parts) == 1 and parts[0]['text'] == expected, str(parts)[:200]
                assert result['isError'] == (expected != 'SIMULATED_ONLY')
                assert 'postId' not in result.get('structuredContent', {})

            try:
                caps = {'elicitation': {'form': {}}} if forms else {}
                send(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities=caps,
                     clientInfo=dict(name='desktop-fixture', version='1')))
                assert read()['result']['serverInfo']['name'] == NAME
                send(method='notifications/initialized')
                send(id=2, method='tools/list', params={})
                tools = read()['result']['tools']
                assert {t['name'] for t in tools} == {PREPARE, PUBLISH} and len(tools) == 2
                yield call
                proc.stdin.close()
                assert proc.wait(timeout=10) == 0
                assert not (root / '.threads-mcp').exists()
            finally:
                if proc.poll() is None:
                    proc.kill()


if __name__ == '__main__':
    a = dict(path='A/same.png', text='Первая строка\nВторая строка 🌿')
    b = dict(path='B/same.png')
    if '--timeout' in sys.argv:
        with session() as call:
            draft = call(PREPARE, a, 'PREVIEW_ONLY', READ)
            call(PUBLISH, draft, 'CONFIRMATION_TIMEOUT', {}, 'wait')
            call(PUBLISH, draft, 'INVALID_DRAFT')
        print('PASS: unanswered form timed out and draft was consumed')
        sys.exit(0)
    with session(False) as call:
        call(PREPARE, a, 'FORM_UNAVAILABLE')
    with session() as call:
        call(PREPARE, a, 'DECLINED', {}, 'decline')
        call(PREPARE, b, 'CANCELLED', {}, 'cancel')
        call(PREPARE, b, 'NOT_CONFIRMED', {})
        old = call(PREPARE, a, 'PREVIEW_ONLY', READ, markers=(a['path'],))
        draft = call(PREPARE, b, 'PREVIEW_ONLY', READ)
        call(PUBLISH, old, 'INVALID_DRAFT')
        call(PUBLISH, draft, 'SIMULATED_ONLY', ALL, markers=('Без подписи', b['path'], draft['draftId']))
        call(PUBLISH, draft, 'INVALID_DRAFT')
        for answer, action, code in [(dict(ALL, **{k: False}), 'accept', 'NOT_CONFIRMED') for k in ALL] + [
                ({}, 'accept', 'NOT_CONFIRMED'), ({}, 'cancel', 'CANCELLED'), ({}, 'decline', 'DECLINED')]:
            draft = call(PREPARE, a, 'PREVIEW_ONLY', READ)
            call(PUBLISH, draft, code, answer, action, (a['text'], a['path'], draft['draftId']))
            call(PUBLISH, draft, 'INVALID_DRAFT')
        draft = call(PREPARE, dict(b, text='я'*500), 'PREVIEW_ONLY', READ)
        with session() as parallel:
            parallel(PUBLISH, draft, 'INVALID_DRAFT')
        call(PUBLISH, draft, 'SIMULATED_ONLY', ALL, markers=('я'*500,))
        old = call(PREPARE, a, 'PREVIEW_ONLY', READ)
    with session() as restarted:
        restarted(PUBLISH, old, 'INVALID_DRAFT')
    print('PASS: bundled PNG bytes, captions, forms, cancellation, single use, parallel process, restart')
