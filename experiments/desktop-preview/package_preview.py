"""Build the private live-capable Desktop ZIP separately from release artifacts."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
from package_plugins import JAR, checked_jar, manifest, payload, project_version, validate, write_archive

NAME = 'threads-mcp-preview4'
VERSION = '0.5.0-preview.4'
SKILL = 'skills/publish-to-threads/SKILL.md'
OUTPUT = ROOT / 'target' / 'desktop-preview'


def build():
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        shutil.copytree(ROOT / 'src', work / 'src')
        pom = (ROOT / 'pom.xml').read_text()
        original = '<version>' + project_version() + '</version>'
        if pom.count(original) != 1:
            raise ValueError('Expected one project version')
        (work / 'pom.xml').write_text(pom.replace(original, '<version>' + VERSION + '</version>'))
        env = {k: v for k, v in os.environ.items() if not k.startswith(('THREADS_', 'SPRING_', 'FIXTURE_'))}
        subprocess.run([str(ROOT / 'mvnw'), '-B', '--no-transfer-progress', '-f', str(work / 'pom.xml'),
                        'clean', 'verify'], cwd=ROOT, env=dict(env, TZ='UTC'), check=True)
        jar = work / 'target' / JAR
        binary = checked_jar(jar, VERSION)
        server = json.loads(payload(binary, VERSION)['mcp.json'])['mcpServers']['threads-mcp']
        files = {
            'plugin.json': manifest('plugin', name=NAME, version=VERSION,
                                    description='Private Threads preview. Use publish-to-threads to review real posts and replies before publishing. Java 21.'),
            'mcp.json': manifest('mcp', mcpServers={NAME: server}),
            SKILL: (HERE / SKILL).read_bytes(),
            'server/' + JAR: binary,
        }
        OUTPUT.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=OUTPUT) as stage:
            path = Path(stage) / f'{NAME}-{VERSION}.zip'
            write_archive(path, files)
            checksum = validate(path, files)
            path.replace(OUTPUT / path.name)
            (OUTPUT / (path.name + '.sha256')).write_bytes(checksum)
            print(checksum.decode().strip())


if __name__ == '__main__':
    build()
