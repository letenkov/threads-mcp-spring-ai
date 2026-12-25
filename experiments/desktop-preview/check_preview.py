"""Check the packaged preview over STDIO with a synthetic store and no Meta traffic."""
from datetime import datetime, timedelta, timezone
import argparse
import json
import os
from pathlib import Path
import select
import subprocess
import tempfile
from zipfile import ZipFile

from package_preview import HERE, SKILL, JAR, NAME, OUTPUT, ROOT, VERSION
from package_plugins import payload, validate

READ = {'threads_get_' + item for item in ('profile', 'threads', 'thread', 'insights', 'replies', 'conversation')}


def check(directory, server, flags, writes, version):
    store = directory / '.threads-mcp'
    (store / 'config.properties').write_text('threads.user-id=42\n' + flags)
    args = [arg.replace('${PLUGIN_ROOT}', str(directory)) for arg in server['args']]
    with subprocess.Popen(['java', '-Duser.home=' + str(directory), *args], cwd=directory,
                          env={'HOME': str(directory), 'PATH': os.environ['PATH']},
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
        def send(**fields):
            print(json.dumps(dict(jsonrpc='2.0', **fields)), file=proc.stdin, flush=True)

        def result(number):
            if not select.select([proc.stdout], [], [], 20)[0]:
                raise TimeoutError('No MCP response')
            msg = json.loads(proc.stdout.readline())
            assert msg['id'] == number
            return msg['result']

        try:
            send(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities={},
                 clientInfo=dict(name='preview-check', version='1')))
            assert result(1)['serverInfo']['version'] == version
            send(method='notifications/initialized')
            send(id=2, method='tools/list', params={})
            tools = result(2)['tools']
            assert {t['name'] for t in tools} == READ.union(writes)
            assert len(tools) == len(READ) + len(writes)
            for number, name in enumerate(writes, 3):
                args = {'text': 'offline'}
                if name == 'threads_reply_to_thread':
                    args['threadId'] = '73'
                tool = next(t for t in tools if t['name'] == name)
                assert set(tool['inputSchema']['properties']) == set(args)
                send(id=number, method='tools/call', params=dict(name=name, arguments=args))
                assert result(number)['structuredContent']['code'] == 'FORM_UNAVAILABLE'
            proc.stdin.close()
            assert proc.wait(timeout=10) == 0
            assert not (store / 'publish.json').exists()
            print('PASS', len(tools), 'tools, no publication')
        finally:
            if proc.poll() is None:
                proc.kill()


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--standard', type=Path, help='Check a locally built threads-mcp ZIP instead')
    package = parser.parse_args().standard
    name = 'threads-mcp' if package else NAME
    package = package or OUTPUT / f'{NAME}-{VERSION}.zip'
    version = package.stem.removeprefix('threads-mcp-') if name == 'threads-mcp' else VERSION
    with tempfile.TemporaryDirectory() as work, ZipFile(package) as archive:
        root = Path(work).resolve()
        if name == 'threads-mcp':
            files = payload(archive.read('server/' + JAR), version)
        else:
            files = {key: archive.read(key) for key in ('mcp.json', 'plugin.json', 'server/' + JAR)}
            files[SKILL] = (HERE / SKILL).read_bytes()
        assert f'`{name}`'.encode() in files[SKILL]
        assert ('mcp__' + name.replace('-', '_') + '__').encode() in files[SKILL]
        assert validate(package, files) == package.with_suffix('.zip.sha256').read_bytes()
        plugin = json.loads(files['plugin.json'])
        assert plugin['name'] == name and plugin['version'] == version
        server = json.loads(files['mcp.json'])['mcpServers'][name]
        assert '--threads.desktop-publishing=true' in server['args']
        assert '--threads.write-enabled=false' in server['args']
        (root / 'server').mkdir()
        (root / 'server' / JAR).write_bytes(files['server/' + JAR])
        store = root / '.threads-mcp'
        store.mkdir()
        state = json.loads((ROOT / 'src/test/resources/fixtures/store-v2.json').read_text())
        now = datetime.now(timezone.utc)
        state['issuedAt'] = (now - timedelta(hours=1)).strftime('%Y-%m-%dT%H:%M:%SZ')
        state['expiresAt'] = (now + timedelta(days=55)).strftime('%Y-%m-%dT%H:%M:%SZ')
        (store / 'token.json').write_text(json.dumps(state))
        for lock in ('token.json.lock', 'token.json.maintenance.lock'):
            (store / lock).touch()
        check(root, server, '', [], version)
        post = 'threads.publish-enabled=true\n'
        check(root, server, post, ['threads_create_thread'], version)
        check(root, server, post + 'threads.reply-enabled=true\n', ['threads_create_thread', 'threads_reply_to_thread'], version)


if __name__ == '__main__':
    main()
