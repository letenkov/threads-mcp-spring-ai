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
from smoke_stdio import TRENDS, check_catalog, check_disabled_trends, check_enabled_trends, prepare_trends, save_catalog


def check(directory, server, flags, writes, version, standard, trending=False):
    store = directory / '.threads-mcp'
    (store / 'config.properties').write_text('threads.user-id=42\n' + flags)
    args = [arg.replace('${PLUGIN_ROOT}', str(directory)) for arg in server['args']]
    with subprocess.Popen(['java', '-Duser.home=' + str(directory), *args], cwd=directory,
                          env={'HOME': str(directory), 'PATH': os.environ['PATH']},
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
        def send(**fields):
            print(json.dumps(dict(jsonrpc='2.0', **fields)), file=proc.stdin, flush=True)

        def receive():
            if not select.select([proc.stdout], [], [], 20)[0]:
                raise TimeoutError('No MCP response')
            return json.loads(proc.stdout.readline())

        def result(number):
            msg = receive()
            assert msg['id'] == number
            return msg['result']

        try:
            send(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities={},
                 clientInfo=dict(name='preview-check', version='1')))
            assert result(1)['serverInfo']['version'] == version
            send(method='notifications/initialized')
            send(id=2, method='tools/list', params={})
            tools = check_catalog(result(2), writes + ([TRENDS] if trending else []))
            if standard:
                if trending:
                    check_enabled_trends(tools, send, receive)
                else:
                    check_disabled_trends(send, receive)
                insights = next(t for t in tools if t['name'] == 'threads_get_insights')
                schema = insights['inputSchema']
                assert set(schema['required']) == {'target', 'metrics'}
                assert schema['properties']['breakdown']['type'] == 'string'
                assert set(schema['properties']['breakdown']['enum']) == {'country', 'city', 'age', 'gender'}
                assert 'follower_demographics' in schema['properties']['metrics']['description']
                # Invalid combinations must stop locally before any profile or insights request.
                for number, arguments in enumerate((
                        dict(target='ACCOUNT', metrics=['follower_demographics']),
                        dict(target='ACCOUNT', metrics=['followers_count'], since=1726358400, until=1726444800),
                        dict(target='ACCOUNT', metrics=['shares'])), 10):
                    send(id=number, method='tools/call', params=dict(name=insights['name'], arguments=arguments))
                    response = result(number)
                    assert response['isError'] and response['structuredContent']['code'] == 'INVALID_ARGUMENT'
                    assert json.loads(response['content'][0]['text']) == response['structuredContent']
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
            return {tool['name'] for tool in tools}
        finally:
            if proc.poll() is None:
                proc.kill()


def images(root, server, flags, count, forms=True, invalid=False, repeat=False, rotate=False, live=False):
    import base64
    import re
    import struct
    import zlib
    store = root / '.threads-mcp'
    media = root / 'Threads Media'
    media.mkdir(exist_ok=True)
    file = media / 'same.png'
    file.write_bytes((ROOT / 'examples/experiments/image-preview/src/main/resources/A/same.png').read_bytes())
    config = store / 'config.properties'
    config.write_text('threads.user-id=42\n' + flags)
    settings = store / 'images.properties'
    secret = 'fixture-private-value-123' if live else 'synthetic-page-credential-123'
    settings.write_text(f'images.enabled=true\nimages.directory={media}\nfacebook.page-id=73\n'
                        f'facebook.page-access-token={secret}\n' + ('extra=true\n' if invalid else '')
                        + ('images.mode=live\n' if live else ''))
    before = {p: p.read_bytes() for p in (config, store / 'token.json', settings)}
    args = [arg.replace('${PLUGIN_ROOT}', str(root)) for arg in server['args']]
    expected_result = 'ALREADY_SIMULATED' if repeat else 'SIMULATED_ONLY'
    journal = store / 'image-simulation.json'
    original = journal.read_bytes() if journal.exists() else None
    prepare, publish = 'threads_prepare_image', 'threads_publish_image'
    with tempfile.TemporaryFile() as logs, subprocess.Popen(['java', '-Duser.home=' + str(root), *args], cwd=root,
                          stderr=logs, env={'HOME': str(root), 'PATH': os.environ['PATH']},
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
        def send(**fields):
            print(json.dumps(dict(jsonrpc='2.0', **fields)), file=proc.stdin, flush=True)

        def receive():
            assert select.select([proc.stdout], [], [], 25)[0]
            line = proc.stdout.readline()
            assert secret not in line
            msg = json.loads(line)
            if msg.get('method') == 'elicitation/create' or 'tools' in msg.get('result', {}):
                assert not re.search(r"(?i)\bI[1-6]\b", line)
            return msg

        def call(name, args, expected, answer=None, change=None, action='accept'):
            send(id=3, method='tools/call', params=dict(name=name, arguments=args))
            msg = receive()
            if answer is not None:
                assert msg.get('method') == 'elicitation/create', str(msg)[:250]
                form = msg['params']
                assert str(file) in form['message']
                if name == publish:
                    assert ('РЕАЛЬНАЯ ПУБЛИКАЦИЯ' in form['message']) == live
                schema = form['requestedSchema']
                assert set(schema['required']) == set(answer)
                assert all('default' not in field for field in schema['properties'].values())
                if change:
                    change()
                send(id=msg['id'], result=dict(action=action, content=answer))
                msg = receive()
            out = msg['result']
            if expected == 'INVALID_ARGUMENT':
                assert out['isError'] and expected in str(out)
                return
            data = out['structuredContent']
            assert data['code'] == expected, str(data)[:250]
            assert 'postId' not in data
            if expected in ('IMAGE_UNAVAILABLE', 'TEXT_TOO_LONG'):
                assert out['isError'] and data['retryable'] is False and 'draftId' not in data
                assert not any(marker in str(out) for marker in (str(root), 'same.png', 'private-marker', 'iVBOR'))
                assert json.loads(out['content'][0]['text']) == data
                return data
            if expected == 'SIMULATED_ONLY':
                simulation = data['simulation']
                assert simulation['operationId'] == data['operationId']
                assert simulation['stage'] == 'COMPLETE' and simulation['publication'] == 'CONFIRMED'
                assert simulation['cleanup'] == 'CONFIRMED' and simulation['statusReads'] == 1
                assert simulation['verified'] and simulation['rechecked']
                timing = simulation['timing']
                assert timing['elapsedMs'] >= sum(timing['stageMs'].values())
                assert {'VERIFY', 'CLEANUP', 'RECHECK'} <= set(timing['stageMs'])
                assert timing['lastRequest'] == 'MEDIA' and timing['lastRequestMs'] >= 0
                assert 0 <= timing['remainingAtRequestMs'] <= 15000 and not timing['retriedTls']
                assert not any(marker in str(out) for marker in (str(file), 'sig=', 'fbcdn.net', 'iVBOR'))
            if expected == 'PREVIEW_ONLY':
                assert data['mode'] == ('live' if live else 'simulation')
                assert data['details']['account'] == '42' and data['details']['page'] == '73'
                assert data['details'].get('text') == args.get('text')
                png = base64.b64decode(out['content'][1]['data'], validate=True)
                assert png.startswith(b'\x89PNG') and len(png) == data['details']['sizeBytes']
                return dict(draftId=data['draftId'])

        try:
            caps = {'elicitation': {'form': {}}} if forms else {}
            send(id=1, method='initialize', params=dict(protocolVersion='2025-11-25', capabilities=caps,
                 clientInfo=dict(name='image-check', version='1')))
            assert 'serverInfo' in receive()['result']
            send(method='notifications/initialized')
            send(id=2, method='tools/list', params={})
            extras = set()
            if 'threads.publish-enabled=true' in flags:
                extras.add('threads_create_thread')
            if 'threads.reply-enabled=true' in flags:
                extras.add('threads_reply_to_thread')
            if count >= 12:
                extras.update((prepare, publish))
            trending = 'threads.trending-enabled=true' in flags
            if trending:
                extras.add(TRENDS)
            listing = check_catalog(receive()['result'], extras, live=live)
            if trending:
                # Discovery only. Do not invoke any tool in the full catalog.
                assert len(listing) == count
                proc.stdin.close()
                assert proc.wait(timeout=10) == 0
                print('PASS Desktop full catalog', count, 'tools, discovery only')
                return {tool['name'] for tool in listing}
            check_disabled_trends(send, receive)
            tools = {t['name']: t['inputSchema'] for t in listing}
            assert len(tools) == count
            if count >= 12:
                assert set(tools[prepare]['properties']) == {'path', 'text'}
                assert tools[prepare]['required'] == ['path']
                assert list(tools[publish]['properties']) == ['draftId']
                assert all(tools[name]['additionalProperties'] is False for name in (prepare, publish))
                path = dict(path=str(file))
                read = dict(read=True)
                yes = dict(upload=True, publish=True, delete=True)
                if live:
                    for key in yes:
                        draft = call(prepare, path, 'PREVIEW_ONLY', read)
                        call(publish, draft, 'NOT_CONFIRMED', dict(yes, **{key: False}))
                        call(publish, draft, 'INVALID_DRAFT')
                    assert not (store / 'image-publication.json').exists()
                elif not forms:
                    call(prepare, path, 'FORM_UNAVAILABLE')
                    call(publish, dict(draftId='bad'), 'FORM_UNAVAILABLE')
                else:
                    call(prepare, dict(path, url='invalid'), 'INVALID_ARGUMENT')
                    outside = dict(path=str(root / 'same.png'))
                    assert call(prepare, outside, 'IMAGE_UNAVAILABLE')['reason'] == 'PATH_POLICY'
                    caption = call(prepare, dict(path, text='x' * 493 + '🚀😁'), 'TEXT_TOO_LONG')
                    assert (caption['actualLength'], caption['limit'], caption['exceededBy']) == (501, 500, 1)
                    def chunk(kind, data):
                        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
                    rgb = file.read_bytes()
                    rgba = (rgb[:8] + chunk(b'IHDR', struct.pack('>IIBBBBB', 1, 1, 8, 6, 0, 0, 0))
                            + chunk(b'IDAT', zlib.compress(bytes([0, 10, 20, 30, 255]))) + chunk(b'IEND', b''))
                    for payload_bytes, reason in [(rgba, 'UNSUPPORTED_FORMAT'), (b'private-marker', 'UNAVAILABLE')]:
                        file.write_bytes(payload_bytes)
                        assert call(prepare, path, 'IMAGE_UNAVAILABLE', read)['reason'] == reason
                    with file.open('wb') as oversized:
                        oversized.truncate(8_000_001)
                    assert call(prepare, path, 'IMAGE_UNAVAILABLE', read)['reason'] == 'SIZE_LIMIT'
                    file.write_bytes(rgb)
                    call(prepare, path, 'DECLINED', read, action='decline')
                    call(prepare, path, 'CANCELLED', read, action='cancel')
                    call(prepare, path, 'NOT_CONFIRMED', dict(read=False))
                    draft = call(prepare, dict(path, text='One\nTwo 🌿'), 'PREVIEW_ONLY', read)
                    file.unlink()
                    call(publish, draft, expected_result, yes)
                    call(publish, draft, 'INVALID_DRAFT')
                    file.write_bytes((ROOT / 'examples/experiments/image-preview/src/main/resources/A/same.png').read_bytes())
                    draft = call(prepare, path, 'PREVIEW_ONLY', read)
                    call(publish, draft, expected_result, yes)
                    for key in yes:
                        draft = call(prepare, path, 'PREVIEW_ONLY', read)
                        call(publish, draft, 'NOT_CONFIRMED', dict(yes, **{key: False}))
                    draft = call(prepare, path, 'PREVIEW_ONLY', read)
                    if rotate:
                        token = store / 'token.json'
                        state = json.loads(token.read_bytes())
                        state['token'] += '-replaced'
                        try:
                            call(publish, draft, 'WRITE_DISABLED', yes, lambda: token.write_text(json.dumps(state)))
                        finally:
                            token.write_bytes(before[token])
                    elif count == 13:
                        call(publish, draft, 'WRITE_DISABLED', yes,
                             lambda: settings.write_text(settings.read_text().replace(secret, secret + '2')))
                    else:
                        call(prepare, path, 'WRITE_DISABLED', read, lambda: config.write_text('threads.user-id=42\n'))
                    for item, content in before.items():
                        if item != store / 'token.json':
                            item.write_bytes(content)
                    call(prepare, path, 'WRITE_DISABLED')
            proc.stdin.close()
            assert proc.wait(timeout=10) == 0
            logs.seek(0)
            output = logs.read()
            assert all(value.encode() not in output for value in (secret, str(file), 'private-marker', 'iVBOR'))
            assert all(p.read_bytes() == value for p, value in before.items())
            assert not (store / 'publish.json').exists()
            if original is not None:
                assert journal.read_bytes() == original
            records = json.loads(journal.read_bytes())['operations']
            assert len(records) == 2 and all(r['phase'] == 'COMPLETE' for r in records)
            assert all(value not in journal.read_text() for value in (secret, 'One', str(media), 'sig=', 'iVBOR'))
            print('PASS image tools', count, 'tools, forms', forms, 'invalid settings', invalid)
            return set(tools)
        finally:
            if proc.poll() is None:
                proc.kill()


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--standard', type=Path, help='Check a locally built threads-mcp ZIP instead')
    parser.add_argument('--images', action='store_true', help='Check local previews and simulated image posts in a development ZIP')
    parser.add_argument('--catalog-out', type=Path, help='Save the combined public Desktop tool names')
    options = parser.parse_args()
    if options.catalog_out and not options.images:
        parser.error('--catalog-out requires --images')
    package = options.standard
    if options.images and not package:
        parser.error('--images requires --standard')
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
        public = check(root, server, '', [], version, options.standard)
        if options.standard:
            prepare_trends(root)
            public.update(check(root, server, 'threads.trending-enabled=true\n', [], version,
                                options.standard, trending=True))
        post = 'threads.publish-enabled=true\n'
        public.update(check(root, server, post, ['threads_create_thread'], version, options.standard))
        public.update(check(root, server, post + 'threads.reply-enabled=true\n', ['threads_create_thread', 'threads_reply_to_thread'], version, options.standard))

        if options.images:
            both = post + 'threads.reply-enabled=true\n'
            state['scopes'].append('threads_content_publish')
            (store / 'token.json').write_text(json.dumps(state))
            public.update(images(root, server, post, 12))
            public.update(images(root, server, both, 13, repeat=True))
            public.update(images(root, server, both, 13, repeat=True, rotate=True))
            public.update(images(root, server, post, 12, live=True))
            public.update(images(root, server, both, 13, live=True))
            public.update(images(root, server, both, 13, forms=False))
            public.update(images(root, server, both, 11, invalid=True))
            public.update(images(root, server, both + 'threads.trending-enabled=true\n', 14))
            public.update(images(root, server, '', 9))
            journal = store / 'image-simulation.json'
            original = journal.read_bytes()
            result = subprocess.run(['java', '-Duser.home=' + str(root), '-jar', str(root / 'server' / JAR),
                                     '--inspect-image-simulations'], cwd=root, capture_output=True, timeout=20,
                                    check=True, text=True)
            assert result.stdout == '' and result.stderr.count('COMPLETE') == 2
            assert all(e['operationId'] in result.stderr for e in json.loads(original)['operations'])
            assert journal.read_bytes() == original
            print('PASS offline journal inspection')
            save_catalog(options.catalog_out, public)


if __name__ == '__main__':
    main()
