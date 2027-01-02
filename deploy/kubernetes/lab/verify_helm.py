"""Test a local Helm 3 chart or a verified download in a fresh Minikube namespace."""
import argparse
import hashlib
import json
from pathlib import Path

from run import APP, BASE, NS, PROFILE, check, files, k, main, run
from verify import change, check_recovery, replace_pod, stage


CHART = BASE.parent / 'helm' / APP
RENDERER = 'render-lab.sh'


def helm(*args):
    return run('helm', '--kubeconfig', str(Path.home() / '.kube/threads-mcp-lab.config'),
               '--kube-context', PROFILE, '--namespace', NS, *args)


def package():
    archive, = Path.cwd().glob('threads-mcp-*.tgz')
    return str(archive)


def install(patch):
    run('helm', 'package', str(CHART))
    files('secret generic', 'threads-settings-v2', 'http.properties')
    install_package(patch)


def install_package(patch):
    # Only the disposable post-renderer adds fixture routing and metrics mounts.
    Path('lab.json').write_text(json.dumps(patch))
    Path('kustomization.yaml').write_text('resources: [rendered.yaml]\npatches:\n  - path: lab.json\n')
    Path(RENDERER).write_text('#!/bin/sh\nset -eu\ncat > rendered.yaml\nexec kubectl kustomize .\n')
    Path(RENDERER).chmod(0o700)
    helm('install', APP, package(), '--post-renderer', str(Path(RENDERER).resolve()))


def upgrade():
    patch = json.loads(Path('lab.json').read_text())
    for volume in patch['spec']['template']['spec']['volumes']:
        if volume['name'] in ('source', 'collector'):
            volume['secret']['secretName'] = 'second'
    Path('lab.json').write_text(json.dumps(patch))
    helm('upgrade', APP, package(), '--set-string', 'existingSecrets.settings=threads-settings-v2',
         '--post-renderer', str(Path(RENDERER).resolve()))


def revision(number, settings):
    history = json.loads(helm('history', APP, '-o', 'json'))
    check(len(history) == number and history[-1]['revision'] == number and
          history[-1]['status'] == 'deployed', 'Helm history')
    deployment = json.loads(k('get', 'deployment/' + APP, '-o', 'json'))
    volumes = deployment['spec']['template']['spec']['volumes']
    check(next(v for v in volumes if v['name'] == 'settings')['secret']['secretName'] == settings,
          'settings Secret reference')
    print('PASS Helm revision', number, history[-1]['chart'], settings)


def acceptance(ip):
    revision(1, 'threads-settings')
    stage(ip)
    change(ip, 'restart', 'rollout', 'restart', 'deployment/' + APP)
    revision(1, 'threads-settings')
    stage(ip)
    replace_pod(ip, 'helm upgrade', upgrade)
    revision(2, 'threads-settings-v2')
    stage(ip, 'second')
    replace_pod(ip, 'helm rollback', lambda: helm('rollback', APP, '1'))
    revision(3, 'threads-settings')
    stage(ip)
    check_recovery(ip)
    uninstall()


def uninstall():
    helm('uninstall', APP, '--wait', '--timeout', '90s')
    check(not json.loads(helm('list', '--all', '-o', 'json')), 'release cleanup')
    check(not k('get', 'deployment/' + APP, 'service/' + APP, '--ignore-not-found', '-o', 'name'),
          'workload cleanup')
    print('PASS Helm uninstall')


def registry_check(ip):
    revision(1, 'threads-settings')
    stage(ip)
    uninstall()


def install_download(patch, archive, expected):
    data = archive.read_bytes()
    check(hashlib.sha256(data).hexdigest() == expected, 'chart archive SHA-256 mismatch')
    Path('threads-mcp-download.tgz').write_bytes(data)
    check(run('helm', 'template', APP, package()) == run('helm', 'template', APP, str(CHART)),
          'downloaded chart differs from local manifests')
    install_package(patch)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--download', nargs=2, metavar=('ARCHIVE', 'SHA256'),
                        help='check a downloaded chart instead of building from source')
    args = parser.parse_args()
    if args.download:
        archive = Path(args.download[0]).resolve(strict=True)
        main(registry_check, lambda patch: install_download(patch, archive, args.download[1]))
    else:
        main(acceptance, install)
