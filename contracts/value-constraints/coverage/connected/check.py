"""Run a two-process value constraint check with embedded stores, all in disposable copies."""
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


def stage(work, sources, component):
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
    return ['./mvnw', '-o', '-f', '../pom.xml', '-pl', ':' + name + '-application', '-am',
            '-Dtest=' + suite, '-Dsurefire.failIfNoSpecifiedTests=false', '-Djacoco.skip=true',
            '-Dcedar.config.valueConstraints.definitionWrites=true',
            '-Dcedar.config.valueConstraints.bindingWrites=true', '-Dvc.smoke=' + str(work), 'test']


def start(work, component, args):
    with (work / (component + '.log')).open('w') as log:
        return subprocess.Popen(args, cwd=work / component / 'cedar-microservice-libraries',
                                stdout=log, stderr=subprocess.STDOUT)


def verify(work, component, result):
    lines = (work / (component + '.log')).read_text(errors='replace').splitlines()
    messages = [line for line in lines if line.startswith('VC HTTP ')]
    proof = any('Tests run: 1, Failures: 0, Errors: 0, Skipped: 0' in line and
                f'Connected{component.title()}Test' in line for line in lines)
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
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='cedar-vc-http-') as scratch:
        work = Path(scratch).resolve()
        shutil.copyfile(HERE.parent.parent / 'definitions/text.minimal.yaml', work / 'text.minimal.yaml')
        shutil.copyfile(HERE.parent.parent / 'bound/text.json', work / 'bound-text.json')
        shutil.copyfile(HERE.parent.parent / 'definitions/branch.minimal.yaml', work / 'branch.minimal.yaml')
        shutil.copyfile(HERE.parent.parent / 'definitions/numeric.minimal.yaml', work / 'numeric.minimal.yaml')
        commands = {name: stage(work, args.sources.resolve(), name) for name in ('artifact', 'resource')}
        artifact = start(work, 'artifact', commands['artifact'])
        try:
            end = time.monotonic() + 240
            while not (work / 'port').is_file() or not (work / 'port').read_text().strip():
                if artifact.poll() is not None or time.monotonic() >= end:
                    verify(work, 'artifact', 1)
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
            try:
                artifact_result = artifact.wait(timeout=60)
            except subprocess.TimeoutExpired:
                artifact.terminate()
                artifact.wait(timeout=20)
                raise
        verify(work, 'artifact', artifact_result)
        verify(work, 'resource', resource_result)


if __name__ == '__main__':
    main()
