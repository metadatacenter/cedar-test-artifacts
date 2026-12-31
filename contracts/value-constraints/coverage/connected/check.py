"""Run a multi-process value constraint check with embedded stores, all in disposable copies."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET


HERE = Path(__file__).resolve().parent
LIBRARIES = [
    'cedar-model-library', 'cedar-core-library', 'cedar-config-library',
    'cedar-model-validation-library', 'cedar-artifact-library', 'cedar-microservice-libraries',
]


def stage(work, sources, component, cadsr, seed):
    folder = work / component
    name = f'cedar-{component}-server'
    modules = LIBRARIES + [name]
    for module in modules:
        shutil.copytree(sources / module, folder / module, ignore=shutil.ignore_patterns(
            '.git', 'target', '.m2', 'node_modules', 'dependency-reduced-pom.xml'))
    project = ET.Element('project', xmlns='http://maven.apache.org/POM/4.0.0')
    for key, value in [('modelVersion', '4.0.0'), ('groupId', 'local.cedar'),
                       ('artifactId', 'connected-' + component), ('version', '0-local'), ('packaging', 'pom')]:
        ET.SubElement(project, key).text = value
    children = ET.SubElement(project, 'modules')
    for module in modules:
        ET.SubElement(children, 'module').text = module
    ET.ElementTree(project).write(folder / 'pom.xml')
    suite = f'Connected{component.title()}Test'
    java = folder / name / (name + '-application') / 'src/test/java/org/metadatacenter/cedar' / component / 'resources'
    if component == 'artifact':
        java /= 'rest'
    if not java.is_dir():
        raise RuntimeError(f'Missing {component} server test support')
    shutil.copyfile(HERE / (suite + '.java'), java / (suite + '.java'))
    if component == 'resource' and cadsr is not None:
        ingestor = cadsr / 'src/main/java/org/metadatacenter/cadsr/ingestor'
        target = java.parents[2] / 'cadsr/ingestor'
        for part in ('apply', 'cedar', 'mapping', 'model', 'plan', 'source', 'state'):
            shutil.copytree(ingestor / 'direct' / part, target / 'direct' / part)
        (target / 'util').mkdir()
        shutil.copyfile(ingestor / 'util' / 'Constants.java', target / 'util' / 'Constants.java')
        (target / 'cde').mkdir()
        for source in ('CadsrStatus.java', 'CadsrConstants.java'):
            shutil.copyfile(ingestor / 'cde' / source, target / 'cde' / source)
        suite = 'ConnectedCadsrTest'
        shutil.copyfile(HERE / (suite + '.java'), java / (suite + '.java'))
    return ['./mvnw', '-o', '-f', '../pom.xml', '-pl', ':' + name + '-application', '-am',
            '-Dtest=' + suite, '-Dsurefire.failIfNoSpecifiedTests=false', '-Djacoco.skip=true',
            '-Dcedar.config.valueConstraints.definitionWrites=true',
            '-Dcedar.config.valueConstraints.bindingWrites=true', '-Dvc.seed=' + str(seed), '-Dvc.smoke=' + str(work), 'test']


def start(work, component, args):
    with (work / (component + '.log')).open('w') as log:
        return subprocess.Popen(args, cwd=work / component / 'cedar-microservice-libraries',
                                stdout=log, stderr=subprocess.STDOUT)


def verify(work, component, result, suite=None):
    suite = suite or f'Connected{component.title()}Test'
    lines = (work / (component + '.log')).read_text(errors='replace').splitlines()
    messages = [line for line in lines if line.startswith('VC HTTP ')]
    proof = any('Tests run: 1, Failures: 0, Errors: 0, Skipped: 0' in line and
                suite in line for line in lines)
    if result or not proof or (component == 'resource' and not messages):
        print('\n'.join(messages[-4:] + [line[:450] for line in lines
              if line.startswith(('[ERROR]', 'org.opentest4j.', 'java.lang.'))][:12]))
        raise SystemExit(f'{component} server did not pass the connected check')
    if messages:
        print(f'Passed {len(messages)} HTTP exchanges')
        print('\n'.join(messages))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('sources', type=Path, help='Directory containing the candidate CEDAR repositories')
    parser.add_argument('--cadsr', type=Path, help='Also check the direct importer from a caDSR module path (cedar-adapters/cadsr)')
    parser.add_argument('--seed', type=int, default=20261220, help='Replay the bounded generated sequences')
    args = parser.parse_args()
    if not -(1 << 63) <= args.seed < (1 << 63):
        parser.error('--seed must fit in a signed 64-bit integer')
    with tempfile.TemporaryDirectory(prefix='cedar-vc-http-') as scratch:
        work = Path(scratch).resolve()
        shutil.copyfile(HERE.parent.parent / 'definitions/text.minimal.yaml', work / 'text.minimal.yaml')
        shutil.copyfile(HERE.parent.parent / 'bound/text.json', work / 'bound-text.json')
        shutil.copyfile(HERE.parent.parent / 'definitions/branch.minimal.yaml', work / 'branch.minimal.yaml')
        shutil.copyfile(HERE.parent.parent / 'definitions/numeric.minimal.yaml', work / 'numeric.minimal.yaml')
        # The importer suite runs the shared expansion checks before testing direct codes.
        services = {'artifact': 'port', 'terminology': 'terminology-port'}
        print(f'Generated domain seed {args.seed}', flush=True)
        commands = {name: stage(work, args.sources.resolve(), name, args.cadsr, args.seed)
                    for name in [*services, 'resource']}
        running = {}
        try:
            for name in services:
                running[name] = start(work, name, commands[name])
            end = time.monotonic() + 240
            for name, port in services.items():
                while not (work / port).is_file() or not (work / port).read_text().strip():
                    if running[name].poll() is not None or time.monotonic() >= end:
                        verify(work, name, 1)
                    time.sleep(0.25)
            resource = start(work, 'resource', commands['resource'])
            try:
                resource_result = resource.wait(timeout=270)
            finally:
                if resource.poll() is None:
                    resource.terminate()
                    resource.wait(timeout=20)
        finally:
            (work / 'stop').touch()
            for process in running.values():
                try:
                    process.wait(timeout=60)
                except subprocess.TimeoutExpired:
                    process.terminate()
                    process.wait(timeout=20)
        for name, process in running.items():
            verify(work, name, process.returncode)
        verify(work, 'resource', resource_result, 'ConnectedCadsrTest' if args.cadsr else None)


if __name__ == '__main__':
    main()
