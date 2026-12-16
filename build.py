# SPDX-License-Identifier: MPL-2.0

"""Compile the standalone source tree and run the offline release suites."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

from archive import write_entry
from release_settings import BUILD as output, COMPILE_LIBS, PROJECT as project, STEM

if sys.argv[1:] not in ([], ['--compile-only']):
    raise SystemExit('Usage: build.py [--compile-only]')
compile_only = '--compile-only' in sys.argv

subprocess.run([sys.executable, str(project / 'model-source/import_bbmodel.py'), '--check'], check=True)
subprocess.run([sys.executable, str(project / 'model-source/build_pitch_controller.py'), '--check'], check=True)
subprocess.run([sys.executable, str(project / 'model-source/build_goggles.py'), '--check'], check=True)
subprocess.run([sys.executable, str(project / 'model-source/build_brass_equipment.py'), '--check'], check=True)
output.mkdir(parents=True, exist_ok=True)
libraries = sorted(COMPILE_LIBS.glob('*.jar'), key=lambda path: (
    not path.name.endswith(('-fastutil-8.5.12.jar', '-guava-32.1.2-jre.jar')), path.name))
if not libraries:
    raise SystemExit(f'Set AEROSIM_COMPILE_LIBS to the NeoForge 1.21.1 development classpath directory: {COMPILE_LIBS}')
if any(re.search(r'(^|-)create_aerosim-|^aerodynamics-[\d.]', p.name) for p in libraries):
    raise SystemExit("Do not include any prior AeroSim executable in AEROSIM_COMPILE_LIBS")


def tool(name):
    java_home = os.environ.get('JAVA_HOME')
    if java_home:
        return str(Path(java_home) / 'bin' / (name + ('.exe' if os.name == 'nt' else '')))
    return shutil.which(name) or name


def compile_java(destination, classpath, sources):
    destination.mkdir()
    args = ['--release', '21', '-g', '-encoding', 'UTF-8', '-proc:none', '-classpath',
            classpath, '-d', str(destination), *map(str, sources)]
    argfile = destination.parent / f'{destination.name}.args'
    argfile.write_text('\n'.join('"' + arg.replace('\\', '/') + '"' for arg in args), encoding='utf-8')
    subprocess.run([tool('javac'), '-J-Dfile.encoding=UTF-8', '-J-Dsun.stderr.encoding=UTF-8',
                    '@' + str(argfile)], check=True)


with tempfile.TemporaryDirectory(dir=output) as directory:
    tmp = Path(directory)
    # Create and Sable load these libraries from their Jar-in-Jar at runtime.
    bundled = tmp / 'bundled-libraries'
    bundled.mkdir()
    for prefix in ('create-', 'sable-neoforge-'):
        host = next((p for p in libraries if re.match(rf'(?:\d+-)?{prefix}', p.name)), None)
        if host is None:
            raise SystemExit(f'Missing {prefix} dependency in {COMPILE_LIBS}')
        with zipfile.ZipFile(host) as dependency:
            for name in dependency.namelist():
                if name.startswith('META-INF/jarjar/') and name.endswith('.jar'):
                    (bundled / Path(name).name).write_bytes(dependency.read(name))
    dependencies = os.pathsep.join(map(str, [*libraries, *sorted(bundled.glob('*.jar'))]))
    source_root = project / 'src'
    resource_root = project / 'resources'
    classes = tmp / 'classes'
    sources = sorted(source_root.rglob('*.java'))
    compile_java(classes, dependencies, sources)
    resources = {p.relative_to(resource_root).as_posix(): p for p in resource_root.rglob('*') if p.is_file()}
    for name in ('LICENSE', 'ASSETS-LICENSE', 'DEPENDENCIES.md', 'SOURCE-NOTICE.txt'):
        resources[name] = project / name
    jar = tmp / f'{STEM}.jar'
    with zipfile.ZipFile(jar, 'w') as patched:
        write_entry(patched, 'META-INF/MANIFEST.MF', resources.pop('META-INF/MANIFEST.MF').read_bytes())
        for name, path in sorted(resources.items()):
            write_entry(patched, name, path.read_bytes())
        for path in sorted(classes.rglob('*.class')):
            write_entry(patched, path.relative_to(classes).as_posix(), path.read_bytes())

    with zipfile.ZipFile(jar) as patched:
        assert patched.testzip() is None
        assert len(patched.namelist()) == len(set(patched.namelist()))
        # Guard the 0.6.0.1 linkage fix: HullBlockGeometry must expose both fit overloads and
        # the overlay SmallBodyBudget must be present, otherwise SmallBodyBudget.fit throws
        # NoSuchMethodError at runtime ("气动不可用 · 实际面数 0/8000").
        hull = patched.read('aerocore/mod/HullBlockGeometry.class')
        assert b'(ILaerocore/skin/FitStyle;[D)' in hull, 'HullBlockGeometry missing 3-arg fit'
        assert b'(ILaerocore/skin/FitStyle;[DD)' in hull, 'HullBlockGeometry missing 4-arg fit'
        assert 'aerocore/mod/SmallBodyBudget.class' in patched.namelist(), 'SmallBodyBudget missing'

    test_sources = [] if compile_only else sorted((project / 'test').glob('*.java'))
    if test_sources:
        tests = tmp / 'tests'
        compile_java(tests, os.pathsep.join((str(jar), dependencies)), test_sources)
        for source in test_sources:
            package = re.search(r'(?m)^package ([\w.]+);', source.read_text(encoding='utf-8'))[1]
            cp = os.pathsep.join((str(tests), str(project / 'test-resources'), str(jar), dependencies))
            argfile = tmp / 'test.args'
            argfile.write_text(f'-Dfile.encoding=UTF-8\n-cp\n"{cp.replace(chr(92), chr(47))}"\n{package}.{source.stem}', encoding='utf-8')
            subprocess.run([tool('java'), '@' + str(argfile)], check=True)
            if source.stem == 'FlightBudgetBenchmark':
                subprocess.run([tool('java'), '@' + str(argfile), '--preflight'], check=True)
                for _ in range(2):
                    subprocess.run([tool('java'), '@' + str(argfile), '--fit-only'], check=True)

    # Offline linkage audit: every aerocore -> aerocore reference must resolve inside the
    # built JAR or its compile-time dependencies. This catches stale-class / NoSuchMethodError
    # regressions before release.
    audit_sources = [] if compile_only else sorted((project / 'audit').glob('*.java'))
    if audit_sources:
        audit_dir = tmp / 'audit'
        compile_java(audit_dir, dependencies, audit_sources)
        audit_args = tmp / 'audit.args'
        audit_args.write_text(
            f'-Dfile.encoding=UTF-8\n-cp\n"{(str(audit_dir) + os.pathsep + dependencies).replace(chr(92), chr(47))}"\n'
            f'LinkageAudit\n"{str(jar).replace(chr(92), chr(47))}"\n'
            + '\n'.join('"' + str(lib).replace(chr(92), chr(47)) + '"' for lib in [*libraries, *sorted(bundled.glob('*.jar'))]),
            encoding='utf-8')
        subprocess.run([tool('java'), '@' + str(audit_args)], check=True)

    destination = output / jar.name
    jar.replace(destination)
    print('Built:', destination)


