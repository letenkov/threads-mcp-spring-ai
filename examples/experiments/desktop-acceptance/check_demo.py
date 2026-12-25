"""Exercise the real Desktop handlers in the isolated P5 ZIP with synthetic answers."""
import json
import os
from pathlib import Path
import select
import subprocess
import tempfile
from zipfile import ZipFile

from package_demo import NAME, ZIP

TOOL = 'threads_p5_confirm'


def check(forms):
    with tempfile.TemporaryDirectory() as work:
        root = Path(work).resolve()
        with ZipFile(ZIP) as archive:
            server = json.loads(archive.read('mcp.json'))['mcpServers'][NAME]
            archive.extractall(root)
        command = [server['command'], '-Duser.home=' + str(root), '-Djava.io.tmpdir=' + str(root)]
        command.extend(arg.replace('${PLUGIN_ROOT}', str(root)) for arg in server['args'])
        with subprocess.Popen(command, cwd=root, env={'PATH': os.environ['PATH'], 'HOME': str(root)},
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
            def send(**fields):
                print(json.dumps(dict(jsonrpc='2.0', **fields)), file=proc.stdin, flush=True)

            def read():
                if not select.select([proc.stdout], [], [], 12)[0]:
                    raise TimeoutError('No MCP response')
                return json.loads(proc.stdout.readline())

            try:
                caps = {'elicitation': {'form': {}}} if forms else {}
                send(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities=caps,
                     clientInfo=dict(name='desktop-fixture', version='1')))
                assert read()['result']['serverInfo']['name'] == NAME
                send(method='notifications/initialized')
                send(id=2, method='tools/list', params={})
                tools = read()['result']['tools']
                assert [t['name'] for t in tools] == [TOOL]
                cases = [
                    ('post', 'Новый пост', 'decline', {}, 'DECLINED'),
                    ('comment', 'ID 73', 'accept', {'confirm': False}, 'NOT_CONFIRMED'),
                    ('long', 'КОНЕЦ-73', 'cancel', {}, 'CANCELLED'),
                    ('reply', 'ID 42', 'accept', {'confirm': True}, 'SIMULATED_ONLY'),
                    ('comment', 'ID 73', 'accept', {'confirm': True}, 'SIMULATED_ONLY'),
                    ('post', 'Новый пост', 'accept', {'confirm': True}, 'SIMULATED_ONLY'),
                    ('post', None, None, None, 'ALREADY_PUBLISHED'),
                    ('other', None, None, None, 'INVALID_SCENARIO'),
                ] if forms else [('post', None, None, None, 'FORM_UNAVAILABLE')]
                for i, (scenario, marker, action, content, expected) in enumerate(cases, 3):
                    send(id=i, method='tools/call', params=dict(name=TOOL, arguments={'scenario': scenario}))
                    msg = read()
                    if action:
                        assert msg.get('method') == 'elicitation/create', msg
                        message = msg['params']['message']
                        assert marker in message and '@threads_demo' in message and 'ТЕСТ' in message
                        send(id=msg['id'], result=dict(action=action, content=content))
                        msg = read()
                    assert msg['id'] == i and msg['result']['structuredContent']['code'] == expected, msg
                    print(scenario, expected)
                proc.stdin.close()
                assert proc.wait(timeout=10) == 0
                assert not (root / '.threads-mcp').exists()
            finally:
                if proc.poll() is None:
                    proc.kill()


if __name__ == '__main__':
    check(False)
    check(True)
