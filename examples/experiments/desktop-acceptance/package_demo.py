"""Build only in a temporary project. Never replace the normal application or published ZIP."""
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from package_plugins import manifest, validate, write_archive

NAME = 'threads-p5-test'
JAR = NAME + '.jar'
ZIP = HERE / 'target' / (NAME + '-0.1.0.zip')


def package():
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        base = Path('ru/letenkov/threadsmcp')
        java = work / 'src/main/java'
        shutil.copytree(ROOT / 'src/main/java', java)
        (java / base / 'ThreadsMcpApplication.java').unlink()
        shutil.copy(HERE / 'Acceptance.java', java / base / 'mcp')
        shutil.copy(HERE / 'OfflineClient.java', java / base / 'client')
        shutil.copy(ROOT / 'src/test/java' / base / 'service/DesktopFixture.java', java / base / 'service')
        shutil.copytree(HERE.parent / 'elicitation/src/main/resources', work / 'src/main/resources')
        pom = (ROOT / 'pom.xml').read_text()
        assert pom.count('<scope>test</scope>') == 1
        (work / 'pom.xml').write_text(pom.replace('<scope>test</scope>', '<scope>compile</scope>'))
        subprocess.run([str(ROOT / 'mvnw'), '-B', '--no-transfer-progress', '-f', str(work / 'pom.xml'),
                        'clean', 'package'], cwd=ROOT, env=dict(os.environ, TZ='UTC'), check=True)
        jar = work / 'target/threads-mcp-spring-ai.jar'
        with ZipFile(jar) as archive:
            if archive.testzip() or any(name.endswith('ThreadsMcpApplication.class') for name in archive.namelist()):
                raise ValueError('Unsafe demo entry point')
            if b'Start-Class: ru.letenkov.threadsmcp.mcp.Acceptance' not in archive.read('META-INF/MANIFEST.MF'):
                raise ValueError('Missing demo entry point')
        files = {
            'plugin.json': manifest('plugin', name=NAME, version='0.1.0',
                                    description='Offline Threads P5 form test. No account or real posts. Java 21.'),
            'mcp.json': manifest('mcp', mcpServers={NAME: dict(type='stdio', command='java',
                                 cwd='${PLUGIN_ROOT}', args=['-jar', '${PLUGIN_ROOT}/server/' + JAR])}),
            'server/' + JAR: jar.read_bytes(),
        }
        ZIP.parent.mkdir(exist_ok=True)
        write_archive(ZIP, files)
        ZIP.with_suffix('.zip.sha256').write_bytes(validate(ZIP, files))
        print(ZIP)


if __name__ == '__main__':
    package()
